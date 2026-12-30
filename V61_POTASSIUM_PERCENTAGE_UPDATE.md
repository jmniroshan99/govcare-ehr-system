# GovCare V61 - potassium research score as a percentage

Potassium prediction output now displays as **Research score (%)** in the current clinical card, historical saved-output view, research-readiness view and PDF exports. The conversion is the saved raw model score multiplied by 100. The actual packaged-model synthetic example therefore displays **6.92%** from **0.0691742990165768**.

This is a presentation change, not model retraining or probability calibration. The label explains that the percentage is an uncalibrated research score, not a calibrated patient event probability. Raw model values and the existing null FHIR event-probability fields are preserved. The saved clinical/FHIR prediction contract additionally records `researchScoreDisplay` (and the historical equivalent), its percent, formula, unit and explicit meaning. Calculation presentation version is `GOVCARE-CLINICAL-CHANGES-1.1`.

Missing, nonfinite or out-of-range raw scores remain unavailable. Exact raw 0 and 1 display as 0.00% and 100.00%; nonzero tiny/near-one values use <0.01% and >99.99% to avoid rounding them into exact endpoints. Hb, URR, eligibility/safety gates and source fingerprints are unchanged.

## Apply

Stop the existing services, extract the updated complete source and retain the existing database, configured document-storage path and both local `.env` files. From the project root run `npm ci` and `npm run build`; in `spring-api` run `mvn clean package`. Restart `start-renal-fullstack-windows.bat` or the existing `npm run dev:renal` launcher, then refresh the browser. No new database migration or training is required. Full prerequisite/setup guidance remains in `V60_CLINICAL_RESULTS_UPGRADE.md` and `RUN_SRI_LANKAN_RENAL.md`.

Existing frozen JSON snapshots retain their raw scores; the frontend can format these without modifying their stored identity. Previously generated PDF files remain immutable. To obtain the percentage presentation in a new PDF version, export a new report from the selected saved/current clinical snapshot. Predictions requiring missing patient evidence remain unavailable rather than receiving a fabricated percentage.

## Reproduce

- `npm run build`
- `node --test scripts/research-score-presentation.test.cjs scripts/ckd-clinical-dashboard.test.cjs scripts/renal-clinical-risk-graphics.test.cjs scripts/renal-api-contracts.test.cjs scripts/clinical-feature-contracts.test.cjs scripts/clinical-pdf-review.test.cjs`
- From `spring-api`: `mvn test -Dgovcare.v60.output=../verification/v61`
- With Playwright/Chromium available: `npm run test:clinical-results:browser`. This now defaults to the V61 synthetic contracts; `GOVCARE_RESULTS_QA_DIRECTORY` can select another compatible fixture directory.
- `python scripts/package-clinical-results-v61.py /absolute/path/GovCare_EHR_Clinical_Results_V61.zip`

Fresh results and clearly synthetic PDF/FHIR examples are in `verification/v61/`. Earlier V60 evidence is preserved as release history. No browser screenshot is included in the source ZIP. No live clinical probability, independent clinical validation or native Windows/PostgreSQL verification is claimed by this display update.
