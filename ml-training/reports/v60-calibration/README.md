# Offline calibration feasibility - V60

Three patient-disjoint training-only OOF fits including preprocessing; sigmoid fitted only to training OOF scores; refit base on training patients

Decision: keep the existing 0-1 uncalibrated research score. No patient event percentage is enabled.

| Partition | Patients | Observations | Positive observations | Raw Brier | Sigmoid Brier | Prevalence Brier |
|---|---:|---:|---:|---:|---:|---:|
| validation | 8 | 63 | 19 | 0.2027 | 0.1903 | 0.2185 |
| test | 8 | 69 | 11 | 0.2011 | 0.1658 | 0.1369 |

These are experimental refit results, not new serving-model validation or independent test results.

42 source patients; validation and reused test each contain at most nine patients, with correlated repeated outcomes.
Experimental calibration and bootstrap intervals do not establish patient-level clinical calibration.
No independent external/prospective evaluation; historical test subjects are reused.
Dataset secondary-use permission and upstream preprocessing lineage remain unverified.
No clinical threshold or serving artifact is changed. No anemia or cardiovascular labels are invented.
