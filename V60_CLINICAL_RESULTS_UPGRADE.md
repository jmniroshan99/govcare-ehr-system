# GovCare V60 - CKD clinical results and percentage changes

This update extends V59 in place. It retains React/TypeScript, Spring Boot, PostgreSQL, the stateless Django service, the verified PDF workflow, FHIR and append-only clinical reviews. No new database migration, destructive operation, model replacement or production deployment is included.

## Apply on the existing Windows installation

1. Stop the existing frontend, Spring and Django processes. Keep the existing PostgreSQL database and document-storage directory.
2. Extract this complete source ZIP to a new working folder. Preserve your existing `spring-api/.env`, `ML_Server/.env` and any configured external storage paths. Runtime secrets are not included in this ZIP.
3. From the new project root, run `npm ci` and `npm run build`.
4. If this is a new Python environment, run `setup-renal-ml-windows.bat`. Existing compatible environments can be retained. Pinned versions remain in `ML_Server/requirements.txt`.
5. In `spring-api`, run `mvn clean package`, then return to the project root and run `start-renal-fullstack-windows.bat`. Use the frontend/API/ML addresses printed by the launcher.
6. Open AI CDSS -> CKD -> the selected authorized patient -> CKD Related Clinical Risks. Existing PDF upload/extraction is followed by explicit source review and verified-observation saving.
7. Complete the actual readiness requirements before using **Run research prediction**. Old saved predictions remain historical; a new eligible run adds the V60 frozen input fingerprint. No historical prediction is silently rewritten or backfilled.

The existing Linux/macOS commands remain in `RUN_SRI_LANKAN_RENAL.md`. Keep all installed Flyway migrations and their checksums unchanged.

## Behavior

- Each applicable card separates recorded values, comparable dates, measured absolute/relative change, next-observed output, change from the frozen prediction origin, evidence quality, readiness, uncertainty, model association and clinician review.
- Percentage-valued URR changes use **percentage points** first and relative percentage change separately. A zero denominator produces a null percentage and an explanation, while a valid absolute change can remain available. Missing results never become zero risk.
- Hb remains a persistence baseline. Its zero forecast change explicitly does not establish clinical stability or an anemia-event probability.
- Potassium remains a raw, uncalibrated **0-1 research score**, including the existing stored-research-history cards. No patient event percentage is enabled.
- Current prediction inputs are identified by a normalized SHA-256 fingerprint including observation IDs, dates, values, units, maintenance-HD verification and sampling context. Same-date corrections invalidate the active forecast. Legacy results without this identity remain visible as history.
- Later results are compared with the frozen forecast. Comparison uses the immediate next target observation within 14-62 days and compatible HD/session evidence; an invalid next result is not replaced with a more convenient later one. A result collected before prediction creation is labelled retrospective.
- The latest ten loaded predictions per model retain their outcome comparisons even after another run. Existing retrieval is bounded to 100 prediction records/200 observations; unavailable or changed evidence is disclosed rather than inferred.
- Saved prediction selection binds the output, origin and provenance by prediction UUID, including equal-timestamp runs.
- The same saved `measuredChange`, `prediction.comparison`, `verification`, `verificationHistory` and source identity are consumed by React, PDF and the saved FHIR contract. Export reads the selected immutable snapshot and never runs inference.
- Cardiovascular output stays factor surveillance. Renal changes stay measured trends. No overall disease-risk percentage, treatment-effect percentage, anemia-event classifier or learned five-year outcome is invented. The separate eligible nondialysis KFRE pathway is preserved.

## Actual packaged-model software demonstration

`verification/v60/model-demo.json` contains actual executions of the hash-checked packaged models on clearly synthetic measurements. These are software demonstrations, not clinical-validation subjects.

| Output | Executed value |
|---|---:|
| Hb persistence forecast | 10.5 g/dL |
| URR research forecast | 63.82670593261719% |
| Potassium raw research score | 0.0691742990165768 |

The Java-generated current snapshot uses the same model numbers and identical predictor values at an explicit fixed test clock. Measured Hb is 10.2 -> 10.5 g/dL (+2.94%); baseline forecast change is 0%. Measured URR is 65%; its forecast differs by -1.1733 percentage points (-1.8051% relative change). These values are not hardcoded into application rendering or serving logic.

`verification/v60/current-synthetic.json`, `outcome-synthetic.json`, `fhir-contract.json` and `clinical-results-synthetic.pdf` demonstrate immutable results, a later measured result, model attribution and export. Clearly synthetic dates/patients are retained in these fixtures. Browser screenshots are internal QA artifacts and are not shipped as deliverables.

## Calibration feasibility

Run `python ml-training/evaluate_calibration_v60.py` in the reviewed Python environment. It writes separate versioned derived predictions and `ml-training/reports/v60-calibration/feasibility.json`; it never modifies training data or serving artifacts.

The study uses three patient-disjoint training folds, fits all preprocessing within each fitting fold, calibrates only training out-of-fold scores, and evaluates validation/reused-test patients separately. It also requires a prior origin observation, so its validation/test eligibility differs from older model reports.

| Partition | Patients | Observations | Positive observations | Raw Brier | Sigmoid Brier | Training-prevalence Brier |
|---|---:|---:|---:|---:|---:|---:|
| Validation | 8 | 63 | 19 | 0.2027 | 0.1903 | 0.2185 |
| Reused historical test | 8 | 69 | 11 | 0.2011 | 0.1658 | 0.1369 |

Calibration improved this experimental raw refit, but its test Brier remained worse than the simple prevalence baseline. Repeated observations, sparse reliability bins, no independent evaluation and unresolved source permission/preprocessing lineage do not support a clinically calibrated patient percentage. **Decision: keep the existing raw research score.** This is a separate feasibility experiment, not new clinical validation of the serving model.

## Reproduce checks

- `npm ci` then `npm run build`
- `npm run test:clinical-results`
- `node --test scripts/ckd-clinical-dashboard.test.cjs scripts/renal-clinical-risk-graphics.test.cjs scripts/renal-api-contracts.test.cjs scripts/clinical-feature-contracts.test.cjs scripts/clinical-pdf-review.test.cjs`
- From `ML_Server` in its Python environment: `python manage.py test renal_service`
- From the root in that Python environment: `python -m unittest discover -s ml-training/tests -p test_pipeline.py`
- From `spring-api`: `mvn test -Dgovcare.v60.output=../verification/v60`
- For browser QA, provide Playwright and its Chromium installation, then run `npm run test:clinical-results:browser`. Optional `GOVCARE_PLAYWRIGHT_MODULE`, `GOVCARE_CHROMIUM_EXECUTABLE` and `GOVCARE_V60_UI_PORT` support existing local tooling.

The default Java suite uses the included executed-model demo JSON. To repeat the model calls with fresh timestamps, use `history()` from `ML_Server/renal_service/tests.py` and `predict()` from `renal_service/inference.py`; keep the synthetic classification and never use this fixture as training data.

## Verification limits

See `verification/v60/VERIFICATION.md` and its logs for this delivery's executed results. Native PostgreSQL/JDBC persistence checks require a configured local database and remain skipped here. Full Windows startup, a live hospital database, production hosting and clinical validation were not exercised. Existing authorization, source-review, FHIR and immutable-report behavior is covered by the Java and client regression suites; browser verification uses real components and synthetic saved contracts with a mocked HTTP boundary.
