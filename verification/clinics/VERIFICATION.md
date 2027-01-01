# Clinic Management and CKD integration

Verified on 31 December 2026 and 1 January 2027 in a separate local PostgreSQL 18 cluster, Spring Boot process and production Vite preview. All patient data used in these checks was synthetic. The user's existing database and server were not migrated or restarted.

## First use

Deploy the frontend and Spring API together using the site's normal release process. Review the migration history before starting Flyway. V53 creates 31 category definitions. It creates no active clinics, bookings or patient records. An authorized administrator opens **Patient Management → Clinics → Settings → Create clinic**, selects the hospital department, assigns a consultant, staff, operating sessions and capacity, and enables CKD assessment where appropriate. Use the hospital category controls in the setup dialog to add or disable local categories.

The receptionist selects an existing EHR identity and books an appointment. Check-in creates the standard visit and OPD queue entry. Nurses record measurements. Only the assigned doctor starts a clinic consultation, launches a linked CKD assessment and finalizes the visit. Use the CKD workspace to review imported measurements and run the existing model. Return to the clinic through **Return to clinic consultation**. The patient and active consultation are checked by the server. Changing the patient in the CKD picker removes the clinic association.

### From call to orders

**Call** and **Call next** move the called appointment into **Consultations**. The queue operator sees the assigned doctor and the waiting status. An assigned doctor can open the called patient and choose **Start consultation**. An already open doctor session may need **Refresh** to see changes made by another user.

The called patient's profile opens above the consultation list. Select a patient name or use **More** to reopen it. **Full patient profile** opens the matching chart when permitted. Under the profile, the [Super Admin view](super_admin-profile.png) shows the saved consultation, available observations, previous history, verified laboratory results, dispensing history, CKD review and department requests. Use **Refresh** in the profile to reload the consultation. The [assigned doctor view](doctor-profile.png) adds prompts based on the visit record, the treatment plan and any follow-up instructions. These screenshots use synthetic data. Browser checks covered switching patients, opening the matching chart, a 390 px viewport and keeping profile details off the appointment slip.

The visit shows the existing patient, clinic, token, appointment, reason, history, allergies and recorded observations. The doctor chooses **Laboratory**, **Radiology** or **Pharmacy**. Each action saves pending consultation edits and opens the corresponding standard order form. The order screen loads the linked visit and checks it again before submission. Only the doctor submits orders. The prescription indication is stored on that prescription and the clinic note stays independently versioned. Use **Return to clinic consultation** to view the linked orders and their status. The clinic API reads requests from departmental records filtered by hospital, patient, visit and consultation. Select **View** for the order details. Use its **Refresh** action to check for status changes.

A new PDF version captures the review and current clinic context. Older exports remain unchanged. The doctor acknowledgement, interpretation and finalized clinical ICD code are independent. An AI suggestion is never copied into the final diagnosis. Assigning a follow-up task does not reserve a slot. A user with booking permission schedules that appointment separately.

## Test results

