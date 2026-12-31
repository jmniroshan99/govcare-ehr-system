"""Aggregate publication figures. Individual illustration uses invented laboratory data."""
import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt
import numpy as np
import pandas as pd
from sklearn.metrics import roc_curve,precision_recall_curve
from sklearn.calibration import calibration_curve
from .models import SINGLE,LOGIT,SELECT,SEED
from .cohort import K,ID,DATE

TEAL,NAVY,RED,GREY="#007970","#183957","#bc4e25","#62778a"
NAMES=["Current K","Previous K","Change in K","Previous gap","Haemoglobin","Albumin",
       "Calcium","Sodium","Pre-HD Cr","Post-HD Cr"]
CAPTIONS=[
    ("Observation density","Monthly observations per individual, including the one person without follow-up."),
    ("Missing values in the export","Unrecorded values after prior processing. The original missingness mask is unavailable."),
    ("Monthly laboratory profiles","The line shows the median. Shading gives the interquartile range across available records."),
    ("Immediate follow-up outcomes","Counts refer to pairs of observations. Patients may contribute multiple pairs."),
    ("Rank correlations among predictors","Pairwise Spearman coefficients on eligible index records before imputation. Descriptive only."),
    ("Brier score by method","Lower values indicate smaller mean squared error. Lines show patient-clustered 95% intervals."),
    ("Receiver operating characteristic","Pooled out-of-fold discrimination for the two logistic specifications and nested selection."),
    ("Precision and recall","The dashed line gives the observed event fraction. Average precision is reported separately."),
    ("Calibration of held-out scores","Five quantile bins, reduced when scores tie. The diagonal denotes ideal agreement."),
    ("Global SHAP importance","Mean absolute contribution to the score across held-out rows for the inner-selected models."),
    ("Distribution of SHAP contributions","Colour shows within-feature rank. Grey marks missing inputs. Jitter separates similar scores."),
    ("Synthetic case explanation","Signed contributions to the fixed logistic comparator. Positive values raise its uncalibrated score."),
    ("Continuous forecast error","Mean absolute errors on separate scales. Each model is compared with carrying forward the latest result.")
]


