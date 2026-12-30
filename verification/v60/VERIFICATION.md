# V60 verification evidence

Executed 26 October 2026 on the delivered source. These are software checks and an offline calibration feasibility experiment, not clinical validation.

| Check | Result |
|---|---|
| Spring/JUnit | 341 discovered: 336 passed, 5 skipped, zero failures/errors |
| Django/authentication/inference | 20 passed |
| Training pipeline | 10 passed |
| Node client/domain/regression checks | 23 passed |
| TypeScript/Vite production build | Passed |
| Spring Boot package | Passed |
| Browser | 7 check groups passed; 1440/768/390px, dark mode, keyboard navigation, no horizontal overflow/runtime errors |
| PDF | Actual Java-generated 14-page synthetic report rendered and visually inspected; saved values, pp/relative changes, raw scores and provenance checked by PDFBox tests |
| Data/model integrity | Original dataset and 22 packaged serving-artifact files unchanged byte for byte |
| Migration integrity | All existing SQL migration bytes unchanged; no new migration |

Five native PostgreSQL/JDBC tests were skipped because `govcare.ckd.persistence.jdbc` was not configured. Windows/live hospital database, real deployment and prospective/external clinical validation were not exercised. The Java suite covers source verification, authorization, FHIR and immutable export; the browser suite uses real React components with Java-generated synthetic contracts and a mocked HTTP boundary. The backend package step reused the completed test suite with `-DskipTests`; no skipped native test is reported as passed.

The executed current-model synthetic example returns Hb 10.5 g/dL, URR 63.82670593261719%, and potassium raw score 0.0691742990165768. A separately labelled later-result fixture reuses actual model numbers with identical predictor values and dates shifted as software fixtures; no fixture contributes to model training or clinical-performance evaluation.

The grouped calibration feasibility report is in `ml-training/reports/v60-calibration/`. Its 8-patient/69-observation reused test Brier is 0.1658 after sigmoid calibration, versus 0.1369 for training prevalence. The serving model is unchanged and no patient event percentage is enabled.

`changed-source-files.json` lists source changes. `source-integrity.json` proves data/model preservation. `test-summary.json` and the logs record executed checks. New browser captures are transient QA and excluded from the delivered ZIP. The PDF is clearly synthetic throughout its patient identity/footer and contains no real patient record.

12ui captured the existing reference but returned an incomplete kit with no candidate or conversion assets; no generated redesign is claimed. The requested functional additions extend the existing component/style system. Visual verification used the actual rendered React views and PDF pages.
