"""Small grouped nested comparison. No artifacts are deployed from this module."""
import numpy as np
import pandas as pd
from sklearn.model_selection import StratifiedGroupKFold, GroupKFold
from sklearn.linear_model import LogisticRegression, Ridge
from sklearn.calibration import CalibratedClassifierCV
from sklearn.tree import DecisionTreeClassifier
from sklearn.ensemble import (RandomForestClassifier, ExtraTreesClassifier, GradientBoostingClassifier,
                              RandomForestRegressor)
from sklearn.impute import SimpleImputer
from sklearn.preprocessing import StandardScaler
from sklearn.pipeline import make_pipeline
from sklearn.svm import SVC
from sklearn.metrics import mean_squared_error, mean_absolute_error, r2_score
from xgboost import XGBClassifier
from threadpoolctl import threadpool_limits
from .cohort import K, ID, DATE

BASE = "Prevalence"
SINGLE = "K only"
LOGIT = "Logistic"
SELECT = "Inner selection"
SEED = 1729
TOLERANCE = .005


def grouped(y, ids, maximum, seed=SEED):
    y, ids = np.asarray(y), np.asarray(ids)
    support = min(len(np.unique(ids[y==value])) for value in [0,1])
    for n in range(min(maximum,support),1,-1):
        for offset in range(30):
            cv=StratifiedGroupKFold(n_splits=n,shuffle=True,random_state=seed+offset)
            folds=list(cv.split(y,y,ids))
            if all(len(np.unique(y[i]))==2 and len(np.unique(y[j]))==2
                   and not set(ids[i]) & set(ids[j]) for i,j in folds):
                return folds
    return []


def preprocess(model):
    return make_pipeline(SimpleImputer(strategy="median",keep_empty_features=True),
                         StandardScaler(),model)


def fit(name, option, x, y, ids):
    if name==BASE:
        return lambda z: np.full(len(z),y.mean())
    if name==SINGLE:
        model=LogisticRegression(C=1,max_iter=1000).fit(x[[K]],y)
        return lambda z:model.predict_proba(z[[K]])[:,1]
    if name=="SVM":
        cv=grouped(y,ids,3)
        if not cv:
            raise ValueError("Insufficient groups for SVM calibration")
        model=CalibratedClassifierCV(preprocess(SVC(kernel="linear",C=[.1,1][option])),
                                     cv=cv,method="sigmoid",ensemble=False)
    else:
        forest=dict(n_estimators=60,max_depth=[2,3][option],min_samples_leaf=10,
                    max_features="sqrt",random_state=SEED,n_jobs=1)
        model=preprocess({
            LOGIT:LogisticRegression(C=[.05,.5][option],max_iter=1000),
            "Decision tree":DecisionTreeClassifier(max_depth=1+option,min_samples_leaf=15,random_state=SEED),
            "Random forest":RandomForestClassifier(**forest),
            "Extra trees":ExtraTreesClassifier(**forest),
            "Gradient boosting":GradientBoostingClassifier(n_estimators=40,max_depth=1+option,
                                  learning_rate=.04,min_samples_leaf=12,random_state=SEED),
            "XGBoost":XGBClassifier(max_depth=1+option,n_estimators=40,learning_rate=.04,
                        min_child_weight=4,reg_lambda=3,n_jobs=1,random_state=SEED)
        }[name])
    model.fit(x,y)
    def predict(z):
        return model.predict_proba(z)[:,1]
    predict.model=model
    return predict


def nested_plan(y,ids,seed):
    outer=grouped(y,ids,5,seed)
    plans=[]
    for i,(train,test) in enumerate(outer):
        inner=grouped(y[train],ids[train],3,seed+100+i)
        plans.append((train,test,inner))
    if not plans:
        raise ValueError("Event/non-event patients cannot support two disjoint evaluation folds.")
    return plans


def match_plan(plans, original, updated):
    """Retain exactly the same outer and inner patient memberships when restoring review rows."""
    def reindex(split, old, new):
        if set(old)!=set(new):
            raise ValueError("Sensitivity data must include the same patients")
        a,b=split
        return np.flatnonzero(np.isin(new,old[a])),np.flatnonzero(np.isin(new,old[b]))
    paired=[]
    for tr,te,inner in plans:
        a,b=reindex((tr,te),original,updated)
        paired.append((a,b,[reindex(fold,original[tr],updated[a]) for fold in inner]))
    return paired


