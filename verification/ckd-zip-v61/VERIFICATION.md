# GovCare V61 CKD report ZIP

Open a saved CKD assessment with review access. Below the clinical evidence, choose **Download all results (ZIP)**. [See the control](zip-control.png).

The selection covers one patient, one assessment and the current clinical snapshot, including all cards regardless of the selected filter. The server authorizes and saves its usual PDF in the patient record. The browser builds the ZIP locally. It is unencrypted and should be kept in approved storage. There is no bulk export of other patients, unrelated documents or prior assessments.

| File | Contents |
| --- | --- |
| 01-CKD-assessment.pdf | Original saved report returned by the report service |
| 02-Clinical-summary.txt | Assessment identifiers, scores, limitations, review findings and nine card summaries |
| 03-Related-risks.csv | All nine cards with reasons, dates, missing inputs, alerts and available forecasts |
| 04-Measurements.csv | Verified dated measurements included by the snapshot's timeline. A header-only table means none qualified. |

## Evidence

The synthetic example archive was downloaded from the production web build with intercepted API responses. Its PDF is a synthetic browser print supplied as a test response. This verifies that the ZIP preserves the supplied document. No live patient export or clinical validation was performed.

Both standalone and web assets passed the Chromium assessment and ZIP tests. Only Urgent was selected. All nine cards and eight eligible synthetic measurements were exported. Incorrect patient metadata and a malformed PDF both blocked downloads. A separate WebView2 test host downloaded a ZIP from the fixture and checked that the PDF matched. All three archives passed CRC and CSV row checks.

The TypeScript and production builds passed. The 88 earlier targeted tests and two new ZIP tests passed. The latter check missing scores, absent measurements, excluded inputs, CSV quoting and spreadsheet formulas. See [test excerpts](test-results.txt).

## Files changed for ZIP support

- `package.json` and `package-lock.json` declare the already installed fflate library directly.
- `src/components/ai/CKDRiskResultDashboard.tsx` coordinates report requests and cancellation.
- `src/components/ai/SriLankanRenalPanel.tsx` provides the permission-aware export action.
- `src/components/ai/CkdRelatedClinicalDashboard.tsx` and `src/components/ai/ckdRiskRows.ts` share displayed rows with the exporter.
- `src/components/ai/ckdReportZip.ts` builds the ZIP.
- `src/services/aiCdssService.ts` shares the existing authenticated PDF fetch and download behavior.
- `scripts/verify-ckd-release.mjs`, `scripts/verify-ckd-display.mjs`, `scripts/CkdDisplayWebViewTest.cs` and `scripts/ckd-report-zip.test.cjs` cover the export.

The package is stored separately in `D:\GovCare-CKD-Reports\release\windows\ckd-zip-v61`. The existing installation, database, ML models and older installers were left in place.

The temporary installation passed first start and restart. All 227 embedded runtime assets matched the Windows build tested in Chromium. The installation test used an isolated database on the build PC.
