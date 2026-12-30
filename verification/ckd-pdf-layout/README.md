# CKD PDF export correction - 28 October 2026

## Root causes and fixes

The exact 15-page synthetic report from the screenshot was reproduced. Small raw-text paragraphs, splitting summary cards, forced page breaks, non-repeating table headings and crowded footer metadata caused the poor presentation.

- Evidence appeared in both the current feature list and dated trend. Only fully identical rows are now consolidated; different dates, source records, specimens and other provenance remain distinct.
- The renderer read an abbreviated review and omitted the saved reason, revised interpretation, author and time. It now resolves the complete saved review, including intentionally empty latest notes.
- Shared embedded fonts, wrapping, line spacing, table headers, page reserves and heading placement apply across the CKD report. Measurement rows stay together when they fit a page; oversized rows can continue.
- Overview rows remain together and sections flow into available space. Empty sections explain what was not saved; missing model metadata is described explicitly.
- Dates use UTC with recorded precision, including JDBC timestamps. The unchanged saved clinical snapshot is embedded as saved-clinical-snapshot.json, preserving original timestamps, units, identifiers and provenance.
- Export previously recalculated eGFR forecasts through both overview and report methods. Report-only reads now load compatible saved patient/hospital-scoped forecasts recorded by the assessment time. Missing or malformed output stays unavailable; original forecast origins remain in the chart.
- Authorization, access checks, clinical thresholds, research limitations and normal prediction workflows remain intact. Export creates normal report/document records without creating clinical measurements, assessments, predictions or clinical snapshots.

## Changed source

All production changes are in spring-api/src/main/java/lk/gov/health/govcare/ai/:

- CkdPdfLayout.java: shared presentation helpers.
- ClinicalPdfData.java: lossless evidence consolidation and full saved reviews.
- ClinicalIntelligencePdfSummary.java: overview, evidence, review and provenance.
- CkdAssessmentReportService.java: flow layout, repeating headers, cover/footer, precise dates and saved-output-only calls.
- RenalTrendPdf.java: chart/source flow and grouped exclusion provenance.
- CkdOutlookReport.java: shared layout, timestamps and saved reviews.
- PredictiveIntelligenceService.java: report-only measured overview and saved forecast retrieval.

New tests: ClinicalPdfDataTest, CkdSavedEvidencePdfLayoutTest, PredictiveReportReadOnlyTest. Existing report/UI PDF tests were updated for intentional UTC formatting, readable source labels and whitespace normalization.

## Verification evidence

Final regression result: 358 Java tests run, 353 passed, no failures/errors, and five opt-in JDBC tests skipped. All seven frontend download/renal API contract tests passed. Actual authorized export and real Chromium download passed with unchanged clinical state. The actual, missing-data and stress reports contain 21, 3 and 23 pages respectively; every rendered page was visually reviewed and checked for content bounds.

- all-tests.log: complete Java suite.
- frontend-contract-tests.log: frontend PDF download and renal endpoint contracts.
- live-export.json: actual authorized report generation/download, anonymous denial, correct headers and report listing, unchanged clinical state and saved snapshot digest.
- browser-download.json: real Chromium UI sign-in and production frontend generation/download functions, valid file/name, no runtime error or inference request.
- baseline/: all 15 original pages, extracted text, geometry and contact sheet.
- Final preview directories contain every rendered page, extracted text and page geometry.

Fixtures cover missing data, long notes, 75 evidence rows, long identifiers/URLs and multi-page tables. Tests check selectable text, exact UTC precision, all-page bounds, heading placement, repeated headers, complete notes and identifiers, distinct provenance, and the unchanged embedded snapshot.

## Review files and use

Final PDFs and the all-page preview sheet are in output/pdf/ckd-export-fixed/.

Generate a fresh report to use the corrected renderer. Previously saved reports and already downloaded PDFs remain immutable.

## Remaining limits

Five opt-in JDBC persistence tests need their dedicated disposable integration harness and are reported as skipped; the actual local PostgreSQL export was verified using an existing explicitly synthetic patient. Browser testing covers UI authentication and production frontend export/download functions, rather than navigating the patient-workspace report button. This work does not establish clinical model validation.

Only synthetic clinical data is in the verification fixture. Operational QA credentials remain outside this repository. Live scripts guard the synthetic patient and QA facility before creating reports.

## Repeat checks

From spring-api, with Java 21 and Maven:

    mvn "-Dgovcare.build.directory=target-pdf-qa" test

From the repository root:

    node --test scripts/ckd-report-download.test.cjs scripts/renal-api-contracts.test.cjs
    node verification/ckd-pdf-layout/export-real.mjs
    node verification/ckd-pdf-layout/browser-download.mjs

Live scripts require the existing private local QA session and guarded synthetic fixture. They are not production test runners. Rendering uses cached PDFBox dependencies through render-pdf.ps1 because Poppler is absent here.
