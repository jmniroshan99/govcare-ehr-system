import fs from "node:fs";
import assert from "node:assert/strict";
const base = "http://127.0.0.1:56785/api";
const session = await (
  await fetch(base + "/auth/local-login", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({
      email: "doctor@clinic.test",
      password: process.env.CLINIC_TEST_PASSWORD,
    }),
  })
).json();
const req = async (url, body) => {
  const form = body instanceof FormData;
  const r = await fetch(base + url, {
    method: body ? "POST" : "GET",
    headers: {
      authorization: "Bearer " + session.token,
      ...(form ? {} : { "content-type": "application/json" }),
    },
    body: form ? body : JSON.stringify(body),
  });
  if (!r.ok) throw Error(r.status + " " + (await r.text()).slice(0, 380));
  return r.headers.get("content-type")?.includes("application/pdf")
    ? Buffer.from(await r.arrayBuffer())
    : r.json();
};
const date = new Date(Date.now() + 19800000).toISOString().slice(0, 10);
const row = (await req("/clinics/board?date=" + date)).rows.find(
  (x) => x.patient_no === "SYNTH-ENHANCE-11361115",
);
const pid = row.patient_id;
const url = "/ai-cdss/pdf/patients/" + pid;
const form = new FormData();
form.append(
  "file",
  new Blob([fs.readFileSync("output/pdf/GovCare-CKD-Test-Current.pdf")], {
    type: "application/pdf",
  }),
  "test.pdf",
);
const preview = await req(url + "/upload", form);
console.log("Preview", preview.documentClassification, preview.detectedCount);
assert.equal(preview.detectedCount, 16);
assert.equal(preview.documentClassification, "TEST_DOCUMENT");
const values = Object.values(preview.extractedValues).map((v) => ({
  feature: v.feature,
  value: v.value,
  unit: v.unit,
  observedAt: v.clinicalDate,
  extractedValue: v.value,
  originalText: v.originalText,
}));
const verified = await req(
  url + "/reports/" + preview.clinicalReportId + "/verify",
  {
    requestId: crypto.randomUUID(),
    confirmed: true,
    associationConfirmed: true,
    note: "Synthetic QA review",
    values,
  },
);
console.log(verified.workflowStatus, verified.observations.length);
const features = {
  Age: 46,
  Edema: 1,
  FamilyHistoryKidneyDisease: 0,
  PreviousAcuteKidneyInjury: 0,
  NSAIDsUse: 0,
};
const sources = {};
for (const x of verified.observations)
  if (
    !["PCV", "SerumCalcium", "SerumSodium", "SerumAlbumin"].includes(x.feature)
  ) {
    features[x.feature] = x.value;
    sources[x.feature] = {
      source: "PDF",
      reportId: preview.clinicalReportId,
      observationId: x.observationId,
      clinicalDate: x.clinicalDate,
      unit: x.unit,
      importReviewed: true,
      sourceVerified: true,
    };
  }
const assessment = {
  patientId: pid,
  features,
  sources,
  requestId: crypto.randomUUID(),
};
await assert.rejects(
  req(
    "/ai-cdss/ckd/predict?clinicAppointment=" + crypto.randomUUID(),
    assessment,
  ),
  /404/,
);
const gaps = await req("/ai-cdss/ckd/validate", {
  patientId: pid,
  features: {},
  sources: {},
});
assert.equal(gaps.ready, false);
await assert.rejects(
  req("/ai-cdss/ckd/assessments/reports/" + crypto.randomUUID() + "/download"),
  /404/,
);
const result = await req(
  "/ai-cdss/ckd/predict?clinicAppointment=" + row.id,
  assessment,
);
assert.equal(result.patientId, pid);
const review = "/ai-cdss/ckd/assessments/" + result.predictionId;
const detail = await req("/clinics/visits/" + row.id);
assert.equal(detail.row.assessment_id, result.predictionId);
console.log("Prediction linked to active visit", result.ckdStage);
const reviewed = await req(review + "/doctor-review", {
  patientId: pid,
  acknowledged: true,
});
console.log("Doctor review", reviewed.status);
await req("/clinics/visits/" + row.id + "/interpret", {
  assessment: result.predictionId,
  decision: "Request tests",
  comments: "Synthetic QA interpretation",
  next: date,
});
const pdf = await req(review + "/report", { requestId: crypto.randomUUID() });
const bytes = await req(
  "/ai-cdss/ckd/assessments/reports/" + pdf.id + "/download",
);
fs.writeFileSync(process.env.CLINIC_TEST_OUTPUT + "/clinic.pdf", bytes);
console.log("Saved PDF", bytes.length);

const annex = await req(
  "/ai-cdss/ckd/assessments/reports/" + pdf.id + "/appendix",
);
fs.writeFileSync(process.env.CLINIC_TEST_OUTPUT + "/appendix.pdf", annex);
console.log("Evidence PDF", annex.length);
if (
  !(await req("/clinics/board?date=" + date)).tasks.some(
    (x) => x.kind === "Referral",
  )
)
  await req("/clinics/visits/" + row.id + "/task", {
    kind: "Referral",
    target: row.clinic_id,
    due: date,
    note: "Synthetic review referral",
  });
const bundle = await req("/clinics/visits/" + row.id + "/fhir");
const types = [...new Set(bundle.entry.map((x) => x.resource.resourceType))];
console.log("R4 collection", types);
for (const t of [
  "HealthcareService",
  "Schedule",
  "Slot",
  "Appointment",
  "Encounter",
  "RiskAssessment",
  "Task",
  "DocumentReference",
  "ServiceRequest",
  "Observation",
])
  assert.ok(types.includes(t), t);
