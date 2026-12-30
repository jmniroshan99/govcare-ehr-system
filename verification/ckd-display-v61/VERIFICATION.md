# GovCare EHR V61 CKD display verification

This release changes how existing results are displayed on `/ai-cdss/ckd`. It uses the existing patient-scoped prediction, history, review and reporting services. No database migration, patient data update, authentication change, training change or scoring change was required. The five-second startup animation was left intact.

## What changed

The old gauge and bar converted normalized values to a percentage and then divided them by 100 for display. The report printed the underlying decimals. Both paths now use their existing research score formatters. A value of 0.9999 displays as **99.99%**, 0.9997 as **99.97%** and 0.125 as **12.50%**. Invalid, missing and already scaled out-of-range inputs display as unavailable. Exact endpoints remain 0.00% and 100.00%. The shared formatters preserve <0.01% and >99.99% for extreme non-endpoints.

The percentage is an uncalibrated model output. The review band is the stored classifier band. The review state comes from the renal module summary. History uses the review status supplied for each screening. The stored data, model limitations and complete report attachment remain available. No clinical thresholds were added.

The earlier risk panels used fixed pale gradients and dark text across both themes. Theme colors, a responsive grid, labeled review flags, recorded dates and expandable evidence replace that layout. A missing module review state in older responses previously caused a render error. Missing status now stays unavailable. The results page previously scrolled on a timer that could fire before the result existed. It now scrolls after React renders it.

Input coverage is the share of required input slots recorded across the seven mapped assessments. Shared inputs can count in multiple assessments. Urgent and abnormal counts can overlap. Two additional cards show eGFR and blood pressure evidence. Only a verified pair is shown as a combined BP reading. Trends separate units and sampling contexts. A reference mark is shown only when the response supplies the appropriate threshold. Stored model outputs and verified measurements remain separate.

## Visual evidence

| View | Before | After |
|---|---|---|
| Dark summary | [Original](before-dark-1366.png) | [Updated](after-dark-1366.png) |
| Dark risks | [Original](before-dark-1366-risks.png) | [Updated](after-dark-1366-risks.png) |
| Light summary | [Original](before-light-1366.png) | [Updated](after-light-1366.png) |
| Light risks | [Original](before-light-1366-risks.png) | [Updated](after-light-1366-risks.png) |
| Mobile | [Original](before-dark-390.png) | [Updated](after-dark-390.png) |

[Production route](production-route.png) · [Production assessment cards](production-risks.png) · [WebView2](webview2.png) · [Trend](after-chart.png) · [Mobile trend](after-chart-mobile.png) · [Explanations](after-why.png)

The component comparisons use the same saved synthetic renal snapshot and test screening values. To render the baseline only, the older fixture's missing module review field was populated from its existing clinical review state. The updated screen accepts that original snapshot unchanged.

## Verification

- TypeScript project build and Vite production builds passed for the web and Windows client.
- [Test output](test-results.txt) includes 85 passing Node tests covering CKD, renal contracts, theme contrast, score formatting, precision and time. The separate Django live check initially failed when its cleanup hook attempted to remove the server's working directory before stopping it. The same assertions passed in a temporary copy with shutdown before deletion. The repository's unrelated live-test harness remains unchanged.
- The Spring suite passed all 362 tests, including all five opt-in CKD persistence tests against disposable PostgreSQL 18 on loopback. All 49 existing versioned SQL scripts were applied in order. The previous JDBC test expected no source observations after persisting 17 manual inputs. The loader retains manual rows for evidence. The revised test checks all 17 rows, no verified flags, no collection timestamps and zero verified trend points. The loader and its clinical logic were unchanged.
- Chromium checked 1920×1080, 1366×768, 1280×720, 1024×768 and 390×844 in both themes. All ten component views had zero document overflow. Of 154 visible text elements sampled in each 1366px view, the lowest measured foreground/background ratios were 4.78 in light mode and 6.83 in dark mode. This sample does not constitute a full accessibility audit.
- The production browser test restored a synthetic draft, submitted 17 inputs, checked both scores and an alert, and navigated to the risk cards. The top of the result was at 128px, below the navigation. API calls in browser tests were intercepted. Tests also covered six time periods, both blood pressure series, incompatible units, unverified sources, completed review state and missing scores. The component made one overview request and a single on-demand history request.
- [Printed dashboard](production-print.pdf) uses three A4 pages for the synthetic case. [Server PDF](synthetic-saved-report.pdf) uses a separate stress fixture with deliberately long names and 27.10% and 81.00% scores. PDFBox tests checked the four-page limit, text boundaries, overlap and original source attachment. Both outputs were rendered for inspection.
- The standalone WebView2 fixture rendered both percentages and a priority finding, then opened a measured trend. This is a separate check from the packaged app startup test. No real account, clinical record, live model prediction or existing installation was used. The research outputs remain unvalidated for patient care.

