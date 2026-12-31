"""Run locally from ml-training. No patient-level predictions or fitted models are written."""
import argparse
from importlib.metadata import version
import json
from pathlib import Path
import platform
import pandas as pd
from threadpoolctl import threadpool_limits
from .cohort import load,digest,pairs,K,ID
from .models import compare,match_plan,continuous,time_check,SEED,SELECT
from .statistics import evaluate,metrics
from .explain import explain


def run(csv,stats,out):
    out.mkdir(parents=True,exist_ok=True)
    d,audit=load(csv,stats,out)
    meta,x,flow=pairs(d,K)
    ids=meta[ID].to_numpy()
    y=meta.outcome.to_numpy()
    scores,records,plans=compare(x,y,ids)
    comparison=evaluate(y,ids,scores,out)
    if SELECT not in scores:
        raise ValueError("Only baselines estimable. Review patient and event counts.")
    folds=[records]
    sensitivity=[]
    for label,seed,raw in [("Grouped repeat",SEED+1,False),("Review value retained",SEED,True)]:
        obs,z,counts=pairs(d,K,retain_review_value=raw)
        truth=obs.outcome.to_numpy()
        groups=obs[ID].to_numpy()
        matched=match_plan(plans,ids,groups) if raw else None
        predictions,record,_=compare(z,truth,groups,seed=seed,plans=matched)
        folds.append(record.assign(scenario=label))
        for name,p in predictions.items():
            sensitivity.append(dict(scenario=label,method=name,n=len(z),events=truth.sum(),**metrics(truth,p)))
        if raw:
            audit["retained"]=counts
    table=pd.concat(folds,ignore_index=True)
    table["scenario"]=table.scenario.fillna("Primary")
    table.to_csv(out/"folds.csv",index=False)
    pd.DataFrame(sensitivity).to_csv(out/"sensitivity.csv",index=False)
    pd.DataFrame(time_check(meta,x,y,ids,d)).to_csv(out/"temporal.csv",index=False)
    phi,example,info=explain(x,y,ids,plans,records,scores,out)
    secondary=[]
    flows={K:flow}
    for target in ["hb","urr"]:
        obs,z,flows[target]=pairs(d,target)
        secondary.extend(continuous(obs,z,target))
    regressions=pd.DataFrame(secondary)
    regressions.to_csv(out/"secondary.csv",index=False)
    manifest=dict(analysis="Provisional internal benchmark, local research only",seed=SEED,
        monthly_sha256=digest(csv),summary_sha256=digest(stats),python=platform.python_version(),
        software={k:version(k) for k in ["pandas","numpy","scikit-learn","scipy","matplotlib","xgboost","threadpoolctl"]},
        audit=audit,flows=flows,synthetic=info,
        sources={p.name:digest(p) for p in Path(__file__).parent.glob("*.py")})
    (out/"manifest.json").write_text(json.dumps(manifest,indent=2,allow_nan=False),encoding="utf-8")
    from .fhir import prototype
    from .figures import figures
    from .report import report
    prototype(example,info,out)
    figures(d,x,y,scores,phi,example,regressions,out)
    report(manifest,out)
    print(comparison[["method","ROC_AUC","AP","Brier","sensitivity"]].round(4).to_string(index=False))


if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    for field in ["monthly","descriptive","output"]:
        parser.add_argument("--"+field,type=Path,required=True)
    parser.add_argument("--approved-local-research",action="store_true",required=True,
                        help="Confirm institutional and custodian approval for local research")
    args=parser.parse_args()
    with threadpool_limits(limits=1):
        run(args.monthly,args.descriptive,args.output)
