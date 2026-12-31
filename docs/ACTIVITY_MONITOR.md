# GovCare activity and audit center

Open **Audit Logs** at `/audit-logs`. The overview starts with today in Asia/Colombo. Open counts and chart bars to see matching records. Outstanding work and active sessions always show the current snapshot. Completion trends use the completion timestamp. Open a row for details, safe field changes, timing, investigation actions and timeline links where allowed. Staff can open **My activity** and **My tasks** on the role dashboard. Use the all-authorized worklist for unassigned departmental queues.

## Build and startup

Run from the repository root with Node, npm, JDK 21 or later, Maven and PostgreSQL. Use the existing deployment configuration for database, JWT, storage and allowed origins. Back up the database before migration. Test on a staging copy first.

```powershell
npm ci
npm run build
mvn -f spring-api/pom.xml package
npm run dev:full
```

The existing launcher starts Spring and Vite. The default ports are 4002 and 5300. For packaged deployment use the built Spring JAR and the Vite output together. Flyway applies [V51](../spring-api/src/main/resources/db/migration/V51__activity_monitor.sql) on startup. Existing migrations and audit rows remain intact. No permission grants or demo accounts are part of the migration. Existing sessions with no recorded expiry have unknown expiry. Sign in again for signed session references.

Some earlier installations used V51 for admission coding and V52 for CKD exports. On those databases, Flyway's checksum repair alone leaves the audit tables unchanged. The [compatibility migration](../spring-api/src/main/java/db/migration/R__Restore_activity_monitor.java) checks the recorded V51 script and installs the missing activity monitor objects in one transaction. It skips a complete installation and stops if only some of the checked objects exist. It cannot reconstruct events that failed to save during an outage.

## Data and policy

- The outer servlet filter covers mapped `/api/**` requests except OPTIONS. The server generates the correlation UUID and validates the signed session identifier. The fallback uses HTTP method, matched route template, available UUID and outcome. It excludes raw bodies, path text, query strings and exception messages. IP is the direct connection peer. Device labels are unverified client metadata.
- Domain writers preserve meaningful event names and suppress duplicate generic successes. A failed HTTP request records a separate outcome after the controller transaction exits. Authentication attempts use a separate transaction. The immutable audit trail uses UUID references independent of later staff or hospital deletion. PostgreSQL rejects updates, deletes and truncation on history, investigation and archive tables. Restrict DDL and direct database access to trusted operators. A database owner who can disable triggers remains outside these protections.
- Only allowlisted operational fields appear in change comparisons. The database sanitizes new payloads, old payloads at read time and archive copies. Historical rows may lack names, links, outcomes and session references. Existing raw historical payloads stay in the original table. Do not expose that table directly. V51 defaults historical outcome and risk to success and normal. These defaults are not verified historical outcomes.
- The [permission matrix](../ROLE_DASHBOARD_PERMISSION_MATRIX.md) describes role and hospital checks. Central downloads require REPORT_DOWNLOAD. Technical and session data require LOGIN_ACTIVITY_VIEW. My activity does not expose clinical details. An assignment does not grant access to a clinical record.
- Monitor work comes from live business tables and explicit assignments. The displayed stage is the original workflow state. A missing owner stays unassigned. Department receipt and consultation follow-up completion are explicit confirmations. The monitor does not complete clinical procedures or release results. Overdue is a separate flag. Escalation and review stay visible alongside the source stage. Follow-up dates end at the next Colombo midnight. Appointment check-in uses scheduled time.
- Administrators with USER_MANAGE can create operational assignments through Task monitor. Use staff search, select a workflow and priority, then optionally supply a ward and a due time. The owner can update the assignment. Staff transfer or role changes can leave an assignment requiring administrative review.
- Set approved deadlines per hospital and workflow in `monitor_deadlines`. Columns are hospital_id, workflow, due_minutes and escalate_minutes. Escalation is measured from creation, or the same grace interval after an explicit due time. No generic clinical deadline is seeded. Use `select distinct workflow from monitor_work` to inspect workflow names. The scheduled job checks every five minutes, up to 1,000 notices per pass, with one notice per task ID and threshold.
- The singleton `audit_policy` holds review thresholds. Defaults in ten minutes are 5 login failures, 3 denials, 200 events, 20 downloads, 10 changes to one record, 5 failed operations and 4 concurrent sessions at sign-in. Night monitoring is disabled until an overnight hour pair is configured, for example 22 and 6. Null numeric thresholds disable those checks. Review the defaults with hospital operations before deployment. A rule explains why review is useful. It cannot determine misconduct.
- `archive_days` is null until retention policy approval. When set, an hourly job copies up to 10,000 older events into the protected archive. It preserves originals and never automatically purges records. Expiration is checked every minute. Sessions are login records, not a continuous online-presence measurement.