| Check | Observed result |
|---|---|
| React and backend | TypeScript and Vite production build passed. Spring Boot Maven package passed. |
| Database | On 1 January Spring Boot started against an empty test database. Flyway applied 57 migrations through V54, including the repeatable scripts. The clinic directory returned 31 categories. |
| Scope and booking | The pharmacy account could not open Clinics. A receptionist could not read consultation details or change hospital. A nurse could not configure clinics. An admin could not start a consultation. Overlapping doctor schedules were rejected. Two simultaneous requests for one appointment produced one booking. Enrolment returned the same clinic number on retry. |
| Queue and notes | Check-in, priority, hold, resume, call next, vitals, start, save and stale revision rejection passed. The browser restored the edited draft after a CKD round trip. |
| Error handling | Playwright simulated HTTP 503 responses for reading a saved CKD assessment and generating another PDF version. Each action displayed an alert. The consultation retained the saved draft and the original report remained listed. These checks simulated API responses in the browser, without interrupting the model or storage service. |
| Clinic orders | The synthetic admin called a checked-in patient and saw the Consultations tab without the clinical start action. The assigned doctor started the visit, reviewed recorded vitals, saved a note and sent a lab test, imaging study and prescription. The API created all three with the same patient, visit and consultation IDs. The returned consultation showed all three orders and preserved the note. A mismatched patient link did not open the order form. The synthetic lab technician entered a result and the pathologist verified and released it. The pharmacist verified and dispensed against test stock. Both doctor and Super Admin saw the resulting status updates. The API denied Super Admin clinical submissions and blocked new orders after completion. |
| Clinical evidence | Uploaded the synthetic current report. All 16 extracted observations reached the verification step. Twelve verified numeric inputs and five synthetic demographic or history values populated the 17-feature assessment. Missing inputs failed readiness. An unrelated booking ID failed before prediction. |
| CKD | The assessment was linked to the encounter. Doctor acknowledgement and a separate request for tests were recorded. The synthetic assessment returned Stage 3a and a suggested ICD-10-CM N18.31. These are software test outputs only. |
| Documents | Downloaded a two-page clinical PDF and a separate evidence PDF. Extracted text contained the clinic name, suggested code, doctor interpretation and ten existing monitoring rows. A missing report ID returned 404. |
| Interoperability | HAPI FHIR R4 parsed and serialized a local collection containing HealthcareService, Schedule, Slot, Appointment, Encounter, Observation, RiskAssessment, Task, ServiceRequest and DocumentReference. No network exchange or conformance certification was attempted. |
| Completion | Accepted and completed a referral, finalized the consultation, verified patient history, booked and rescheduled a follow-up, and rejected early check-in. PostgreSQL showed completed status on all four records, four note revisions and a clinic finalization audit event. Post-finalization drafts and clinic prediction requests were rejected. |
| UI | Tested desktop and mobile widths with Chrome. The 390 px viewport had a 390 px document width. The administrator searched the test patient and saved the weekly schedule. |
| Regression | 57 tests passed with zero skipped in CkdAssessmentReportTest, CkdGeneratedReportsTest, CkdReportDownloadTest, CkdTwoPageSampleTest, CkdWizardReadinessTest, ClinicalPdfPipelineTest, ClinicalPdfReuseTest, ClinicalPdfSavedSourcesTest and ClinicalPdfTestingWorkflowTest. |

The January browser run covered English, Sinhala and Tamil. In both translated interfaces the doctor opened the consultation and selected a referral. The administrator selected a follow-up appointment, checked the renal category and opened Reports. The underlying choices retained the API values `Referral` and `Follow-up`. No horizontal page overflow occurred at 390 px.

[Overview](overview.png) · [Sinhala](si.png) · [Tamil](ta.png) · [Booking dialog](booking.png) · [Doctor consultation](visit.png) · [Mobile queue](mobile.png)

## Access matrix

Existing permissions are evaluated alongside role, hospital, assigned staff and patient scope.

| Role | Clinic access |
|---|---|
| Super admin | Hospital selection requires network access and hospital management permission. Read-only monitoring requires clinical patient and consultation view permissions. Orders also require departmental view permissions. Configuration requires appointment update permission. No clinical approval. |
| Hospital admin | Own hospital setup and operational functions with appointment permissions. No clinical approval. |
| Receptionist and OPD officer | Enrolment, booking, reminders, queue and check-in based on appointment and queue permissions. No doctor notes. |
| Assigned nurse | Assigned clinic queue, check-in, nursing measurements and priority adjustment with clinical access. No prescribing or finalization. |
| Assigned doctor | Own appointments, consultation, CKD, review, tasks, export and completion with clinical and consultation permissions. External referrals also require INTER_HOSPITAL_TRANSFER_CREATE. |
| Lab, pharmacy and patients | Existing departmental and patient portal workflows remain separate. No general clinic dashboard access. |

## API and migrations

Routes below use /api/clinics. Server access checks also apply to direct requests.

| Method and path | Operation |
|---|---|
| GET /, /pending, /board | Directory, personal task count, scoped daily board and register pages |
| POST /setup, /settings/{action} | Session and staff configuration, category controls, closures and reopening |
| POST /search, /enrol, /book, /next | Patient selection, permanent enrolment, booking or rescheduling and call next |
| GET /visits/{id} | Clinical visit detail and revision history by appointment ID |
| POST /visits/{id}/{action} | Check-in, queue controls, transfer, reminder, vitals, start, draft, interpretation, tasks and finalization |
| POST /tasks/{id}/{state} | Accept, complete or cancel assigned work |
| GET /visits/{id}/fhir | Scoped R4 collection download |
| POST /output/{purpose} | Record a print or aggregate export request |

