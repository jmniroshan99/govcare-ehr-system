# Next-observation potassium study

Open `report.html` in the results folder to read the research report. All figures are embedded. Keep the aggregate analysis and accompanying files within the approved research setting. No permission to redistribute input data, use scores for treatment or deploy models is inferred.

## Reproduce locally

Use Python 3.12.4 from the GovCare ML environment or an isolated environment with the pinned dependencies. Run from `ml-training` in the repository or from `code` in the extracted archive. The example assumes both approved CSV files are available in a local `data` directory. Substitute their actual paths. Use the approval flag only within the scope of the confirmed research permission.

```powershell
python -m pip install -r ckd_study/requirements.txt
python -m unittest ckd_study.test_study
python -m ckd_study.run --monthly "data/deidentified_monthly.csv" --descriptive "data/descriptive_statistics.csv" --output "../results-reproduced" --approved-local-research
```

The runner checks both original file digests to bind the unit dictionary, outcome definitions and written interpretation to this exact snapshot. For a different export, repeat the source audit and revise cohort eligibility, date handling, plausibility rules and interpretation. Use a fresh output directory. A failed run may leave partial tables.

## Reading the outputs

- `manifest.json` records input hashes, software, source code hashes, exclusions and the synthetic explanation check. Source units come from GovCare's packaged data audit. Absolute urea and uric acid are withheld.
- `dictionary.csv`, `descriptive.csv`, `key_audit.csv` and `reconciliation.csv` describe data quality. The dataset lacks age confirmation, maintenance status, result release times and the original missingness mask.
- `folds.csv` records choices for each outer fold. Options 0 and 1 refer to the settings listed in report order. `comparison.csv` gives pooled out-of-fold estimates. `cluster_intervals.csv` contains 1,000 paired patient bootstrap draws summarised by their percentile limits and valid counts. Blank cells indicate undefined estimates or suppressed intervals.
- `patient_balanced.csv` gives each patient unit total weight. Its confusion counts are weighted. `sensitivity.csv` repeats the grouped split and separately restores the flagged K value with matched patient memberships. `temporal.csv` is a limited internal time check.
- `importance.csv` and `stability.csv` describe permutation SHAP and clustered refitting. The synthetic case and R4 bundle use an illustrative refit of the fixed logistic comparator. They have no clinical use. Model parameters are hashed in memory and never exported.
- `secondary.csv` reports continuous Hb and URR forecasts. Coverage is simultaneous over each patient's held-out records. All classification and regression outputs are exploratory.

The archived preprocessing and training helper modules support the audited dictionary and ranges. No model registry updates, clinical database writes, network calls or automatic deployment occur in this workflow. The installed GovCare models have separate development history and evaluation requirements.
