"""Reproducible, offline grouped calibration feasibility study. Never changes serving artifacts."""
from pathlib import Path
import hashlib
import json
import sys
import numpy as np
import pandas as pd
from sklearn.impute import SimpleImputer
from sklearn.linear_model import LogisticRegression
from sklearn.pipeline import make_pipeline
from sklearn.preprocessing import StandardScaler
from sklearn.model_selection import GroupKFold
from sklearn.metrics import brier_score_loss, roc_auc_score

ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT))
from preprocessing.longitudinal_features import feature_frame


def estimator():
    return make_pipeline(SimpleImputer(strategy="median"), StandardScaler(),
                         LogisticRegression(C=0.1, max_iter=3000, random_state=42))


def logit(p):
    p = np.clip(p, 1e-6, 1-1e-6)
    return np.log(p/(1-p)).reshape(-1, 1)


def run(output=None):
    output = Path(output or ROOT / "reports" / "v60-calibration")
    output.mkdir(parents=True, exist_ok=True)
    source = ROOT / "data/deidentified_monthly.csv"
    manifest = ROOT / "reports/patient_split_manifest.json"
    frame = pd.read_csv(source, float_precision="round_trip")
    frame["observed_at"] = pd.to_datetime(frame.observed_at, utc=True)
    frame = frame.sort_values(["patient_id", "observed_at"]).reset_index(drop=True)
    features = feature_frame(frame)
    grouped = frame.groupby("patient_id", sort=False)
    next_k, next_at = grouped.potassium_pre.shift(-1), grouped.observed_at.shift(-1)
    previous_at = grouped.observed_at.shift(1)
    next_gap = (next_at-frame.observed_at).dt.total_seconds()/86400
    previous_gap = (frame.observed_at-previous_at).dt.total_seconds()/86400
    eligible = next_k.notna() & frame.potassium_pre.notna() & next_gap.between(14, 62) & previous_gap.between(14, 62)
    split = json.loads(manifest.read_text())
    members = {p: name for name, part in split.items() for p in part["patients"]}
    assert len(members) == sum(len(part["patients"]) for part in split.values()), "Patient overlap"
    partitions = frame.patient_id.map(members)
    assert partitions.notna().all()
    y = (next_k >= 5.5).astype(int)
    train = eligible & partitions.eq("train")
    X, labels, groups = features.loc[train], y.loc[train], frame.loc[train, "patient_id"]
    oof = np.full(len(labels), np.nan)
    folds = []
    for fitting, calibrating in GroupKFold(n_splits=3).split(X, labels, groups):
        assert not set(groups.iloc[fitting]) & set(groups.iloc[calibrating])
        assert labels.iloc[fitting].nunique() == 2 and labels.iloc[calibrating].nunique() == 2
        model = estimator().fit(X.iloc[fitting], labels.iloc[fitting])
        oof[calibrating] = model.predict_proba(X.iloc[calibrating])[:, 1]
        folds.append({"fitting_patients": sorted(set(groups.iloc[fitting])),
                      "calibration_patients": sorted(set(groups.iloc[calibrating]))})
    assert np.isfinite(oof).all()
    calibrator = LogisticRegression(C=1e6, max_iter=3000, random_state=42).fit(logit(oof), labels)
    base = estimator().fit(X, labels)
    prevalence = float(labels.mean())
    results = {}
    for name in ["validation", "test"]:
        mask = eligible & partitions.eq(name)
        raw = base.predict_proba(features.loc[mask])[:, 1]
        calibrated = calibrator.predict_proba(logit(raw))[:, 1]
        target = y.loc[mask].to_numpy()
        subjects = frame.loc[mask, "patient_id"].to_numpy()
        rows = frame.loc[mask, ["patient_id", "observed_at"]].copy()
        rows["target_date"], rows["observed_event"] = next_at.loc[mask], target
        rows["raw_score"], rows["experimental_calibrated_output"] = raw, calibrated
        rows.to_csv(output / f"{name}_predictions.csv", index=False)
        bins = []
        for low, high in [(0, .2), (.2, .4), (.4, .6), (.6, .8), (.8, 1.000001)]:
            idx = (calibrated >= low) & (calibrated < high)
            if idx.any():
                bins.append({"lower": low, "upper": min(high, 1), "observations": int(idx.sum()),
                             "patients": len(set(subjects[idx])), "mean_output": float(calibrated[idx].mean()),
                             "observed_fraction": float(target[idx].mean())})
        rng = np.random.default_rng(314159)
        ids = np.unique(subjects)
        differences = []
        for _ in range(200):
            sample = np.concatenate([np.flatnonzero(subjects == p) for p in rng.choice(ids, len(ids), replace=True)])
            differences.append(float(np.mean((raw[sample]-target[sample])**2)-np.mean((calibrated[sample]-target[sample])**2)))
        results[name] = {"patients": len(ids), "observations": len(target), "positive_observations": int(target.sum()),
                         "patients_with_positive_observation": len(set(subjects[target == 1])),
                         "raw_brier": float(brier_score_loss(target, raw)),
                         "sigmoid_brier": float(brier_score_loss(target, calibrated)),
                         "training_prevalence_brier": float(brier_score_loss(target, np.full(len(target), prevalence))),
                         "raw_auc": float(roc_auc_score(target, raw)),
                         "calibration_bins": bins, "raw_minus_sigmoid_brier_patient_bootstrap_95CI": np.quantile(differences, [.025, .975]).tolist()}
    result = {"study_version": "GOVCARE-CALIBRATION-V60-1", "source_sha256": hashlib.sha256(source.read_bytes()).hexdigest(),
              "split_sha256": hashlib.sha256(manifest.read_bytes()).hexdigest(), "source_patients": frame.patient_id.nunique(),
              "source_observations": len(frame), "training_patients": groups.nunique(), "training_observations": len(labels),
              "training_positive_observations": int(labels.sum()),
              "outcome": "Immediate next observed pre-HD potassium >=5.5 mmol/L, 14-62 days; two origin-history observations required",
              "method": "Three patient-disjoint training-only OOF fits including preprocessing; sigmoid fitted only to training OOF scores; refit base on training patients",
              "folds": folds, "results": results,
              "serving_decision": "KEEP_EXISTING_UNCALIBRATED_RESEARCH_SCORE",
              "probability_promotion": False,
              "limitations": ["42 source patients; validation and reused test each contain at most nine patients, with correlated repeated outcomes.",
                              "Experimental calibration and bootstrap intervals do not establish patient-level clinical calibration.",
                              "No independent external/prospective evaluation; historical test subjects are reused.",
                              "Dataset secondary-use permission and upstream preprocessing lineage remain unverified.",
                              "No clinical threshold or serving artifact is changed. No anemia or cardiovascular labels are invented."]}
    (output / "feasibility.json").write_text(json.dumps(result, indent=2, default=lambda x: int(x)), encoding="utf-8")
    text = ["# Offline calibration feasibility - V60", "", result["method"], "",
            "Decision: keep the existing 0-1 uncalibrated research score. No patient event percentage is enabled.", "",
            "| Partition | Patients | Observations | Positive observations | Raw Brier | Sigmoid Brier | Prevalence Brier |",
            "|---|---:|---:|---:|---:|---:|---:|"]
    for name, value in results.items():
        text.append(f"| {name} | {value['patients']} | {value['observations']} | {value['positive_observations']} | {value['raw_brier']:.4f} | {value['sigmoid_brier']:.4f} | {value['training_prevalence_brier']:.4f} |")
    text.extend(["", "These are experimental refit results, not new serving-model validation or independent test results.", "", *result["limitations"]])
    (output / "README.md").write_text("\n".join(text)+"\n", encoding="utf-8")
    print(json.dumps({"decision": result["serving_decision"], "results": results}, indent=2))
    return result


if __name__ == "__main__":
    run()
