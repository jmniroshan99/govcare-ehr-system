# Pharmacy workspace

Open `/pharmacy` to see the current hospital. Pharmacists start in the queue. Administrators start in Overview. The inventory officer route is `/pharmacy/inventory` and does not expose the prescription queue. The active hospital is fixed by the authenticated session. Prescribers see their own prescriptions. No roles or grants are created by the migration.

## Workflow

- Type a prescription number or use a keyboard scanner. The scan dialog also accepts the existing JSON prescription QR payload. It looks up the number within the authorized queue.
- Select a prescription to inspect medicines, allergies, available batches, signature and history. Review notes stay in memory per prescription. Refresh runs every 12 seconds while visible. Reloading the browser or leaving the module clears unsaved notes.
- Verification and dispensing each require their own permission. A clarification requires a reason and sends an in-app notification to the prescriber. The original prescriber can answer in the clarification queue with signing permission. A reply returns the prescription to pending review.
- Only verified prescriptions and outstanding partial issues can be dispensed. An active medicine link and a positive prescribed balance are required. The server uses earlier completed receipts to calculate remaining quantities and applies FEFO across eligible hospital batches. Batches without a known expiry date are excluded. Stock updates, issue movements and the receipt are one transaction. A changed revision requires a refresh.
- The low-stock view includes medicines at or below their reorder level. Alerts use a 60-minute pending threshold and a 30-day near-expiry window. Dates use Asia/Colombo. The module does not infer that missing allergy data means no allergies or provide automated interaction or duplication checks.
- Record returns against an issued receipt. Returned items are logged as quarantined and do not replenish available stock or reopen prescription balances. Transfers are between locations at the same hospital. The movement journal begins at deployment. Historical receipts still count toward dispensed amounts.
- Reports use queue entry dates for status and waiting-time cohorts, event dates for dispensing, verification and movement totals, and current balances for stock. PDF exports use hospital document storage. Recent PDFs are scoped to the originating staff member, role, department and hospital. Excel exports download directly. Print auditing records requests, not physical printer completion.

## Deployment and tests

Start the normal Spring service with Flyway enabled to load `R__pharmacy_workspace.sql`. This additive migration installs views, movement and report metadata tables, and indexes. It does not backfill clinical data. Verification and dispensing clients must send the revision from `GET /api/pharmacy/prescriptions/{id}`.

Run `npm run build` and the Spring Maven tests. For the optional PostgreSQL test in `PharmacyWorkflowTest`, use a migrated disposable loopback database named `pharmacy_qa_test` with a `qa.pharmacy_marker` table containing the single purpose `DISPOSABLE`. Supply the disposable PostgreSQL password via `GOVCARE_QA_PASSWORD` and the port via the Maven property `govcare.pharmacy.qaPort`. The test inserts synthetic records in a rollback-only transaction.
