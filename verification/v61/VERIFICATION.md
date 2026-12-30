# V61 potassium percentage display verification

Executed on the delivered V61 source. The current score, historical score, research-readiness view, legacy research card and PDF now use raw score x 100 with an explicit uncalibrated research-score label. Source values, models, eligibility and FHIR event-probability semantics remain unchanged.

| Check | Result |
|---|---|
| Spring/JUnit | 343 discovered; 338 passed; 5 native JDBC checks skipped; zero failures/errors |
| Client and percentage conversion checks | 25 passed |
| TypeScript/Vite production build | Passed |
| Spring Boot package | Passed, using completed tests and -DskipTests for packaging |
| Browser | Seven groups passed at 1440/768/390px, dark mode, keyboard navigation, full existing renal workspace and report actions |
| PDF | Actual 14-page synthetic report; percentage and label asserted with PDFBox, summary pages rendered and visually inspected |
| Data and model integrity | Dataset plus 22 packaged serving-artifact files byte-identical to V60 |
| Database integrity | All 49 existing migration files unchanged; no migration added |

The actually executed packaged-model demonstration from V60 supplies raw potassium score 0.0691742990165768. V61 displays 6.92% and retains that raw value. Java verifies the derived display contract is identical in the saved FHIR projection and the event-probability fields remain null. Tests cover unavailable, nonfinite, negative, >1, exact 0/1, tiny and near-one scores; no clamping, fabricated zero or double multiplication is used.

The five native PostgreSQL/JDBC tests require govcare.ckd.persistence.jdbc and were not configured here. No additional clinical calibration, Windows/live-hospital test, model retraining or production deployment is claimed. Prior ML/authentication/training checks and calibration evidence are preserved under verification/v60 and ml-training/reports/v60-calibration. Browser captures are internal QA, excluded from the source ZIP; the clearly synthetic PDF/JSON examples and browser test report are included.