def figures(d,x,y,scores,phi,example,regressions,out):
    plt.rcParams.update({"font.size":10,"axes.titlesize":14,"axes.titleweight":"bold","axes.titlepad":14,
        "axes.spines.top":False,"axes.spines.right":False,"axes.spines.left":False,"axes.edgecolor":"#acc1ca",
        "text.color":NAVY,"axes.labelcolor":NAVY,"xtick.color":GREY,"ytick.color":NAVY,
        "axes.axisbelow":True,"legend.frameon":False,"axes.titlelocation":"left"})
    def panel(i,height=4.4):
        fig,ax=plt.subplots(figsize=(8.4,height),layout="constrained")
        ax.set_title(CAPTIONS[i-1][0])
        return ax
    def save(i):
        plt.savefig(out/f"figure-{i:02}.png",dpi=260,facecolor="white",bbox_inches="tight",pad_inches=.15)
        plt.close()
    def grid(ax,axis="x"):
        ax.grid(axis=axis,color="#e2ebee",lw=.7)
    ax=panel(1)
    counts=d.groupby(ID).size().value_counts().reindex(range(1,13),fill_value=0)
    ax.bar_label(ax.bar(counts.index,counts,color=TEAL),padding=4)
    ax.set(xticks=counts.index,xlabel="Observations per patient",ylabel="Patients",ylim=(0,counts.max()*1.15))
    grid(ax,"y")
    save(1)
    ax=panel(2,5)
    missing=pd.read_csv(out/"descriptive.csv").sort_values("missing")
    ax.bar_label(ax.barh(missing.variable,missing.missing,color=TEAL),padding=4)
    ax.set(xlabel="Missing records",xticks=range(3),xlim=(0,2.3))
    grid(ax)
    save(2)
    fig,axes=plt.subplots(3,1,figsize=(8.4,6),layout="constrained",sharex=True)
    axes[0].set_title(CAPTIONS[2][0])
    for ax,field,unit in zip(axes,[K,"hb","urr"],["K (mmol/L)","Hb (g/dL)","URR (%)"]):
        q=d.groupby(DATE)[field].quantile([.25,.5,.75]).unstack()
        t=np.arange(len(q))
        ax.fill_between(t,q[.25],q[.75],color=TEAL,alpha=.15)
        ax.plot(t,q[.5],"o-",color=TEAL,lw=2,ms=4)
        ax.set(ylabel=unit,xticks=t,xticklabels=q.index.strftime("%b"))
        grid(ax,"y")
    axes[-1].set_xlabel("Recorded month in 2024")
    save(3)
    ax=panel(4,2.5)
    ax.bar_label(ax.barh(["K < 5.5","K ≥ 5.5"],np.bincount(y),color=[TEAL,RED]),padding=4)
    ax.set(xlabel="Observation pairs · potassium in mmol/L",xlim=(0,max(np.bincount(y))*1.13))
    grid(ax)
    save(4)
    ax=panel(5,6.6)
    corr=x.corr(method="spearman")
    im=ax.imshow(corr,cmap="BrBG",vmin=-1,vmax=1)
    ax.set(xticks=range(len(x.columns)),yticks=range(len(x.columns)),yticklabels=NAMES)
    ax.set_xticklabels(NAMES,rotation=42,ha="right")
    for (i,j),v in np.ndenumerate(corr.values):
        ax.text(j,i,f"{v:.2f}",ha="center",va="center",fontsize=8,color="white" if abs(v)>.55 else NAVY)
    plt.colorbar(im,ax=ax,shrink=.7)
    save(5)
    ax=panel(6,5)
    b=pd.read_csv(out/"cluster_intervals.csv").query('metric=="Brier" and subtract=="absolute"').sort_values("estimate",ascending=False)
    ax.hlines(b.method,b.low,b.high,color="#90adb4",lw=2)
    ax.scatter(b.estimate,b.method,c=[TEAL if k in (LOGIT,SINGLE) else NAVY for k in b.method],s=45)
    ax.set_xlabel("Brier score · held-out predictions")
    grid(ax)
    save(6)
    for i in [7,8,9]:
        ax=panel(i,4.9)
        if i==8:
            ax.axhline(y.mean(),color=GREY,ls="--",lw=1)
        else:
            ax.plot([0,1],[0,1],"--",color=GREY,lw=1)
        for k,c in zip([SINGLE,LOGIT,SELECT],[RED,TEAL,NAVY]):
            p=scores[k]
            if i==7:
                a,b,_=roc_curve(y,p)
                ax.step(a,b,where="post",color=c,label=k)
            elif i==8:
                b,a,_=precision_recall_curve(y,p)
                ax.step(a,b,where="post",color=c,label=k)
            else:
                b,a=calibration_curve(y,p,n_bins=5,strategy="quantile")
                ax.plot(a,b,"o-",color=c,label=k,ms=5)
        ax.set(xlim=(-.01,1.01),ylim=(-.01,1.02),xlabel=["False positive rate","Recall","Mean score"][i-7],
               ylabel=["True positive rate","Precision","Observed event fraction"][i-7])
        grid(ax,"both")
        ax.legend(loc="lower right" if i==7 else "upper right" if i==8 else "upper left")
        save(i)
    names=np.array(NAMES)
    order=np.abs(phi).mean(0).argsort()
    ax=panel(10)
    bars=ax.barh(names[order],np.abs(phi).mean(0)[order],color=TEAL)
    ax.bar_label(bars,fmt="%.4f",padding=4,fontsize=9)
    ax.margins(x=.18)
    ax.set_xlabel("Mean absolute SHAP value · score units")
    grid(ax)
    save(10)
    ax=panel(11,5)
    rng=np.random.default_rng(SEED)
    ax.axvline(0,color=GREY,lw=.8)
    cm=plt.get_cmap("coolwarm").copy()
    cm.set_bad(GREY)
    for i,j in enumerate(order):
        dots=ax.scatter(phi[:,j],i+rng.uniform(-.27,.27,len(x)),c=x.iloc[:,j].rank(pct=True),
                        s=7,alpha=.68,vmin=0,vmax=1,cmap=cm,plotnonfinite=True,linewidths=0)
    plt.colorbar(dots,ax=ax,label="Feature percentile",ticks=[0,.5,1]).set_ticklabels(["Low","Median","High"])
    ax.set(yticks=range(len(order)),yticklabels=names[order],xlabel="SHAP contribution · score units")
    grid(ax)
    save(11)
    ax=panel(12)
    v=example.SHAP.to_numpy()
    ix=np.abs(v).argsort()
    ax.axvline(0,color=GREY,lw=1)
    ax.barh(names[ix],v[ix],color=np.where(v[ix]>0,RED,TEAL))
    ax.set_xlabel("SHAP contribution · score units")
    grid(ax)
    save(12)
    fig,axes=plt.subplots(1,2,figsize=(8.4,3.5),layout="constrained")
    for ax,t,title,unit in zip(axes,["hb","urr"],["Haemoglobin","URR"],["MAE (g/dL)","MAE (percentage points)"]):
        rows=regressions.loc[regressions.target==t]
        ax.set_title(title)
        ax.bar_label(ax.bar(["Persistence","Ridge","Forest"],rows.MAE,color=[GREY,TEAL,NAVY]),fmt="%.3f",padding=4)
        ax.set(ylabel=unit,ylim=(0,rows.MAE.max()*1.2))
        grid(ax,"y")
    save(13)