- Windows installation passed checksum verification, temporary install, first start and restart. Both launches passed the existing bed allocation regression and clean service shutdown checks. The test installer used its own disposable data directory. The production client was rebuilt after the scrolling fix, then packaged with the already tested server payload and the project’s Inno Setup definition. This was a clean install test, not an upgrade of an existing patient database.

## Release

The local release is in `release/windows/ckd-display-v61/`. It includes the Windows x64 installer, instructions, checksum, production web assets under `web/` and the matching Spring server under `api/`. These generated files are outside version control.

Installer SHA-256  
`D627A4FF242BA07630E267BA5BDD4B29A81E9D7620BE6D6533798D6DCA655A92`

Both previous installers matched their original SHA-256 files. Packaging used an isolated build folder, the project's standalone WebView2 build, packaged Spring and renal runtimes, and the existing Inno Setup definition.

## Reproduction

Run `node scripts/verify-ckd-display.mjs` with Playwright available or set `GOVCARE_PLAYWRIGHT_MODULE` to its module URL. The optional `GOVCARE_CKD_WEBVIEW_TEST` points to the compiled x64 test host from `scripts/CkdDisplayWebViewTest.cs`, alongside the project's WebView2 Core, WinForms and loader DLLs. Run `node scripts/verify-ckd-release.mjs` after building the release web directory. The browser tests use loopback ports 18561 and 18562 and synthetic API responses.

## Changed and added files

- `scripts/CkdDisplayWebViewTest.cs`
- `scripts/ckd-display.test.cjs`
- `scripts/verify-ckd-display.mjs`
- `scripts/verify-ckd-release.mjs`
- `spring-api/src/main/java/lk/gov/health/govcare/ai/CkdConcisePdfReport.java`
- `spring-api/src/main/resources/ckd-report-logo.png`
- `spring-api/src/test/java/lk/gov/health/govcare/ai/CkdFourPagePdfTest.java`
- `spring-api/src/test/java/lk/gov/health/govcare/ai/CkdSubmissionPersistenceJdbcTest.java`
- `spring-api/src/test/java/lk/gov/health/govcare/ai/ClinicalIntelligenceConsistencyTest.java`
- `src/components/ai/CKDRiskResultDashboard.tsx`
- `src/components/ai/CkdRelatedClinicalDashboard.tsx`
- `src/components/ai/ClinicalResultDetails.tsx`
- `src/components/ai/RenalClinicalModules.tsx`
- `src/components/ai/RenalTrendsDashboard.tsx`
- `src/components/ai/SriLankanRenalPanel.tsx`
- `src/components/ai/ckd-related-clinical-dashboard.css`
- `src/components/ai/ckd-summary.css`
- `src/lib/ckdDisplay.ts`
- `src/pages/CKDAICDSS.tsx`
- `src/services/aiCdssService.ts`
- `src/services/renalIntelligenceService.ts`

Evidence in `verification/ckd-display-v61/`

- `after-assessments.png`
- `after-chart-mobile.png`
- `after-chart.png`
- `after-dark-1024.png`
- `after-dark-1280.png`
- `after-dark-1366-risks.png`
- `after-dark-1366.png`
- `after-dark-1920.png`
- `after-dark-390.png`
- `after-light-1024.png`
- `after-light-1280.png`
- `after-light-1366-risks.png`
- `after-light-1366.png`
- `after-light-1920.png`
- `after-light-390.png`
- `after-trends.png`
- `after-why.png`
- `before-dark-1366-risks.png`
- `before-dark-1366.png`
- `before-dark-390.png`
- `before-light-1366-risks.png`
- `before-light-1366.png`
- `before-light-390.png`
- `browser-print.pdf`
- `production-print.pdf`
- `production-risks.png`
- `production-route.png`
- `synthetic-saved-report.pdf`
- `test-results.txt`
- `VERIFICATION.md`
- `webview2.png`
