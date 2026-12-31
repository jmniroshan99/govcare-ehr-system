# GovCare mortuary workflow

Open **Mortuary** at `/mortuary`. Report a death from an active admission, the bed board, the allocation screen, the ward dashboard, the selected nursing patient, a doctor workspace or emergency. The reporter selects a responsible clinician and explicitly confirms the report. The clinician must review and confirm separately. The system never derives a death or cause from an observation.

## Finding the workspace

Go to **Clinical Care → Mortuary** or use the module search. Select the archive icon to open the overview or the chevron to expand the sections. The sidebar and workspace selector use the same permission list. A phone uses a second selector for the sections inside a case.

| Sidebar group | Values for `/mortuary?tab=…` |
| --- | --- |
| Main | `overview`, `tasks` |
| Clinical & transfers | `report`, `confirmation`, `incoming`, `register` |
| Storage & family | `storage`, `cleaning`, `property`, `family`, `unclaimed` |
| Documents & release | `documents`, `legal`, `postmortem`, `release` |
| Oversight | `reports`, `history`, `settings` |

Use `case=<uuid>` to open a case within a section. Report links from wards continue to use `/mortuary?report=1`. The scanner field accepts the opaque tag with or without hyphens. Dashboard totals can overlap. For example, a case in storage can also be under a legal hold. A transfer task is created on confirmation and a receipt is generated on handover. Neither needs a separate manual action.

The badge counts incomplete work assigned to the user or available to the user's role, within the authorised scope. Monitoring roles see the outstanding count in their scope. The count refreshes on successful writes, on return to the page and every minute while visible. The task register also includes completed-today history. A task assignment never grants permission to perform its associated action.

### Reading the overview

The six cards open filtered workspaces. **Awaiting collection** shows release approvals pending physical collection. **Overdue tasks** counts tasks, so a case with multiple delayed steps can contribute more than once. The register's **Overdue** filter counts cases. Roles without storage access see a documents card instead of capacity. The occupancy chart always covers current slots at the selected facility.

**Requires attention** shows the highest-ranked open item. The full list is available at `/mortuary?tab=tasks&queue=attention`. It prioritises escalated, overdue and urgent items, then outstanding clearance, identity, examination, documentation, unclaimed and approval reviews. It does not make clinical or legal decisions. The personal queue at `/mortuary?tab=tasks&queue=assigned` includes named assignments and unclaimed work for the current role. The overview shows up to four tasks and four recent events independent of register page number.

Use **More filters** in the register for department, ward, officer and storage location. Date presets use Colombo calendar dates. Search accepts keyboard scanner input. The page refreshes at one-minute intervals while visible. If a request fails, use **Retry** or supply the error reference to hospital IT. Missing data must never be read as a count of zero.

If the Spring log reports `No static resource api/mortuary`, check which process is serving the configured API port. A frontend refresh cannot load a new Java controller into an older JVM. During an approved maintenance window, stop the old development stack and start `npm run dev:full` in the project root. That launcher recompiles the backend and runs Flyway on the configured database. Check the printed frontend and API ports and verify an authorised request to `/api/mortuary?tab=overview` and `/api/mortuary/badge`.

## Deployment and hospital sign-off

The Spring application applies [R__zz_mortuary.sql](../spring-api/src/main/resources/db/migration/R__zz_mortuary.sql) through Flyway. It runs after the V51 compatibility migration and leaves both historical V51/V52 versions intact. Test a backup on staging first. Use the existing protected storage root and back up both PostgreSQL and the document volume together. Restrict direct database and storage access to authorised operators.

