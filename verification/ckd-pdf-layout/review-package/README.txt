GovCare CKD PDF export review package
Verified 28 October 2026 (Asia/Colombo)

These are synthetic software QA artifacts, not real patient records or clinical validation.

Start with preview-all-pages.png, then open the matching PDF or full-size page PNGs.

CONTENTS
- govcare-ckd-corrected-synthetic.pdf: 21-page actual authenticated application export of the existing synthetic patient and saved assessment shown in the reported screenshot.
- short-synthetic.pdf: 3-page missing-data report generated through the production report renderer by a regression fixture.
- long-synthetic.pdf: 23-page stress fixture with long notes, identifiers, multiple observations, and multi-page tables.
- pages/report, pages/short, pages/long: every page rendered to PNG, with text-geometry summaries. Short and long contact sheets are also included.
- qa: sanitized actual export, browser download, and image comparison evidence. No passwords or authorization tokens are included.

VERIFIED
- Java suite: 358 tests total, 353 passed, 5 optional database tests skipped.
- Frontend PDF contract checks: 7 passed.
- Actual Spring/PostgreSQL report generation and authorized PDF download passed.
- Real Chromium UI sign-in, production generateCkdReport/downloadGeneratedCkdReport frontend functions, and actual browser download passed. Patient-workspace button navigation was not part of that browser check.
- All 47 page PNGs exactly match the final visually reviewed page PNGs by SHA-256; PDF creation metadata is excluded from this comparison.
- All page text stays within the checked page safety inset. Visual review confirmed headers, footers, readable source tables, complete ordinary table rows, and the clinician review form/disclaimer.
- Export did not create or change stored clinical observations, assessments, model predictions, clinical snapshot counts, or the selected saved snapshot digest. No model inference request was issued by the frontend export.
- Existing clinical rules, source values, research limitations, and patient access controls are preserved.

INTERPRETATION
The actual report is longer than the original 15-page report because readable fonts and structured source tables replace dense small-text paragraphs. Distinct source observations and provenance remain available. Only confirmed repeated presentation is consolidated.

REVIEW SCOPE
The actual report uses the existing explicitly synthetic SYNTH-ENHANCE patient, assessment a618f2f2-a428-4a46-bffd-c40170d7e714, and saved clinical snapshot 6372ad3b-23b7-446f-b5a0-a8ba06d0162c. The two other PDFs are renderer stress fixtures. Neither those fixtures nor this work establishes clinical validation.
