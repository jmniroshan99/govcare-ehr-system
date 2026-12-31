# GovCare CKD two-page clinical summary

## Using the report

Open the selected patient's CKD workspace and generate a two-page PDF from a saved assessment. The workspace opens the stored PDF for preview. Download and Print use separate permission-checked endpoints. In Generated Reports, open Report History for an assessment or choose its latest version to generate a new summary.

Clinical Documents has a **CKD Assessment Reports** filter. It finds the new document title **CKD Assessment Reports / Two-Page Clinical Summary** using the existing patient document search. The archive keeps previous PDFs under their original IDs. No migration or historical re-render is required.

The Java renderer reads the saved assessment and snapshots. It performs no inference. It withholds results whose evidence does not establish eligibility. A critical alert that would exceed the available space blocks generation with an explicit review message. The report is unsigned. It includes the saved report UUID and FHIR DocumentReference, with no QR code because an authorised QR verification service was unavailable.

## Verification on 31 December 2026

| Check | Observed result |
| --- | --- |
| Isolated Maven test run using project sources, repository model artifacts and synthetic fixtures | 387 project tests discovered, 380 passed, 7 skipped, 0 failures and 0 errors |
| Skipped environment-dependent tests | Five CKD submission JDBC tests, one mortuary workflow and one pharmacy workflow |
| PDF layout and content | PDFBox checked A4 size, page headings, body font size, glyph bounds, overlap, exact stored values in fixtures and absence of embedded files. Poppler reported two 595 × 842 point portrait pages. Independent pypdf inspection found zero attachments. |
| Evidence coverage | Missing, single and dated longitudinal measurements, dialysis and outside-population cases, differing sample contexts, absent or stale predictions, signed SHAP values, long notes and identifiers, wrapped critical alerts and alert overflow |
| Storage and access | Java tests exercised scope denial, patient access, immutable version allocation, stale base rejection, snapshot contents, document title, audit metadata, FHIR identifier consistency and stored-file integrity with isolated test doubles. |
| Frontend | Production TypeScript and Vite build passed. All 46 tests in the CKD, renal and clinical-feature suites passed. |
| Chrome | The real report history component used synthetic API responses. The test compared saved preview and download bytes with the sample file, triggered the print endpoint and viewer, checked historical rows, rejected a mismatched patient event and hid restricted actions. |
| Additional account setup check | The combined 96-test frontend and role run passed 95 tests. The remaining local provisioned-account check requires the absent file `database/postgresql/local-role-credentials.json`. No credentials were created or changed. |

The synthetic preview images were rendered at 145 dpi. Both pages were visually reviewed. The sample carries demonstration identifiers and contains no live patient data. The checks did not use live patient records, a physical printer or production database writes. The primary instance on 5300 uses the tested renderer on 4002. Both health endpoints reported PostgreSQL connectivity. The second instance on 5173 and 4003 retained the previous renderer because automatic approval review blocked its restart. The frontends on 5300 and 5173 both served the updated history component. The signed-in browser was unavailable for a new EHR write.

## ICD and four-page regression check

An earlier one-time replay of the synthetic four-page snapshot passed. The latest suite includes a regression test for the complete risk list and blood pressure pairing. The original was preserved. The new local copy contains exactly two A4 pages, zero attachments and the saved coding system, suggested code, stage, G category and review band. The report distinguishes a different potassium input used for screening from the historical source result. The Chrome test now opens an earlier report and generates a new two-page version from its preview. The production build and 46 CKD frontend tests passed again.

## Reproducing the checks

Run from the repository root with Java 21, Maven, the project frontend dependencies, Playwright and Chrome. The browser check uses `GOVCARE_PLAYWRIGHT_MODULE` if Playwright is installed outside the project. Use an isolated checkout for the full Maven suite because older tests write their own demonstration artifacts.

```powershell
New-Item -ItemType Directory -Force output/pdf | Out-Null
mvn.cmd -f spring-api/pom.xml "-Dtest=CkdTwoPageSampleTest" "-Dgovcare.summary.qa.output=$($PWD.Path)/output/pdf" test
mvn.cmd -f spring-api/pom.xml test
npm.cmd run build
node --test scripts/ckd-workspace.test.cjs scripts/ckd-clinical-dashboard.test.cjs scripts/renal-clinical-risk-graphics.test.cjs scripts/renal-api-contracts.test.cjs scripts/clinical-feature-contracts.test.cjs
node scripts/verify-ckd-summary-browser.mjs
pdftoppm -png -r 145 output/pdf/GovCare-CKD-Summary.pdf output/pdf/GovCare-CKD-Summary
```

## Related risks and doctor review

Page two lists anaemia, potassium, dialysis adequacy, creatinine change, CKD progression, acute kidney injury, kidney failure, cardiovascular monitoring, kidney function (eGFR) and blood pressure. The export uses a combined pressure only for a verified pair. It prints saved findings and available review states. Missing estimates stay unavailable. A measurement or a missing observation never creates a new probability.

