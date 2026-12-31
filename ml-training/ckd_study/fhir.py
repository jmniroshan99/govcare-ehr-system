"""Standalone synthetic FHIR R4 collection. Never inserts into a clinical store."""
import json
from datetime import datetime,timedelta
from .cohort import K,MEANINGS


def prototype(example,info,out):
    root="https://govcare.example.org/fhir/"
    origin=datetime.fromisoformat("2026-02-01T13:00:00+05:30")
    def ref(r):
        return {"reference":r["resourceType"]+"/"+r["id"]}
    patient=dict(resourceType="Patient",id="synthetic-example")
    device=dict(resourceType="Device",id="demo-logit",version=[{"value":"ckd-study-1.0-logistic-C0.05"}],
                identifier=[dict(system=root+"model-sha256",value=info["model_sha256"])],
                deviceName=[dict(name="GovCare offline research demonstration",type="user-friendly-name")])
    observations=[]
    for row in example.itertuples():
        if row.feature in ("delta_K","previous_gap_days"):
            continue
        field=K if row.feature=="previous_K" else row.feature
        session=origin-timedelta(days=31 if row.feature=="previous_K" else 0)
        label,unit=MEANINGS[field]
        observations.append(dict(resourceType="Observation",id=row.feature.replace("_","-").lower(),
            status="final",subject=ref(patient),code=dict(text=label),
            effectiveDateTime=(session-timedelta(hours=2 if field.endswith("post") else 6)).isoformat(),
            issued=(session-timedelta(hours=1)).isoformat(),
            valueQuantity=dict(value=row.synthetic_value,unit=unit,system="http://unitsofmeasure.org",code=unit),
            note=[dict(text="Synthetic measurement for local demonstration only.")]))
    basis=[ref(r) for r in observations]
    top=example.loc[example.SHAP.abs().nlargest(3).index]
    factors=", ".join(f"{r.feature} {r.SHAP:+.4f}" for r in top.itertuples())
    text=(f"Research only. Uncalibrated score, conditional on recorded follow-up. "
          f"Permutation SHAP from base {info['base']:.4f}. Leading score contributions include {factors}.")
    risk=dict(resourceType="RiskAssessment",id="demo-next-k",subject=ref(patient),status="preliminary",
        occurrenceDateTime=origin.isoformat(),performer=ref(device),basis=basis,
        method=dict(text="Research logistic regression v1.0, C=0.05. Current and prior K, change, gap and current labs. Median imputation then standardisation."),
        extension=[dict(url=root+"StructureDefinition/uncalibrated-research-score",valueDecimal=float(info["score"]))],
        prediction=[dict(outcome=dict(text="Immediate next recorded pre-dialysis potassium ≥5.5 mmol/L if observed on days 14–62"),
            whenPeriod=dict(start=(origin+timedelta(days=14)).isoformat(),end=(origin+timedelta(days=62)).isoformat()),
            rationale=text)],note=[dict(text="Synthetic example only. No clinical probability or treatment advice.")])
    provenance=dict(resourceType="Provenance",id="demo-source",target=[ref(risk)],recorded=origin.isoformat(),
        agent=[dict(who=ref(device))],entity=[dict(role="source",what=r) for r in basis],
        activity=dict(text="Synthetic inputs, previous K subtracted from current K, elapsed days derived from sessions. Offline internal comparison."))
    resources=[patient,device,*observations,risk,provenance]
    bundle=dict(resourceType="Bundle",type="collection",entry=[
        dict(fullUrl=root+ref(r)["reference"],resource=r) for r in resources])
    (out/"synthetic-fhir-r4.json").write_text(json.dumps(bundle,indent=2,allow_nan=False),encoding="utf-8")
    return bundle
