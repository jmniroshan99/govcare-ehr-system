"""Paired patient bootstrap with ties kept together, including constant baselines."""
import numpy as np
import pandas as pd
from scipy.special import expit,logit
from .models import BASE,SINGLE,SEED


def divide(a,b):
    return np.divide(a,b,out=np.full_like(a,np.nan,dtype=float),where=b>0)


def calibration(y,p,w):
    # Joint unpenalized intercept and slope on predicted logits. Reject separation.
    z=logit(np.clip(p,1e-6,1-1e-6))
    a,b=np.zeros(len(w)),np.ones(len(w))
    for _ in range(35):
        fitted=expit(a[:,None]+b[:,None]*z)
        err=w*(y-fitted)
        v=w*fitted*(1-fitted)
        s0,s1,s2=v.sum(1),v@z,v@(z*z)
        det=s0*s2-s1*s1
        r0,r1=err.sum(1),err@z
        da=divide(s2*r0-s1*r1,det)
        db=divide(s0*r1-s1*r0,det)
        a+=np.clip(da,-4,4)
        b+=np.clip(db,-4,4)
        valid=(det>1e-9)&(np.abs(da)+np.abs(db)<1e-7)
        if np.all(valid|~np.isfinite(b)):
            break
    return np.where(valid,a,np.nan),np.where(valid,b,np.nan)


def many(y,p,w):
    y,p=np.asarray(y,float),np.asarray(p,float)
    order=np.argsort(-p)
    ends=np.r_[np.diff(p[order])!=0,True]
    tp=np.cumsum((w*y)[:,order],axis=1)[:,ends]
    fp=np.cumsum((w*(1-y))[:,order],axis=1)[:,ends]
    pos,neg=tp[:,-1],fp[:,-1]
    valid=(pos>0)&(neg>0)
    dpos=np.diff(tp,axis=1,prepend=0)
    dneg=np.diff(fp,axis=1,prepend=0)
    roc=divide(((tp-.5*dpos)*dneg).sum(1),pos*neg)
    ap=divide((dpos*np.nan_to_num(divide(tp,tp+fp))).sum(1),pos)
    a,b=calibration(y,p,w)
    yes=p>=.5
    tp,fp=w@(yes*y),w@(yes*(1-y))
    tn,fn=neg-fp,pos-tp
    return dict(ROC_AUC=roc,AP=np.where(valid,ap,np.nan),Brier=divide(w@((p-y)**2),w.sum(1)),
        sensitivity=divide(tp,pos),specificity=divide(tn,neg),precision=divide(tp,tp+fp),
        recall=divide(tp,pos),F1=divide(2*tp,2*tp+fp+fn),TN=tn,FP=fp,FN=fn,TP=tp,
        calibration_intercept=a,calibration_slope=b)


def metrics(y,p,weights=None):
    w=np.ones(len(y)) if weights is None else weights
    return {k:v[0] for k,v in many(y,p,w[None,:]).items()}


def evaluate(y,ids,scores,out,n=1000):
    unique,index,counts=np.unique(ids,return_inverse=True,return_counts=True)
    rng=np.random.default_rng(SEED)
    mult=rng.multinomial(len(unique),np.full(len(unique),1/len(unique)),size=n)
    w=np.vstack([np.ones(len(ids)),mult[:,index]]).astype(float)
    tables={name:many(y,p,w) for name,p in scores.items()}
    point=[]; intervals=[]; balanced=[]
    for name,report in tables.items():
        point.append(dict(method=name,**{k:v[0] for k,v in report.items()}))
        balanced.append(dict(method=name,**metrics(y,scores[name],1/counts[index])))
        for key,values in report.items():
            options=["absolute"]
            if key in ["Brier","ROC_AUC","AP"]:
                options.extend([BASE,SINGLE])
            for reference in options:
                if reference==name:
                    continue
                dif=values if reference=="absolute" else values-tables[reference][key]
                finite=dif[1:][np.isfinite(dif[1:])]
                low,high=np.quantile(finite,[.025,.975]) if len(finite)>=.8*n and np.isfinite(dif[0]) else (np.nan,np.nan)
                intervals.append(dict(method=name,metric=key,subtract=reference,estimate=dif[0],
                                      low=low,high=high,valid=len(finite),invalid=n-len(finite)))
    pd.DataFrame(intervals).to_csv(out/"cluster_intervals.csv",index=False)
    pd.DataFrame(balanced).to_csv(out/"patient_balanced.csv",index=False)
    result=pd.DataFrame(point)
    result.to_csv(out/"comparison.csv",index=False)
    return result
