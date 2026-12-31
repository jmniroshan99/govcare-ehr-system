"""Interventional permutation SHAP on the returned score, using training observations only."""
import hashlib
import pickle
import numpy as np
import pandas as pd
from .models import SEED, LOGIT, SELECT, fit
from .cohort import COMPACT


def permutation_shap(predict, background, cases, seed, draws=32):
    # Integrate over empirical training rows and forward/reverse feature permutations.
    rng=np.random.default_rng(seed)
    n,m=cases.shape
    target=cases.to_numpy(dtype=float)
    rows=background.iloc[rng.integers(len(background),size=draws)].to_numpy(dtype=float)
    start=np.repeat(rows[:,None,:],n,axis=1)
    order=np.stack([rng.permutation(m) for _ in rows])
    order=np.vstack([order,order[:,::-1]])
    current=np.concatenate([start,start])
    frames=[current.copy()]
    for col in order.T:
        current[np.arange(len(order)),:,col]=target[:,col].T
        frames.append(current.copy())
    path=predict(pd.DataFrame(np.stack(frames).reshape(-1,m),columns=cases.columns))
    values=path.reshape(m+1,len(order),n)
    increments=np.diff(values,axis=0).transpose(1,0,2)
    contributions=np.take_along_axis(increments,order.argsort(axis=1)[:,:,None],axis=1).mean(0).T
    base=values[0].mean(0)
    error=np.max(np.abs(base+contributions.sum(1)-predict(cases)))
    if not error < 1e-8:
        raise ValueError("Score reconstruction failed")
    return contributions,base,error


def explain(x,y,ids,plans,records,scores,out):
    # Fold-specific selection is frozen before any held-out features are explained.
    explanation=np.zeros(x.shape)
    winners=records.loc[records.selected].sort_values("outer")
    errors=[]
    stability=[]
    for (_,row),(train,test,_) in zip(winners.iterrows(),plans,strict=True):
        def estimate(idx):
            return fit(row.method,row.option,x.iloc[idx],y[idx],ids[idx])
        predictor=estimate(train)
        if not np.allclose(scores[SELECT][test],predictor(x.iloc[test])):
            raise ValueError("Refit failed to reproduce the selected scores")
        seed=SEED+int(row.outer)
        phi,base,err=permutation_shap(predictor,x.iloc[train],x.iloc[test],seed)
        errors.append(err)
        explanation[test]=phi
        rng=np.random.default_rng(seed)
        people=np.unique(ids[train])
        for rep in range(40):
            index=np.concatenate([train[ids[train]==p] for p in rng.choice(people,len(people))])
            if len(np.unique(y[index]))<2:
                continue
            # A constant background isolates change caused by refitting the model.
            boot,_,_=permutation_shap(estimate(index),x.iloc[train],x.iloc[test],seed)
            importance=np.abs(boot).mean(0)
            for j,name in enumerate(x):
                mask=np.abs(phi[:,j])>1e-8
                stable=np.mean(np.sign(phi[mask,j])==np.sign(boot[mask,j])) if mask.any() else np.nan
                stability.append(dict(feature=name,outer=row.outer,rep=rep,sign_agreement=stable,
                    rank=1+(importance>importance[j]).sum() if importance[j]>1e-8 else np.nan,
                    active=importance[j]>1e-8,mean_abs=importance[j]))
    st=pd.DataFrame(stability)
    summary=st.groupby("feature").agg(refits=("active","size"),active_share=("active","mean"),
        median_active_rank=("rank","median"),mean_sign_agreement=("sign_agreement","mean"),
        bootstrap_mean_abs=("mean_abs","mean"))
    summary["mean_absolute_SHAP"]=pd.Series(np.abs(explanation).mean(0),index=x.columns)
    summary.sort_values("mean_absolute_SHAP",ascending=False).to_csv(out/"importance.csv")
    st.groupby(["outer","feature"]).mean().drop(columns="rep").to_csv(out/"stability.csv")
    # A separate fixed comparator provides an illustrative, fully synthetic explanation.
    example=pd.DataFrame([[5.2,4.8,.4,31,10.6,38,2.2,138,700,300]],columns=COMPACT)
    demo=fit(LOGIT,0,x,y,ids)
    model_sha=hashlib.sha256(pickle.dumps(demo.model,protocol=5)).hexdigest()
    local,base,error=permutation_shap(demo,x,example,SEED,draws=512)
    table=pd.DataFrame(dict(feature=x.columns,synthetic_value=example.iloc[0].to_numpy(),SHAP=local[0]))
    table.to_csv(out/"synthetic_explanation.csv",index=False)
    result=dict(score=float(demo(example)[0]),base=float(base[0]),model_sha256=model_sha,
                max_error=float(max(errors+[error])),refits=int(st.rep.size/len(x.columns)))
    return explanation,table,result
