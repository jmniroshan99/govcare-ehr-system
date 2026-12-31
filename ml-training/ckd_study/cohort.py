"""Aggregate source audit. Dates are retained even when a measurement is unusable."""
from pathlib import Path
import hashlib
import numpy as np
import pandas as pd
from preprocessing.audit_packaged import MEANINGS
from preprocessing.normalize_units import RANGES

K = "potassium_pre"
LABS = list(MEANINGS)[3:]
COMPACT = [K, "previous_K", "delta_K", "previous_gap_days", "hb", "albumin",
           "calcium", "sodium", "creatinine_pre", "creatinine_post"]
# The packaged mapping is applicable only to this exact, previously audited export.
PACKAGED_SHA = "683e3ce49330922c91581e3f49896c611af0bc2da52abf1f9faea9567aff3da9"
ID, DATE = "patient_id", "observed_at"


def digest(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def load(csv, descriptive, out):
    if digest(descriptive) != "921544a0a6584c7ec29ac0b245d9719bd147ad9a662e46dae1723ad1bc00437f":
        raise ValueError("Use the descriptive table associated with the audited monthly snapshot.")
    if digest(csv) != PACKAGED_SHA:
        raise ValueError("Reconcile the new source schema, timing and units before using this mapping.")
    raw = pd.read_csv(csv, dtype={ID: str}, float_precision="round_trip")
    if set(raw) != set(MEANINGS):
        raise ValueError("Unexpected monthly schema")
    raw[DATE] = pd.to_datetime(raw[DATE], errors="coerce")
    invalid = raw[ID].isna() | raw[DATE].isna()
    repeated = raw.duplicated([ID, DATE], keep=False)
    conflict = raw[repeated].groupby([ID, DATE])[LABS].nunique(dropna=False).gt(1).any(axis=1)
    audit = dict(records=len(raw), patients=raw[ID].nunique(), invalid_keys=int(invalid.sum()),
                 duplicate_rows=int(raw.duplicated().sum()), duplicate_keys=int(repeated.sum()),
                 conflicting_keys=int(conflict.sum()))
    pd.DataFrame([audit]).to_csv(out/"key_audit.csv", index=False)
    if invalid.any() or repeated.any():
        raise ValueError("Resolve missing keys and same-time duplicates before constructing labels.")
    d = raw.sort_values([ID, DATE]).reset_index(drop=True)
    g = d.groupby(ID)
    supplied = pd.read_csv(descriptive).set_index("Variable")
    if supplied.index.has_duplicates or not set(supplied.index).issubset(LABS):
        raise ValueError("Check descriptive table names")
    stats, dictionary, checks = [], [], []
    for col, (meaning, unit) in MEANINGS.items():
        role = "group only" if col == ID else "chronology only" if col == DATE else "excluded"
        if col in COMPACT:
            role = "provisional numeric input"
        if col == "urr":
            role = "secondary only, conditional on matched urea units"
        dictionary.append(dict(variable=col, definition=meaning, documented_unit=unit, use=role))
        if col not in LABS:
            continue
        x = pd.to_numeric(d[col], errors="coerce").replace([np.inf,-np.inf], np.nan)
        malformed = int((x.isna() & d[col].notna()).sum())
        d[col] = x
        lo, hi = x.quantile([.25, .75])
        outside = ~x.between(lo-1.5*(hi-lo),hi+1.5*(hi-lo)) & x.notna()
        values = {"N":x.count(), "Mean":x.mean(), "Median":x.median(), "SD":x.std(),
                  "Minimum":x.min(), "Maximum":x.max(), "Q1":lo, "Q3":hi, "IQR outliers":outside.sum()}
        if col in supplied.index:
            for metric, value in values.items():
                other = supplied.loc[col,metric]
                checks.append(dict(variable=col, statistic=metric, computed=value, supplied=other,
                                   matches=np.isclose(value,other,rtol=1e-8,atol=1e-9)))
        before, after = g[col].shift(), g[col].shift(-1)
        mid = np.isclose(x,(before+after)/2,atol=1e-9,rtol=0)&before.ne(after)
        # Future comparisons are for the audit alone. Never used for row selection or features.
        stats.append(dict(variable=col,missing=x.isna().sum(),malformed=malformed,
                          missing_pct=100*x.isna().mean(),exact_midpoints=mid.sum(), **values))
    pd.DataFrame(stats).to_csv(out/"descriptive.csv",index=False)
    pd.DataFrame(dictionary).to_csv(out/"dictionary.csv",index=False)
    pd.DataFrame(checks).to_csv(out/"reconciliation.csv",index=False)
    audit["differences"] = sum(not row["matches"] for row in checks)
    audit["checks"] = len(checks)
    audit["start"], audit["end"] = str(d[DATE].min().date()), str(d[DATE].max().date())
    audit["day_one"] = int(d[DATE].dt.day.eq(1).sum())
    audit["k_review"] = int(d[K].ge(8).sum())
    audit["urea_review"] = int(d.urea_pre.gt(50).sum())
    audit["negative_source"] = int(d.urr_source.lt(0).sum())
    paired = d.urea_pre.gt(0) & d.urea_post.ge(0) & d.urea_post.le(d.urea_pre)
    recalculated = (100*(1-d.urea_post/d.urea_pre)).where(paired)
    audit["urr_comparable"] = int((d.urr.notna() & d.urr_source.notna()).sum())
    audit["urr_disagree"] = int((d.urr-d.urr_source).abs().gt(.05).sum())
    audit["urr_unusable"] = int((~paired).sum())
    audit["urr_recalc_conflicts"] = int((~np.isclose(d.urr,recalculated,equal_nan=True,atol=.05,rtol=0)).sum())
    audit["urr_missing_curated"] = int(d.urr.isna().sum())
    audit["urr_missing_source"] = int(d.urr_source.isna().sum())
    audit["mid_k"] = int(next(row["exact_midpoints"] for row in stats if row["variable"]==K))
    audit["followup"] = int(g.size().ge(2).sum())
    audit["intervals"] = {str(int(k)):int(v) for k,v in g[DATE].diff().dt.days.value_counts().sort_index().items()}
    audit["months_per_patient"] = g.size().describe().round(2).to_dict()
    if audit["urr_recalc_conflicts"]:
        raise ValueError("The curated URR cannot be reconciled with paired urea")
    return d, audit


def features(d, target):
    """No future shifts here. Report-only interpolation diagnostics cannot enter the matrix."""
    grouped = d.groupby(ID,sort=False)
    previous = grouped[K].shift()
    x = d.assign(previous_K=previous,delta_K=d[K]-previous,
                 previous_gap_days=grouped[DATE].diff().dt.total_seconds()/86400)
    names = list(COMPACT)
    if target not in names:
        names.append(target)
    return x[names].copy()


def pairs(data,target, *, retain_review_value=False):
    d = data.sort_values([ID,DATE]).reset_index(drop=True).copy()
    if d[[ID,DATE]].isna().any().any() or d.duplicated([ID,DATE]).any():
        raise ValueError("Ambiguous chronology")
    for col in set(COMPACT+[target]) & set(RANGES):
        d[col] = d[col].where(d[col].between(*RANGES[col]))
    # Keep suspect visits in sequence so that no observation can bridge a withheld result.
    if not retain_review_value:
        d.loc[d[K].ge(8),K] = np.nan
    g=d.groupby(ID,sort=False)
    nxt=g[DATE].shift(-1)
    days=(nxt-d[DATE]).dt.total_seconds()/86400
    label=g[target].shift(-1)
    reason=np.select([nxt.isna(),~days.between(14,62),d[target].isna(),label.isna()],
                     ["terminal","gap_outside_14_62","index_invalid_or_review","next_invalid_or_review"],default="included")
    valid=reason=="included"
    x=features(d,target)
    out=d.loc[valid,[ID,DATE]].copy()
    out["next_date"]=nxt[valid]
    out["outcome"]=(label[valid]>=5.5).astype(int) if target==K else label[valid]
    flow=pd.Series(reason).value_counts().to_dict()
    flow.update(patients=int(out[ID].nunique()),observations=len(out))
    if target==K:
        flow.update(events=int(out.outcome.sum()),event_patients=out.loc[out.outcome==1,ID].nunique())
    return out.reset_index(drop=True),x.loc[valid].reset_index(drop=True),flow
