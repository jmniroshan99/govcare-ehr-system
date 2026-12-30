# GovCare V61 bed allocation verification

30 December 2026 · Windows x64 · PostgreSQL 18

## What changed

The old API returned 250 suggestions and then 249 after reservation on a fresh test database. It only returned available beds, so the reserved bed disappeared. An allocation after discharge returned HTTP 200 and reactivated the admission. Creating an internal transfer returned HTTP 500 because the query referenced the nonexistent admissions.department_id column. Source department now comes from the current ward. Inter-hospital creation also locked nullable outer joins. The corrected query locks the source admission.

The updated API rechecks assignment, reservation ownership, expiry, hospital, active status and clinical restrictions inside the transaction. Existing unique indexes protect active assignments. New and existing admissions, transfer paths, the bed board and reporting use consistent location and occupancy checks. The Admissions page shows server data first. Its local preview is explicitly separated. Editing a search clears the prior selection. Existing patients with beds are directed to transfer.

Use Admissions > New admission to admit a new patient. Use Admissions > Bed allocation for an existing active admission without a bed. For an occupied admission, choose Transfer. Cleaning remains required before reuse. The previous five-second logo timing and authentication configuration were preserved.

## Read-only review of the existing web database

- 2,015 active admissions and none unassigned. The bed inventory included 2,015 occupied and 6,254 available.
- No mismatches in the checked bed-to-assignment, assignment-to-admission, bed-to-ward, room-to-ward or reservation links. No expired active reservations were found in that snapshot.
- **One record needs authorized review.** An active admission hospital differed from the patient's recorded hospital without a matching confirmed or completed inbound transfer. Check the admission, patient registration and transfer history before making any correction. This could reflect a legitimate referral. No patient identifiers are included here.
- No existing data was changed or repaired. The installed Windows database was left closed and was not audited. Only synthetic databases were used for writes. PostgreSQL backups of the disposable test baselines were created before fixture changes.
- The existing web database reports migrations through V52. This checkout contains web migrations through V50 and the desktop-only V62. No migration files or production schemas were changed. Validation on the live V52 database and an in-place upgrade were outside the isolated tests.

## Evidence

- Compiled the production TypeScript and Vite bundles. The normal web build uses the local API at 127.0.0.1 port 4002. The packaged EXE uses port 17402.
- The final Maven suite completed 362 tests with 357 passed, zero failures or errors and five skipped opt-in CKD JDBC tests. The isolated copy initially lacked synthetic PDF fixtures. These were supplied. A one-second mock ML client test timed out during compression and passed on the full rerun.
- Fresh web test database on port 18432 with the packaged Spring JAR on 18402. Flyway validated and applied 49 migrations through V50. It reported the schema up to date after restart. The five active assignments retained identical IDs, patients, admissions, bed IDs and statuses. Four assignments in the primary hospital were also retrieved through authenticated HTTP after restart. The other assignment was in a second synthetic hospital.
- A test-only constraint forced a late movement write to fail. The assignment count stayed zero and the selected bed and admission were unchanged. The constraint was removed from the test database. Both concurrent request tests yielded one success and one HTTP 409 conflict.
- Chromium tested the production frontend on loopback with a synthetic account. Sign-in was actionable after approximately 5.5 to 5.7 seconds. Changing the search cleared old cards. Re-selecting, reserving and confirming produced one active assignment. The live admissions table opened a transfer with that admission selected.
- The separately installed EXE used a fresh verification database and confirmed 50 migrations through V62. The test used WebView2 startup and health checks, a test administrator, real reserve, suggestions and allocation API calls, SQL verification of the linked records, restart and clean service shutdown. The full browser interaction test ran in Chromium. Windows testing used the packaged verification mode, with no real patient records or personal credentials.
- This is an unsigned evaluation build. The live servers and existing installed application were not replaced. Back up the target database and documents before any deployment. Keep API and web builds together.

### Synthetic API checks

- PASS admission search, wards, rooms, beds, clinical restrictions
- PASS rollback after a forced movement-history failure
- PASS reservation ownership, confirmation, duplicate prevention, occupied bed protection, nurse census
- PASS concurrent requests for one bed and two beds for one admission
- PASS expiry on refresh, stale confirmation refused, direct allocation
- PASS identity, atomic admission, direct transfer, discharge, closed admission protection
- PASS ward transfer from request through completion and source bed cleaning
- PASS maintenance, room closure, dashboard and availability parity
- PASS hospital boundary, authorized staff access and portal denial
- PASS movement history, audit, notifications, cancellation ownership, release and reassignment
- PASS facility totals and inter-hospital bed transfer
- Verified synthetic run f5b58316

### Windows release

- Updated installer in release/windows/bed-allocation-v61/GovCare-EHR-V61-Setup-x64.exe
- SHA-256 4FE05ADBF84FCF0994E87CBED6E900091997855B9AA89DA45BCD6302D16BE0CB
- Original installer SHA-256 remains 8BE4DE3059767B5C7C0DE6D912D6B27F242EC431C663A3392B81AB217BBA22E8
- Web output in release/windows/bed-allocation-v61/web and API in release/windows/bed-allocation-v61/api/server.jar
- Spring JAR SHA-256 BD54E8167EC3155EF2C1815E68DF14632B1BF1BD0D847DC7E3F8641ABA2E84BC
- Build and verification scripts support -ReleaseFolder bed-allocation-v61. To reproduce, choose a fresh release folder and use the same name for both scripts. The installer verifier uses its own disposable installation. Run scripts/verify-bed-allocation.mjs only with the isolated database and test account described in its header.

## Files changed from bd824c0d

- .gitignore
- desktop/windows/LocalServer.cs
- scripts/build-installer.ps1
- scripts/build-windows.ps1
- scripts/verify-bed-allocation.mjs
- scripts/verify-windows-installer.ps1
- spring-api/src/main/java/lk/gov/health/govcare/admission/AdmissionController.java
- spring-api/src/main/java/lk/gov/health/govcare/admission/AdmissionService.java
- spring-api/src/main/java/lk/gov/health/govcare/dashboard/DashboardIntelligenceService.java
- spring-api/src/main/java/lk/gov/health/govcare/facility/FacilityAdministrationService.java
- spring-api/src/main/java/lk/gov/health/govcare/reference/ReferenceDataService.java
- spring-api/src/main/java/lk/gov/health/govcare/transfer/InterHospitalTransferService.java
- spring-api/src/main/java/lk/gov/health/govcare/ward/BedAllocationService.java
- spring-api/src/main/java/lk/gov/health/govcare/ward/InternalTransferService.java
- spring-api/src/main/java/lk/gov/health/govcare/ward/WardBedService.java
- spring-api/src/main/java/lk/gov/health/govcare/ward/WardDtos.java
- spring-api/src/main/java/lk/gov/health/govcare/ward/WardWorkflowSupport.java
- src/components/forms/AsyncSearchableSelect.tsx
- src/components/selectors/EntitySearchSelectors.tsx
- src/pages/AdmissionsManagement.tsx
- src/pages/NewAdmission.tsx
- src/pages/transfers/InterHospitalTransfers.tsx
- src/pages/transfers/InternalTransfers.tsx
- src/pages/wards/BedAllocation.tsx
- src/pages/wards/BedBoard.tsx
- src/pages/wards/WardDashboard.tsx
- src/pages/wards/WardManagement.tsx
- src/services/wardService.ts
- src/types/ward.ts
- verification/bed-allocation-v61/VERIFICATION.md