The [Ministry of Health divisional hospital manual, chapter 20](https://www.health.gov.lk/wp-content/uploads/2022/08/DH-Manual-edited-Jan-2025-New-compressed.pdf#page=152) describes medico-legal and brought-in-dead procedures. Its scope does not establish a particular hospital's current release checklist. Validate local procedures and current circulars with the responsible hospital and medico-legal authorities before clinical deployment. Generated receipts and labels are internal evidence. A captured signature records acknowledgement and does not provide a certificate-backed digital signature.

**No policy is seeded.** The application blocks external intake, documentation sign-off, approval and handover without the applicable current policy. A deployment administrator provisions one `mortuary_policy` row per hospital through a controlled database change. Use actual approved values supplied by the institution. The application exposes no policy override endpoint.

Deploy [R__zzz_mortuary_operations.sql](../spring-api/src/main/resources/db/migration/R__zzz_mortuary_operations.sql) through Flyway after the base migration. It records a baseline for existing policies, captures subsequent changes, adds append-only routing history, and indexes tag and task searches. Policy history records the database change time, database account, approving authority and policy reference. Keep the signed approval evidence with the referenced institutional record. A baseline timestamp is when that policy was first observed. It cannot recover earlier revisions or establish the original approval date.

**Mortuary settings** requires a super administrator or hospital administrator with `SETTINGS_MANAGE`. Choose a facility and apply the filter before editing. The administrator can select default active mortuary and records officers, enable one generic reminder per overdue task and review historical changes. Routing changes require a reason, confirmation and the current revision. They apply to new unassigned tasks only. Named clinical and legal assignments and the release approval queue retain their independent checks. The existing deadline job checks reminders every five minutes. The approved policy controls intervals, release authority, original documents, witnesses, retention and external intake. Those fields are read-only in the workspace. Mortuary officers manage capacity through the storage board.

Use Home referral or Estate referral only for authorised external intake. Both start a legal review hold on confirmation in GovCare as a conservative software safeguard. A hold by itself is not a legal determination that an inquest is required.

| Column | Approved input |
| --- | --- |
| hospital_id | Existing hospital UUID |
| reference, approved_by, valid_until | SOP revision reference, approving authority and final valid date in Sri Lanka |
| witnesses | Number of distinct witness references required at collection |
| required_documents | PostgreSQL text array of original document categories required for all cases at the facility |
| approvers | UUID array of authorised active mortuary officers in this hospital |
| legal_officers | UUID array of authorised medical or pathology officers. Each case also needs a named assignment |
| due_minutes, escalate_minutes | Optional operational intervals from task creation. Escalation must follow the due time |
| retention_reference | Approved retention schedule reference. There is no automatic purge |
| allow_external | Explicit permission to intake emergency, brought-in-dead and unidentified cases outside admissions |

Original document categories are `DEATH_NOTIFICATION`, `MEDICAL_CONFIRMATION`, `CAUSE_OF_DEATH`, `POLICE`, `JMO`, `POST_MORTEM`, `LEGAL_CLEARANCE`, `RECIPIENT_PROOF`, `AUTHORIZATION`, `CERTIFICATE` and `OTHER`. Recipient proof is separately checked for verification. Clearance requires a linked original and the assigned officer's investigation decision. Changing policy requires a new documentation review. Witness references are recorded by the releasing officer. Verification of physical documents, witness identity and authority remains a staff duty.

## Sri Lanka registration and handover checks

Use this section to review the hospital's procedures before configuring a site. A GovCare handover receipt records physical custody. It does not establish civil registration, an inquest decision or permission to bury, cremate or transport the deceased.

| Circumstance | What the reviewer should check |
| --- | --- |
| Death in a government or private hospital | The [Registrar General’s Department](https://www.rgd.gov.lk/web/index.php?Itemid=244&id=46&lang=en&option=com_content&view=article) lists CR02 and a hospital report for registration with the registrar serving the hospital. Verify the medical form in use at that institution separately. A reference to B33 alone does not establish authority to collect the deceased. |
| Death at home or on a registered estate | The [Registrar General’s guidance](https://www.rgd.gov.lk/web/index.php?Itemid=244&id=46&lang=en&option=com_content&view=article) describes notification to the Grama Niladhari within five days for a home death and to the superintendent within 24 hours for a registered estate. These are notification periods. They do not set a mortuary release deadline. Record where death occurred separately from where the body was received. |
| Brought in dead | The [divisional hospital manual, section 20.7](https://www.health.gov.lk/wp-content/uploads/2022/08/DH-Manual-edited-Jan-2025-New-compressed.pdf#page=152) calls for an inquest and particulars of the deceased and the person bringing them. GovCare applies a hold at medical confirmation for DOA and unidentified cases, even when the assessment is natural. Check the applicable inquest record and competent authority's clearance before removing the hold. |
| Sudden, accidental or unexplained death | Follow the approved referral procedure. Record the authority, inquiry reference and directions in Police / JMO. An inquiry and a post-mortem are separate decisions under the [Code of Criminal Procedure, sections 370–373](https://cdiopac.treasury.gov.lk/opac-tmpl/bootstrap/doc/act/ACT1143.PDF#page=149). A decision that a post-mortem is unnecessary does not clear a hold. Verify the original clearance and any examination record required by the decision. |
| Removal for burial or cremation | Check origin, destination, applicable orders and the receiving local authority's requirements before movement. [Births and Deaths Registration Act, sections 39–42](https://www.rgd.gov.lk/web/images/ActsPDF/MBD/MBD--Land---Acts-and-Ordinances-English.pdf#page=14) distinguishes the inquirer's certificate from area-specific rules for disposal and removal. Consult the [Cemeteries and Burial Grounds Ordinance](https://www.srilankalaw.lk/cemeteries-and-burial-grounds-ordinance/) and the receiving council's current instructions, such as [Seethawakapura Urban Council's booking guidance](https://seethawakapura.uc.gov.lk/booking-the-crematorium/). Do not apply a council's fee schedule nationwide. |

**Configuration boundary.** Use `required_documents` only for categories required in every case at the hospital. Record case-specific directions and evidence in the restricted investigation and document workflow. The application checks the presence of the investigation reference and uploaded clearance. It cannot authenticate an external order, determine which local by-law applies, or verify registration with the registrar. The assigned officer must verify the issuing authority, case identity and scope of each direction. If any required permission is unresolved, keep the hold active and refer the case for review.

## Permission matrix

Every operation checks active account, credential state, role, hospital, permission and case scope on the server. The module uses existing staff roles. The table describes operational boundaries, without provisioning accounts or expanding general EHR permissions.

| Staff | Scope and actions |
| --- | --- |
| Super admin | Network monitoring, aggregate and restricted operational records |
| Hospital admin, quality officer | Hospital monitoring and oversight. No clinical confirmation or release |
| Doctor, surgeon, anesthetist | Assigned cases, clinical write permission and professional registration for confirmation. Independent clinical review for corrections |
| Nurse | Department or assigned case reporting, discrepancy and physical dispatch |
| Emergency staff | Report and dispatch assigned cases. Assigned transport custody references |
| Ward manager | Department oversight and bed cleaning confirmation through Bed Board |
| Mortuary officer | Facility receiving, storage, document verification, property, release, handover and closure. Approval requires the hospital allowlist |
| Pathologist or authorised doctor | Named referral plus current policy authorisation for legal review, post-mortem recording and clearance |
| Records officer | Hospital-scoped documents, contact attempts, recipient evidence, review and property |
| Patient, guardian and unrelated roles | No mortuary register access |

The current role catalogue has no separate cleaner, security, transporter or JMO sign-in role. Bed cleaning goes to ward management, storage cleaning to mortuary staff, and transport to named eligible staff. Do not assign broader clinical roles to ancillary workers just to give them a task. Standalone ancillary accounts and external agency integrations are outside this implementation.

## Bed, custody and release controls

1. Clinical confirmation allocates the case number, records the death time and creates the tag. The bed remains occupied. The clinical census excludes confirmed deaths.
2. Compare the opaque Code 128 tag against the physical identity and source documents. Dispatch requires physical removal confirmation. It completes the assignment and admission with the deceased outcome and moves the bed to cleaning. Confirm cleaning through the ward Bed Board before reallocation.
3. Receiving and allocation require separate acknowledgements. A wrong tag or recipient number raises an investigation and suspends release. A hold never times out. Resolve identity, retain the supporting originals, and obtain the designated officer's clearance.
4. A location consists of building, room, chamber, unit, rack and slot. Moving or handing over a stored case puts the previous slot into cleaning. A full facility raises a capacity task. Record the approved alternative arrangement and retain custody until a slot is available.
5. Register contacts, verify the recipient and the authority document, review all applicable records and reconcile property. Approve separately from physical handover. The final transaction saves recipient acknowledgement, authenticated operator, receipt and evidence. Open property items keep closure pending even after collection of the deceased.
6. Request an independent medical correction when a report is wrong. Before dispatch the occupied bed is preserved. After dispatch, reconcile physical custody and any clinical admission changes with authorised staff. The workflow does not automatically reoccupy a potentially reassigned bed or delete the old history.

## API

| Method and route | Purpose |
| --- | --- |
| GET /api/mortuary | Scoped statistics, paginated cases, staff choices and storage. Filters include tab, queue, q, status, facility UUID, hospital, department, ward, location, officer, from, to and zero-based page. Tasks and history use pages of 20 |
| GET /api/mortuary/badge | Scoped count only, without case details |
| GET /api/mortuary/reports | Scoped aggregate export with format pdf, xlsx or csv and optional facility, department, ward, from and to |
| POST /api/mortuary/routing | Versioned task defaults and reminder setting for one facility. Requires requestId, facility, revision, reason and explicit confirmation |
| GET /api/mortuary/{id} | Case, permitted actions, restricted timeline, task evidence, property and document version references |
| POST /api/mortuary | Submit one action with requestId, confirmed, action-specific fields and the current caseId and version for case changes. Reuse the same requestId only for a retry of the same command |
| GET /api/mortuary/{id}/documents/{document} | Uncached authenticated PDF download with byte length and SHA-256 verification |
| PATCH /api/beds/{bedId}/status | Existing Bed Board readiness workflow with explicit cleaning confirmation |

The release authority is evaluated on the server. Never rely on disabled controls as access checks. A conflict requires a refresh and review. Case documents use the existing private document storage service under a case-specific path, with no automatic patient portal release. Original PDFs are limited to 8 MB. The Activity Center receives scoped events and task deadlines. The dedicated register holds restricted details separately.

## Reports and privacy

The reports view requires `REPORT_VIEW` plus an eligible monitoring, ward management, records or mortuary role. Downloads also require `REPORT_DOWNLOAD`. Clinical access alone does not enable these reports. Exports include a reference, generating officer, scope, filters and Colombo timestamp. Report views, generation and download responses are audited. The server cannot confirm whether a recipient saved the file.

Date filters use the date the case was reported. Mortality trends group confirmed cases by the recorded death date in Colombo. Storage capacity is a current facility snapshot independent of ward and date filters. Current storage duration measures time in the present occupied slot. Transfer duration runs from dispatch to mortuary receipt. Release duration runs from receipt to collection. Missing observations appear as a dash. Staff results use the completion event where available.

## Regression testing

[MortuaryWorkflowTest](../spring-api/src/test/java/lk/gov/health/govcare/mortuary/MortuaryWorkflowTest.java) includes an opt-in disposable PostgreSQL test. Use an isolated loopback PostgreSQL instance with an empty database named `mortuary_qa_test`, schema `qa` and a single-row `qa.mortuary_marker` containing `purpose='DISPOSABLE'`. Supply the temporary postgres password through `GOVCARE_QA_PASSWORD`. Run Maven with `-Dgovcare.mortuary.qaPort=<port> -Dtest=MortuaryWorkflowTest test`. The test applies real migrations, uses synthetic accounts and wraps the clinical records in a rollback-only transaction. Never use a patient database.

Before rollout, validate the locally approved forms, language and terminology, real scanner and printer behaviour, signature capture, external intake and legal exceptions with hospital users. English remains the fallback for untranslated operational text.