An assigned doctor with clinical write permission can open **Doctor review** from a saved assessment result, the latest report or its preview. The doctor must confirm review before saving. An atomic update records the first reviewer and review time with an audit entry. Existing PDFs, suggested coding and separate renal module decisions remain unchanged. Generate a new version to show a saved review in the PDF.

The Spring tests checked doctor-only access, an unassigned patient, repeated submission, the audit entry and rendering of a recorded review. The Chrome component test used synthetic API responses to exercise confirmation, recorded review, restricted controls and generation. No doctor review was submitted to the running EHR. Both the historical synthetic case and the SHAP sample were visually checked. The production build and all 46 selected frontend tests passed.

## Expanded local copy of version 3

The latest synthetic desktop export was version 3, generated 31 December 2026 at 17:53 Sri Lanka time. The local copy retains its first page with a local-copy label. Page two presents the ten areas first, followed by saved model outputs and review information. The source did not establish whether the blood pressure readings were paired, so both are listed separately. No additional diagnostic assessment was made. The export and the original saved record were left intact. PDF inspection verified both portrait A4 pages, all ten area labels, ICD coding, screening scores and the absence of embedded files.

## Modified and added files

- `output/pdf/CKD-All-Related-Risks-v3.pdf`
- `output/pdf/CKD-All-Related-Risks-v3-1.png`
- `output/pdf/CKD-All-Related-Risks-v3-2.png`

- `output/pdf/26265-related-risks.pdf`
- `output/pdf/26265-related-risks-1.png`
- `output/pdf/26265-related-risks-2.png`
- `spring-api/src/main/java/lk/gov/health/govcare/ai/CkdAssessmentReportController.java`
- `spring-api/src/main/java/lk/gov/health/govcare/ai/CkdGeneratedReports.java`
- `src/components/ai/CkdDoctorReview.tsx`
- `src/components/ai/ckd-generated-reports.css`


- `output/pdf/26265-two-page.pdf`
- `output/pdf/26265-two-page-1.png`
- `output/pdf/26265-two-page-2.png`
- `output/pdf/GovCare-CKD-Summary-1.png`
- `output/pdf/GovCare-CKD-Summary-2.png`
- `output/pdf/GovCare-CKD-Summary.pdf`
- `scripts/verify-ckd-clinical-dashboard-browser.mjs`
- `scripts/verify-ckd-outlook-browser.mjs`
- `scripts/verify-ckd-summary-browser.mjs`
- `spring-api/src/main/java/lk/gov/health/govcare/ai/CkdAssessmentReportService.java`
- `spring-api/src/main/java/lk/gov/health/govcare/ai/CkdConcisePdfReport.java`
- `spring-api/src/test/java/lk/gov/health/govcare/ai/CkdAssessmentReportTest.java`
- `spring-api/src/test/java/lk/gov/health/govcare/ai/CkdEstablishedEvidencePdfTest.java`
- `spring-api/src/test/java/lk/gov/health/govcare/ai/CkdFourPagePdfTest.java`
- `spring-api/src/test/java/lk/gov/health/govcare/ai/CkdOutlookUiAndPdfTest.java`
- `spring-api/src/test/java/lk/gov/health/govcare/ai/CkdPdfTestSupport.java`
- `spring-api/src/test/java/lk/gov/health/govcare/ai/CkdSavedEvidencePdfLayoutTest.java`
- `spring-api/src/test/java/lk/gov/health/govcare/ai/CkdTwoPageSampleTest.java`
- `spring-api/src/test/java/lk/gov/health/govcare/ai/ClinicalFeatureUiAndPdfTest.java`
- `spring-api/src/test/java/lk/gov/health/govcare/ai/ClinicalIntelligenceConsistencyTest.java`
- `spring-api/src/test/java/lk/gov/health/govcare/ai/ClinicalResultCalculationsTest.java`
- `spring-api/src/test/java/lk/gov/health/govcare/ai/RenalReadinessPdfTest.java`
- `spring-api/src/test/java/lk/gov/health/govcare/ai/RenalSixModuleReportTest.java`
- `spring-api/src/test/java/lk/gov/health/govcare/ai/SriLankanRenalReportTest.java`
- `src/components/ai/CKDRiskResultDashboard.tsx`
- `src/components/ai/CkdFiveYearOutlook.tsx`
- `src/components/ai/CkdGeneratedReports.tsx`
- `src/components/ai/CkdRelatedClinicalDashboard.tsx`
- `src/components/ai/SriLankanRenalPanel.tsx`
- `src/pages/patients/PatientDocuments.tsx`
- `src/services/aiCdssService.ts`
- `verification/ckd-two-page-summary/VERIFICATION.md`
