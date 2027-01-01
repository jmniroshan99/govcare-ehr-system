// Only run against a fresh, disposable local database seeded with the synthetic clinic accounts.
import assert from "node:assert/strict";

const base = "http://127.0.0.1:56785/api";
const password = process.env.CLINIC_TEST_PASSWORD;
assert.ok(password);
export async function login(role) {
  const r = await fetch(base + "/auth/local-login", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ email: role + "@clinic.test", password }),
  });
  assert.ok(r.ok, role + " login " + r.status);
  const session = await r.json();
  const call = async (path, body, status = 200) => {
    const r = await fetch(base + path, {
      headers: {
        "Content-Type": "application/json",
        Authorization: "Bearer " + session.token,
      },
      method: body ? "POST" : "GET",
      body: body ? JSON.stringify(body) : undefined,
    });
    const data = await r.json();
    assert.equal(
      r.status,
      status,
      path + " " + JSON.stringify(data).slice(0, 160),
    );
    return data;
  };
  call.user = session.user;
  return call;
}
const admin = await login("super_admin"),
  dr = await login("doctor"),
  nurse = await login("nurse"),
  desk = await login("receptionist"),
  other = await login("pharmacist");
const root = "/clinics";
await other(root, null, 403);
const dir = await admin(root),
  doctor = dir.staff.find((s) => s.name === "Test doctor").id,
  nursing = dir.staff.find((s) => s.name === "Test nurse").id;
const date = new Date(Date.now() + 19800000).toISOString().slice(0, 10);
const board = () => dr(root + "/board?date=" + date);
const cfg = {
  name: "Renal Follow-up Clinic",
  code: "RENQA",
  location: "Main building, level 1, room 12",
  prefix: "RN",
  consultant: doctor,
  category: dir.categories.find((k) => k.name.includes("(CKD)")).id,
  department:
    dir.departments.find((k) => k.name.toLowerCase().includes("out"))?.id ||
    dir.departments[0].id,
  staff: [doctor, nursing],
  ckd: true,
  active: true,
  walkIn: true,
  sessions: [1, 2, 3, 4, 5, 6, 7].map((weekday) => ({
    weekday,
    starts: "08:00",
    ends: "17:00",
    capacity: 12,
    minutes: 20,
  })),
};
await nurse(root + "/setup", cfg, 403);
const cid =
  dir.clinics.find((c) => c.code === cfg.code)?.id ||
  (await admin(root + "/setup", cfg)).id;
await admin(root + "/setup", { ...cfg, code: "OVERLAP" }, 409);
console.log("Access checks and session overlap passed");
const patient = (
  await desk(root + "/search", { search: "SYNTH-ENHANCE-11361115" })
)[0].id;
const enrol = await desk(root + "/enrol", { clinic: cid, patient });
assert.equal(
  enrol.number,
  (await desk(root + "/enrol", { clinic: cid, patient })).number,
);
const booking = {
  doctor,
  patient,
  clinic: cid,
  date,
  time: "09:00",
  type: "New",
  reason: "Synthetic review",
};
let row = (await board()).rows.find((x) => x.patient_id === patient);
if (!row) {
  const race = await Promise.allSettled([
    desk(root + "/book", booking),
    desk(root + "/book", booking),
  ]);
  assert.equal(
    race.filter((x) => x.status === "fulfilled").length,
    1,
    String(race[0].reason),
  );
  assert.match(
    String(race.find((x) => x.status === "rejected").reason),
    /already|overlap/i,
  );
  row = (await board()).rows.find((x) => x.patient_id === patient);
}
await desk(root + "/book", booking, 409);
await desk(
  root +
    "/board?date=" +
    date +
    "&hospital=00000000-0000-0000-0000-000000000000",
  null,
  403,
);
console.log(
  "Enrolment, booking, concurrent duplicate and hospital scope checks passed",
);
const url = root + "/visits/" + row.id;
await desk(url, null, 403);
await admin(url + "/start", {}, 403);
if (row.state === "scheduled") await desk(url + "/check-in", {});
row = (await board()).rows.find((x) => x.id === row.id);
if (!row.clinic_vitals_at)
  await nurse(url + "/vitals", {
    systolic: "146",
    diastolic: "92",
    pulse: "78",
  });
if (row.state === "waiting") {
  await nurse(url + "/priority", { priority: "urgent" });
  await nurse(url + "/hold", {});
  await nurse(url + "/resume", {});
  if (process.argv.includes("--with-orders")) {
    const { default: verifyOrders } = await import("./clinic-orders.cjs");
    await verifyOrders();
    row = (await board()).rows.find(x => x.id === row.id);
    assert.equal(row.state, "in-consultation");
  } else {
    await nurse(root + "/next?clinic=" + cid, {});
  }
}
if (["called", "waiting"].includes(row.state)) await dr(url + "/start", {});
let detail = await dr(url);
assert.equal(detail.clinic_vitals.systolic, "146");
const note = {
  clinicalNotes: "Synthetic consultation. Review pending.",
  chiefComplaint: "Scheduled review",
  revision: detail.versions[0]?.revision ?? 0,
};
const saved = await dr(url + "/draft", note);
await dr(url + "/draft", note, 409);
assert.equal(saved.note.clinical_notes, note.clinicalNotes);
console.log(
  "Queue, check-in, vitals, consultation and stale draft checks passed",
);
if (!(await board()).tasks.length)
  await dr(url + "/task", {
    kind: "Follow-up",
    note: "Synthetic clinic review",
    target: cid,
    due: date,
  });
assert.ok((await dr(root + "/pending")).count > 0);
console.log("Follow-up and scoped task checks passed");