def compare(x,y,ids,seed=SEED,plans=None):
    if plans is None:
        plans=nested_plan(y,ids,seed)
    families=[BASE,SINGLE]
    if all(inner for _,_,inner in plans):
        families += [LOGIT,"Decision tree","Random forest","Extra trees","Gradient boosting","XGBoost"]
        if all(grouped(y[tr][a],ids[tr][a],3) for tr,_,inner in plans for a,_ in inner):
            families.append("SVM")
    scores={k:np.full(len(y),np.nan) for k in families}
    if len(families)>2:
        scores[SELECT]=np.full(len(y),np.nan)
    records=[]
    for i,(tr,te,inner) in enumerate(plans):
        tx=x.iloc[tr].reset_index(drop=True)
        ty=y[tr]
        groups=ids[tr]
        results={}
        for name in families:
            losses=[]
            for option in range(1 if name in [BASE,SINGLE] else 2):
                folds=[]
                for a,b in inner:
                    pred=fit(name,option,tx.iloc[a],ty[a],groups[a])(tx.iloc[b])
                    folds.append(np.mean((pred-ty[b])**2))
                losses.append(np.mean(folds) if folds else np.nan)
            choice=1 if len(losses)>1 and losses[1]+TOLERANCE<losses[0] else 0
            results[name]=losses[choice]
            scores[name][te]=fit(name,choice,tx,ty,groups)(x.iloc[te])
            records.append(dict(seed=seed,outer=i+1,inner_folds=len(inner),train_patients=len(set(groups)),
                                test_patients=len(set(ids[te])),test_rows=len(te),test_events=y[te].sum(),
                                event_patients=len(set(ids[te][y[te]==1])),method=name,option=choice,
                                inner_brier=losses[choice],selected=False))
        if SELECT in scores:
            winner=next(n for n in families if results[n]<=min(results.values())+TOLERANCE)
            scores[SELECT][te]=scores[winner][te]
            records[-len(families)+families.index(winner)]["selected"]=True
    if any(not np.isfinite(p).all() for p in scores.values()):
        raise ValueError("Incomplete out-of-fold predictions")
    return scores,pd.DataFrame(records),plans


def continuous(meta,x,target):
    ids=meta[ID].to_numpy()
    if len(set(ids))<5:
        return []
    y=meta.outcome.to_numpy()
    rows=[]
    folds=list(GroupKFold(5).split(x,y,ids))
    for name in ["Persistence","Ridge","Random forest"]:
        pred=np.full(len(y),np.nan)
        covered=[]
        for tr,te in folds:
            # Hold out entire training patients to estimate a conservative 90% interval.
            train_patients=np.unique(ids[tr])
            rng=np.random.default_rng(SEED)
            cal_patients=rng.permutation(train_patients)[:len(train_patients)//3]
            cal=tr[np.isin(ids[tr],cal_patients)]
            fit_rows=tr[~np.isin(ids[tr],cal_patients)]
            def estimate(train,test):
                if name=="Persistence":
                    return x.iloc[test][target].to_numpy()
                reg=Ridge(alpha=10) if name=="Ridge" else RandomForestRegressor(
                    max_depth=3,n_estimators=80,min_samples_leaf=10,random_state=SEED)
                return preprocess(reg).fit(x.iloc[train],y[train]).predict(x.iloc[test])
            pred[te]=estimate(tr,te)
            rank=int(np.ceil(.90*(len(cal_patients)+1)))
            if 0<rank<=len(cal_patients):
                errors=np.abs(estimate(fit_rows,cal)-y[cal])
                maxima=pd.Series(errors).groupby(ids[cal]).max().sort_values()
                radius=maxima.iloc[rank-1]
                ok=np.abs(estimate(fit_rows,te)-y[te])<=radius
                covered.extend(pd.Series(ok).groupby(ids[te]).all().tolist())
        rows.append(dict(target=target,model=name,n=len(y),MAE=mean_absolute_error(y,pred),
                         RMSE=np.sqrt(mean_squared_error(y,pred)),R2=r2_score(y,pred),
                         simultaneous_90_coverage=np.mean(covered) if covered else None))
    return rows


def time_check(meta,x,y,ids,source):
    # October starts the final quarter of the 2024 source series.
    cutoff=pd.Timestamp("2024-10-01")
    early=(meta[DATE]+pd.Timedelta(days=62)<cutoff)&(meta.next_date<cutoff)
    train=np.flatnonzero(early)
    if len(set(y[train]))<2:
        return []
    seen=np.isin(ids,source.loc[source[DATE]<cutoff,ID])
    rows=[]
    for label,mask in [("returning",seen),("new",~seen)]:
        test=np.flatnonzero((meta[DATE]>=cutoff)&mask)
        for name in (BASE,SINGLE,LOGIT):
            row=dict(method=name,group=label,cutoff=str(cutoff.date()),train_rows=len(train),n=len(test),
                     patients=len(set(ids[test])),events=y[test].sum())
            if len(test):
                from .statistics import metrics
                pred=fit(name,0,x.iloc[train],y[train],ids[train])(x.iloc[test])
                row.update(metrics(y[test],pred))
            rows.append(row)
    return rows