The existing POST /api/ai-cdss/ckd/predict accepts an optional clinicAppointment query parameter. The existing document archive supplies authorization for GET /api/ai-cdss/ckd/assessments/reports/{id}/appendix.

- V53__clinic_management.sql adds categories and hospital settings, clinics, recurring sessions, closures, enrolment, appointment references, task and revision tables, indexes and booking guards.
- V54__clinic_review_decisions.sql adds version-linked interpretations and task reminder tracking.
- Spring workflow files include ClinicController, ClinicService, ClinicExchange, AppointmentService and QueueService.
- Spring AI files include CkdPredictionController, CkdPredictionService, CkdAssessmentReportService, CkdConcisePdfReport and CkdEvidenceAppendix.
- React changes cover AppRouter, AppShell, navItems, roleAccess, clinicText, clinics.si.json, clinics.ta.json, the en/si/ta locale dictionaries, ClinicManagement, clinics.css, ClinicForms, ClinicVisit, ClinicOrderEntry, ClinicVisitOrders, DoctorWorkspace, ClinicReports, clinicService, CKDAICDSS, CkdClinicalWorkspace, CkdGeneratedReports and aiCdssService.

## Department workflow verification

On a separate fresh test database, run step 1 below with `--with-orders`, then run `node verification/clinics/clinic-departments.cjs`. This verifies both the Super Admin and assigned doctor views, releases the synthetic result, dispenses test stock and completes the visit. The CKD tests below require an open visit, so use a separate run for them.

## Reproduction

Use a disposable local PostgreSQL database owned by clinicqa on port 56784 with the above migrations and minimum reference seed. Run seed-qa.sql using psql with CLINIC_TEST_PASSWORD set to a fresh test-only password. Point a separate API instance on loopback port 56785 at this database and use a separate storage root. Set CORS_ORIGIN and the frontend preview to http://127.0.0.1:56786 and build with VITE_API_BASE_URL set to http://127.0.0.1:56785. Set CLINIC_TEST_OUTPUT to a temporary output directory. The tests use the existing synthetic PDF in output/pdf. Run from the repository root, in order.

1. node verification/clinics/clinic-api.mjs --with-orders (requires Playwright and Chrome, exercises clinic-orders.cjs). Omit the flag for an API-only start.
2. node verification/clinics/clinic-ckd.mjs
3. node verification/clinics/clinic-browser.cjs with Playwright available and Chrome installed on Windows
4. node verification/clinics/clinic-languages.cjs
5. node verification/clinics/clinic-complete.mjs

After step 2, run `java -cp "$cp" verification/clinics/CheckClinicSummary.java` with PDFBox, pdfbox-io and fontbox 3.0.3 plus commons-logging on the classpath. This checks the downloaded summary for two pages, the clinic, N18.31, the synthetic doctor's interpretation and two monitoring labels.

## Remaining limits

- Clinic navigation, booking, setup, queue, visit forms, referral controls, print labels, report exports and common validation messages have English, Sinhala and Tamil labels. Local clinical staff should review both translations before release. Unmapped server text and parts of the shared CKD workspace and generated PDFs remain in English. Entered names and clinical notes retain their original text.
- The clinic CKD panel uses existing assessments, evidence and risk dashboards. No additional risk model was trained. Missing predictions stay unavailable. The ten existing summary rows do not add standalone predicted endpoints for every complication. Urine ACR and HbA1c remain evidence. Dialysis forecasts require eligible verified evidence.
- Appointment reminders and due tasks use the in-app notification store. External delivery, real cross-hospital referral acceptance and the hourly reminder schedule were not independently verified. External referrals do not grant access to the originating patient's chart.
- Cards, slips, consultation and referral printouts and attendance use browser print or Save as PDF. Only the CKD summary follows the existing versioned clinical PDF archive. Its evidence appendix is generated on request from the stored snapshot. Prescriptions, laboratory and imaging orders use the existing doctor workspace.
- The R4 export is an on-demand collection, with local identifiers and references. The schedule is scoped to the booked interval. External profile validation and hospital-specific interoperability testing remain outstanding.
- Tests covered the targeted flow and regression suites, not the entire application, existing-site Flyway upgrades or injected outages of every downstream prediction and PDF storage dependency.