## API

Use the existing authenticated API client. All paths below are relative to `/api/audit-logs`.

| Request | Result |
| --- | --- |
| GET /api/audit-logs | Central list with items, more, asOf and permission flags |
| GET /overview | Counts, hourly and categorical groups, security and completion trends |
| GET /mine | Staff events or authorized worklist with view=tasks |
| GET /export | Same central filters and visibility. format=csv, xlsx or pdf. summary=daily groups event counts |
| GET /alerts/{eventId} | Flagged event, up to 25 scoped supporting records and the investigation trail |
| POST /alerts/{eventId} | Append state acknowledged, assigned, investigating, escalated or resolved. Supply assignee UUID for assigned |
| GET /assignees?q=term | Up to 20 authorized staff matches |
| POST /tasks | Staff assignee UUID, workflow, priority and optional ward UUID and due timestamp with offset |
| PATCH /tasks/{id} | State in progress, failed, requires review, escalated or completed. Pass kind ack or followup for explicit confirmations |
| POST /api/audit-logs | Untrusted telemetry. Client identifiers cannot choose the actor or authoritative action |

Views are events, staff, tasks, alerts, timeline and sessions. Pagination starts at page 0. Size defaults to 30 and is capped at 100. Reuse the server asOf timestamp on subsequent pages to exclude new writes. Live refresh runs every 30 seconds on the first page and pauses while inspecting a row. Exports stop at 5,000 matches and request narrower filters. Fields include q, from, to, after, before, hospital, department, ward, role, staff, staff_id, employee_no, action, module, status, risk, patient, encounter, record, correlation, session and ip. Use local YYYY-MM-DD and HH:mm:ss. UUID references are exact. Sort and dir are allowlisted. Task bucket values include unassigned, open, overdue, escalated and attention. Saved filters stay in memory for the current visit to avoid persisting searches on shared computers.

## Event coverage

The fallback is request-level coverage. A single endpoint may perform multiple internal writes. It cannot reconstruct every internal change, infer unseen workflow steps, or observe direct database writes made outside the application.

| Module | Specific events or task sources | Remaining coverage |
| --- | --- | --- |
| Authentication and account recovery | Login success, failure, logout, expiry and signed session correlation | Authentication errors without a trusted identity stay network-only |
| Staff, users and permissions | Creation, role, override, department, status, transfer and password-reset events | No password values |
| Patient directory and self-registration | Patient creation, update, deletion, UUID views | Self-registration token excluded |
| Appointments and OPD | Creation, check-in, call, assignment, status changes, queue and visit worklists | Some transitions use route events |
| Consultation and diagnoses | Saves, completion, explicit dated follow-up confirmation | Clinical text excluded |
| Admissions, wards, beds and transfers | Identity confirmation, admission, allocation, transfer, discharge, active stay and awaiting-bed work | A missing discharge order is not inferred from an active stay |
| Laboratory and blood reports | Request, sample, results, verification, release, review and CBC events | Request stage drives tasks |
| Radiology | Order, arrival, scan, report, verification and review | Request stage drives tasks |
| Prescription and pharmacy | Creation, signing, submission, verification, rejection and dispensing | Stock changes inside dispensing share its request |
| Medicines and inventory | API activity, explicit stock-review assignments | No invented stock or inventory ledger |
| Documents | View, print, download, upload, generation, verification, release, archive, sharing and revocation | Receipt tasks for active verified department shares |
| Clinical PDFs | Preview, acceptance, source save, reuse and confirmation | Failed processing requires a persisted workflow status or failed request |
| AI, CDSS, CKD, renal and prediction services | Scoped normalization, submissions, PDF imports, demo generation and reports | Other predictions use request events. No clinical model payload in central logs |
| Hospital configuration, departments, reference data and settings | Facility creation and matched API routes | No observation of configuration edits made outside the API |
| Audit, dashboard, sessions and search | Reads, export format and view, review actions and assignment events | Browser searches and refresh requests generate their own events |
| FHIR, coding, drafts, media and PDF reporting | Matched reads, writes and report requests | Route metadata only unless an explicit writer exists |
| Integrations and offline synchronization | Separate client event types and server outcomes | External systems and queued browser operations are visible only when reported |
| Nursing, emergency, finance, mortuary and records | Existing scoped worklists, assignments and API activity | Missing clinical ledgers and offline care actions stay unavailable |
| Maintenance and failures | Session expiry, archive, overdue notices, job failures and HTTP errors | Independent external workers need their own instrumentation |

