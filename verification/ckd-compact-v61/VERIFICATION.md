# GovCare V61 · Compact CKD clinical risks

Tested 30 December 2026 against synthetic records on Windows. Changes are relative to pc-version-web at 0d099458.

## What changed

The previous cards displayed source coverage, explanation paragraphs and repeated history controls beside every result. A missing creatinine comparison could send the user to the timeline. The summary now shows the value, status, date when known, one reason and any essential warning. View details preserves the evidence, history and model context. Add missing data routes authorized users to the existing forms. Saving uses the existing refresh flow.

Review priority comes from the server. Urgent findings appear first and stay visible via an alert when filtered out. Missing data can overlap with an urgent or abnormal finding. Monitoring and unavailable cards remain under All. Counts therefore need not add up to the total. Normal is limited to complete, dated routine hemoglobin and potassium results with the corresponding backend signal and no historical or source-review flag. This describes the assessed rule only.

The percentage displays use the model's normalized scores. Measurements retain their reported units. Research scores, recorded findings and missing inputs stay separate. No changes were made to model weights, eligibility, thresholds, backend calculations, migrations, permissions, the installed database or the five-second launch animation.

## Visual evidence

| View | Before | After |
| --- | --- | --- |
| Desktop light | [Previous](before-light-1366-risks.png) | [Compact](after-light-1366-risks.png) |
| Desktop dark | [Previous](before-dark-1366-risks.png) | [Compact](after-dark-1366-risks.png) |
| Mobile | [Previous](before-light-390.png) | [Overview](after-light-390.png) · [Missing data](after-mobile-risks.png) |
| Synthetic cases | | [Mixed findings](after-mixed.png) · [Missing inputs](after-missing.png) |
| Web production | | [Overview](production-route.png) · [Cards](production-risks.png) · [Browser print](production-print.pdf) |
| Windows | | [Standalone assets](windows-risks.png) · [WebView2 test host](webview2.png) |

The result panel measured 2,156 CSS pixels tall at 1366 × 768, down from 3,664 in the [previous production run](../ckd-display-v61/test-results.txt) for the same synthetic case. This measures layout only. No timed clinician usability study was conducted.

## Tests and scope

- TypeScript project compilation and Vite production builds passed for web and Windows standalone.
- 88 targeted Node tests passed for CKD, renal presentation, scores and themes. The separate live port test was excluded.
- Spring Boot ran 362 tests with 357 passing and 5 opt-in JDBC tests skipped. All 5 passed in a separate run on a temporary loopback PostgreSQL 18 cluster after applying 49 SQL migrations. The test cluster was shut down.
- Chromium exercised five filters, simultaneous urgent and missing findings, complete and historical inputs, normal and abnormal signals, unavailable forecasts, errors, read-only access, numeric edge cases and expanded evidence. Four entry dialogs opened. One intercepted creatinine save triggered a refresh.
- Both themes at widths 390, 1024, 1280, 1366 and 1920 had zero measured horizontal overflow. At 1366, the lowest sampled text contrast was 5.40:1 in light mode and 7.00:1 in dark mode across 84 samples per theme. This is a sample, not a full WCAG audit.
- The production route test restored a synthetic draft and ran one assessment against intercepted API responses in both builds. WebView2 separately checked scores, an urgent finding and a trend. PDFBox opened both pages of the production browser print and located both percentages on page one.
- These UI checks used synthetic fixtures. They do not establish clinical validity or verify live patient writes. The installed EXE startup test is separate from the CKD UI checks.

## Changed project files

| File | Purpose |
| --- | --- |
| `src/components/ai/CKDRiskResultDashboard.tsx` | Summary layout and report controls |
| `src/components/ai/CkdRelatedClinicalDashboard.tsx` | Cards, filters, alerts, details and actions |
| `src/components/ai/SriLankanRenalPanel.tsx` | Review context and evidence placement |
| `src/components/ai/ckd-related-clinical-dashboard.css` | Responsive risk grid, status colors and missing input indicators |
| `src/components/ai/ckd-summary.css` | Summary spacing, themes and reporting layout |
| `src/lib/ckdRiskSummary.ts` | New display logic for server results and entry actions |
| `scripts/ckd-display.test.cjs` | Filter, measurement and forecast tests |
| `scripts/verify-ckd-display.mjs` | Synthetic interaction and layout checks |
| `scripts/verify-ckd-release.mjs` | Production route check for the new release folder |

Screenshots, browser prints, this report and [test excerpts](test-results.txt) are in `verification/ckd-compact-v61/`.

## Windows release

The separate evaluation release is at `D:\GovCare-CKD-Compact\release\windows\ckd-compact-v61\`. Drive D was used because drive C had insufficient free space for staging. The folder includes the web build, API JAR, setup program, checksums and installation notes.

- Installer file `GovCare-EHR-V61-Setup-x64.exe` (383,378,214 bytes).
- SHA-256 `716B54A22B04CE9FE409FB465399FA92839AC38D3B41A6B44AAE8F7B5F6A6492`.
- The packaged model registry check passed. The isolated installer verification passed first launch, restart, the built-in bed allocation regression and local service shutdown. The installer test used a temporary directory and its own data on this PC. It did not exercise a different Windows machine or an existing database upgrade.
- All 225 runtime assets inside the installed EXE matched the standalone web build used for route testing by SHA-256. The three previous installer hashes matched their saved checksums.
- This is an evaluation build for synthetic records. The research models remain clinically unvalidated. Allow at least 3 GB of free space for installation, plus space for data and backups.
