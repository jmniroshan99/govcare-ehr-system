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
const u = "/clinics/visits/" + row.id;
const current = await req(u);
const tasks = (await req("/clinics/board?date=" + date)).tasks;
const referral = tasks.find((x) => x.kind === "Referral");
if (referral?.state === "Pending")
  await req("/clinics/tasks/" + referral.id + "/Accepted", {});
if (referral?.state !== "Completed")
  await req("/clinics/tasks/" + referral.id + "/Completed", {});
const tomorrow = new Date(Date.now() + 19800000 + 86400000)
  .toISOString()
  .slice(0, 10);
const body = {
  clinicalNotes: "Synthetic visit complete",
  revision: current.versions[0].revision,
  followUpDate: tomorrow,
  followUpInstructions: "Synthetic follow-up",
};
const completed = await req(u + "/finalize", body);
assert.equal(completed.row.state, "completed");
assert.ok(completed.history.some((x) => x.id === row.consultation_id));
await assert.rejects(req(u + "/draft", body), /409/);
await assert.rejects(
  req("/ai-cdss/ckd/predict?clinicAppointment=" + row.id, {
    requestId: crypto.randomUUID(),
    patientId: row.patient_id,
    features: {},
  }),
  /404/,
);
console.log(
  "Referral, visit completion, history and closed-visit restrictions passed",
);
const desk = await (
  await fetch(base + "/auth/local-login", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({
      email: "receptionist@clinic.test",
      password: process.env.CLINIC_TEST_PASSWORD,
    }),
  })
).json();
session.token = desk.token;
const booking = {
  type: "Follow-up",
  clinic: row.clinic_id,
  doctor: row.doctor_id,
  patient: row.patient_id,
  date: tomorrow,
  time: "09:00",
  reason: "Test only",
};
const next = await req("/clinics/book", booking);
const moved = await req("/clinics/book", {
  ...booking,
  time: "09:20",
  replace: next.id,
});
assert.ok(moved.id);
await assert.rejects(
  req("/clinics/visits/" + moved.id + "/check-in", {}),
  /409/,
);
console.log("Follow-up appointment, reschedule and date guard passed");