## Operational limits

Browser print requests and local text exports are best-effort telemetry. They do not prove a successful physical print or file save. Some client-only output paths and external background processes have no server signal. Existing document and AI feature tables retain their own domain-specific data. If the audit database itself is unreachable, the final request writer can only log an application error. A successful HTTP response cannot guarantee persistence of an independent fallback event during a database outage. Review links are available when an identifier is captured. Event gaps show elapsed time between visible entries. They do not establish a missed clinical step. The PDF export uses the built-in Helvetica font and may omit characters outside its encoding. Use XLSX or UTF-8 CSV for multilingual data.


## Verification report

Tests ran against a separate PostgreSQL 18 cluster on loopback, synthetic data, a separate API and temporary frontend build output. The configured hospital database was not migrated or reset.

| Check | Result |
| --- | --- |
| TypeScript and Vite production build | Passed |
| Maven package, including opt-in CKD JDBC tests | 362 passed, 0 failed, 0 skipped |
| Existing role and dashboard Node checks | 51 passed. One additional setup check failed because database/postgresql/local-role-credentials.json was absent. No credentials were generated for the working database |
| Flyway | Fresh installation through V51 and subsequent startup validation passed |
| Synthetic API | All 24 roles checked for central access, personal views and laboratory visibility. Verified hospital isolation, masked views, role-specific session and export denials |
| Workflows | Tested direct assignments, overdue and completed states, wrong-owner rejection, laboratory completion, departmental acknowledgement, follow-up confirmation and nursing dashboard access |
| Investigation | Repeated failed logins produced a critical alert. Evidence retrieval and five review actions passed. Untrusted input could not impersonate a role change |
| Results and reports | Tested time filter, sort, stable page boundaries, daily summary, download signatures for PDF, CSV and XLSX and creation of export events |
| Persistence | Verified append-only rejection, history across API restart, one archival copy, timed-out session and overdue task alert. CKD duplicate and forced rollback tests passed |
| Headless Chromium | Hospital-admin overview, filtered results, drawer, tasks and reports passed. Mobile width check at 390 px passed. Nurse dashboard opened My tasks without central audit navigation |

The browser test covers two representative roles. Full clinical journeys, every rule threshold, external integration failures, high-volume production performance, full accessibility and visual checks of every exported document were outside this run.

### Reproduce the isolated checks

Use a disposable PostgreSQL server on 127.0.0.1 port 61483 with database govcare_monitor_test. Run Spring on 127.0.0.1 port 61484 pointing only at that database. The integration script inserts synthetic hospitals and staff. Set PGHOST, PGPORT, PGDATABASE, PGUSER and PGPASSWORD for that instance and AUDIT_TEST_DATABASE to isolated. Run `node scripts/test-activity-monitor.mjs`. For Chromium coverage, set AUDIT_UI to the absolute Vite output path, GOVCARE_PLAYWRIGHT_MODULE to the installed Playwright module URL and GOVCARE_CHROMIUM_EXECUTABLE to the test browser path. Leave port 5300 available for the preview server.

For the optional CKD JDBC suite use the repository's disposable QA marker and a loopback test URL. Set GOVCARE_QA_PASSWORD for its postgres account. The Maven properties are `-Dgovcare.ckd.persistence.jdbc=true` and `-Dgovcare.ckd.persistence.url=jdbc:postgresql://127.0.0.1:61483/govcare_monitor_test`. The tests write fixtures and deliberately inject a failing database trigger into the isolated schema.

## Changed files

- [docs/ACTIVITY_MONITOR.md](../docs/ACTIVITY_MONITOR.md)
- [ROLE_DASHBOARD_PERMISSION_MATRIX.md](../ROLE_DASHBOARD_PERMISSION_MATRIX.md)
- [scripts/test-activity-monitor.mjs](../scripts/test-activity-monitor.mjs)
- [scripts/test-activity-monitor-browser.mjs](../scripts/test-activity-monitor-browser.mjs)
- [spring-api/src/main/java/lk/gov/health/govcare/ai/CkdResearchDemoService.java](../spring-api/src/main/java/lk/gov/health/govcare/ai/CkdResearchDemoService.java)
- [spring-api/src/main/java/lk/gov/health/govcare/ai/ClinicalPdfImportService.java](../spring-api/src/main/java/lk/gov/health/govcare/ai/ClinicalPdfImportService.java)
- [spring-api/src/main/java/lk/gov/health/govcare/ai/ClinicalPdfVerificationService.java](../spring-api/src/main/java/lk/gov/health/govcare/ai/ClinicalPdfVerificationService.java)
- [spring-api/src/main/java/lk/gov/health/govcare/ai/ClinicalPredictionFeatureService.java](../spring-api/src/main/java/lk/gov/health/govcare/ai/ClinicalPredictionFeatureService.java)
- [spring-api/src/main/java/lk/gov/health/govcare/audit/ActivityFilter.java](../spring-api/src/main/java/lk/gov/health/govcare/audit/ActivityFilter.java)
- [spring-api/src/main/java/lk/gov/health/govcare/audit/AuditController.java](../spring-api/src/main/java/lk/gov/health/govcare/audit/AuditController.java)
- [spring-api/src/main/java/lk/gov/health/govcare/audit/AuditMaintenance.java](../spring-api/src/main/java/lk/gov/health/govcare/audit/AuditMaintenance.java)
- [spring-api/src/main/java/lk/gov/health/govcare/audit/AuditReport.java](../spring-api/src/main/java/lk/gov/health/govcare/audit/AuditReport.java)
- [spring-api/src/main/java/lk/gov/health/govcare/audit/AuditService.java](../spring-api/src/main/java/lk/gov/health/govcare/audit/AuditService.java)
- [spring-api/src/main/java/lk/gov/health/govcare/audit/LoginActivityController.java](../spring-api/src/main/java/lk/gov/health/govcare/audit/LoginActivityController.java)
- [spring-api/src/main/java/lk/gov/health/govcare/audit/LoginAuditService.java](../spring-api/src/main/java/lk/gov/health/govcare/audit/LoginAuditService.java)
- [spring-api/src/main/java/lk/gov/health/govcare/audit/MonitorQuery.java](../spring-api/src/main/java/lk/gov/health/govcare/audit/MonitorQuery.java)
- [spring-api/src/main/java/lk/gov/health/govcare/auth/AuthController.java](../spring-api/src/main/java/lk/gov/health/govcare/auth/AuthController.java)
- [spring-api/src/main/java/lk/gov/health/govcare/dashboard/DashboardIntelligenceService.java](../spring-api/src/main/java/lk/gov/health/govcare/dashboard/DashboardIntelligenceService.java)
- [spring-api/src/main/java/lk/gov/health/govcare/documents/DocumentAuditService.java](../spring-api/src/main/java/lk/gov/health/govcare/documents/DocumentAuditService.java)
- [spring-api/src/main/java/lk/gov/health/govcare/security/JwtAuthenticationFilter.java](../spring-api/src/main/java/lk/gov/health/govcare/security/JwtAuthenticationFilter.java)
- [spring-api/src/main/java/lk/gov/health/govcare/security/JwtService.java](../spring-api/src/main/java/lk/gov/health/govcare/security/JwtService.java)
- [spring-api/src/main/java/lk/gov/health/govcare/user/UserService.java](../spring-api/src/main/java/lk/gov/health/govcare/user/UserService.java)
- [spring-api/src/main/resources/db/migration/V51__activity_monitor.sql](../spring-api/src/main/resources/db/migration/V51__activity_monitor.sql)
- [spring-api/src/test/java/lk/gov/health/govcare/ai/CkdResearchDemoServiceTest.java](../spring-api/src/test/java/lk/gov/health/govcare/ai/CkdResearchDemoServiceTest.java)
- [spring-api/src/test/java/lk/gov/health/govcare/ai/CkdSubmissionPersistenceJdbcTest.java](../spring-api/src/test/java/lk/gov/health/govcare/ai/CkdSubmissionPersistenceJdbcTest.java)
- [spring-api/src/test/java/lk/gov/health/govcare/ai/ClinicalPredictionFeatureServiceTest.java](../spring-api/src/test/java/lk/gov/health/govcare/ai/ClinicalPredictionFeatureServiceTest.java)
- [src/dashboard/RoleDashboardPage.tsx](../src/dashboard/RoleDashboardPage.tsx)
- [src/main.tsx](../src/main.tsx)
- [src/pages/AuditLogs.tsx](../src/pages/AuditLogs.tsx)
- [src/pages/LoginActivityReport.tsx](../src/pages/LoginActivityReport.tsx)
- [src/services/apiClient.ts](../src/services/apiClient.ts)
- [src/services/loginActivityService.ts](../src/services/loginActivityService.ts)
- [src/utils/download.ts](../src/utils/download.ts)
