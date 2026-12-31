// Run only against a fresh, isolated QA cluster with the matching API on loopback.
import { execFileSync } from "node:child_process";
import { randomUUID } from "node:crypto";
import assert from "node:assert/strict";
const env = process.env;
assert.equal(env.PGHOST, "127.0.0.1");
assert.equal(env.PGPORT, "61483");
assert.equal(env.AUDIT_TEST_DATABASE, "isolated");
const database = env.PGDATABASE || "govcare_monitor_test";
assert.equal(database, "govcare_monitor_test");
const sql = (statement) =>
  execFileSync("psql", ["-XAtq", "-v", "ON_ERROR_STOP=1", "-d", database], {
    input: statement,
    encoding: "utf8",
  }).trim();
const password = randomUUID(),
  tag = randomUUID().slice(0, 8);
const first = randomUUID(),
  second = randomUUID(),
  lab = randomUUID(),
  patient = randomUUID();
const roles = sql("select unnest(enum_range(null::user_role))").split(/\r?\n/);
assert.equal(roles.length, 24);
sql(`
insert into hospitals(id,code,name) values ('${first}','A${tag}','First ${tag}'), ('${second}','B${tag}','Second ${tag}');
insert into app_users(hospital_id,employee_no,email,role,full_name,password_hash,must_change_password)
select '${first}','${tag}'||r::text,r::text||'${tag}@example.invalid',r,'Synthetic '||r::text,crypt('${password}',gen_salt('bf',5)),false
from unnest(enum_range(null::user_role)) r;
insert into patients(id,hospital_id,patient_no,full_name,date_of_birth) values ('${patient}','${first}','${tag}','Synthetic patient','1990-06-01');
insert into lab_requests(id,hospital_id,patient_id,requested_by,test_type)
select '${lab}','${first}','${patient}',id,'QA' from app_users where email='doctor${tag}@example.invalid';
insert into audit_logs(hospital_id,module,action,after_state) values ('${second}','private${tag}','test','{"password":"discard"}');
`);
const url = "http://127.0.0.1:61484/api";
const accounts = {};
async function call(role, path, expected = 200, body, method = body ? "POST" : "GET") {
  const response = await fetch(url + path, {
    method,
    headers: {
      "Content-Type": "application/json",
      ...(role ? { Authorization: "Bearer " + accounts[role].token } : {}),
    },
    body: body ? JSON.stringify(body) : undefined,
  });
  assert.equal(response.status, expected, role + " " + path + " returned " + response.status);
  if (expected >= 400) return;
  if (path.includes("/export?")) return Buffer.from(await response.arrayBuffer());
  return response.json();
}
const admin = "hospital_admin",
  base = "/audit-logs";
const uid = (role) => sql("select id from app_users where email='" + role + tag + "@example.invalid'");
for (const role of roles) {
  accounts[role] = await call(null, "/auth/local-login", 200, { email: role + tag + "@example.invalid", password });
  const audit = ["super_admin", admin, "quality_officer", "ict_admin"].includes(role);
  const staff = !["patient", "guardian"].includes(role);
  const resp = await call(role, base, audit ? 200 : 403);
  if (audit) {
    assert.ok(resp.items.length);
    if (role !== "super_admin") assert.ok(resp.items.every((x) => x.hospital === "First " + tag));
    if (role === "quality_officer")
      assert.ok(resp.items.every((x) => !x.staff_id && !x.ip && !x.record && !x.staff));
    if (role === "ict_admin") assert.ok(resp.items.every((x) => !x.patient && !x.record && !x.previous));
    await call(role, base + "/overview");
  }
  const tasks = await call(role, base + "/mine?view=tasks", staff ? 200 : 403);
  if (staff) {
    const mine = await call(role, base + "/mine");
    assert.ok(mine.items.every((x) => x.mine && !x.patient && !x.ip));
    assert.equal(
      tasks.items.some((x) => x.id === lab),
      ["super_admin", admin, "doctor", "quality_officer", "lab_technician", "lab_manager", "pathologist"].includes(
        role,
      ),
      role,
    );
  }
}
console.log("24 role checks passed");
for (let i = 0; i < 5; i++)
  await call(null, "/auth/local-login", 401, { email: "doctor" + tag + "@example.invalid", password: "invalid" });
const critical = (await call(admin, base + "?view=alerts&risk=4&action=login_failed")).items[0];
assert.ok(critical?.reason);
assert.ok((await call(admin, base + "/alerts/" + critical.id)).evidence.length >= 5);
for (const state of ["acknowledged", "assigned", "investigating", "escalated", "resolved"])
  await call(admin, base + "/alerts/" + critical.id, 200, { state, assignee: uid(admin) });
assert.equal((await call(admin, base + "/alerts/" + critical.id)).history.length, 5);
await call("quality_officer", base + "/alerts/" + critical.id, 403);
await call("ict_admin", base + "/export?format=csv", 403);
await call("quality_officer", base + "?view=sessions", 403);
assert.equal((await call(admin, base + "?module=private" + tag)).items.length, 0);
assert.equal((await call("super_admin", base + "?module=private" + tag)).items.length, 1);
assert.ok((await call(admin, base + "/assignees?q=Synthetic")).items.length);
assert.ok((await call(admin, base + "?after=00:00&before=23:59:59&view=events")).items.length);
assert.ok((await call(admin, base + "/export?view=events&format=csv&summary=daily")).includes("activity_date"));
const task = await call(admin, base + "/tasks", 200, {
  assignee: uid("nurse"),
  priority: "urgent",
  workflow: "nursing care",
  due: "2025-01-01T10:00:00Z",
});
assert.ok((await call("nurse", base + "/mine?view=tasks&bucket=overdue")).items.some((x) => x.id === task.id));
await call("doctor", base + "/tasks/" + task.id, 409, { state: "completed" }, "PATCH");
await call("nurse", base + "/tasks/" + task.id, 200, { state: "completed" }, "PATCH");
assert.equal((await call("nurse", base + "/mine?view=tasks&bucket=open")).items.length, 0);
sql("update lab_requests set reviewed_at=now(),workflow_status='reviewed' where id='" + lab + "'");
assert.ok((await call("doctor", base + "/mine?view=tasks&status=completed")).items.some((x) => x.id === lab));
const visit = randomUUID(),
  consultation = randomUUID(),
  dept = randomUUID(),
  doc = randomUUID(),
  grant = randomUUID();
sql(`
insert into visits(id,hospital_id,patient_id,doctor_id,visit_no,visit_type) values
 ('${visit}','${first}','${patient}','${uid("doctor")}','${tag}','OPD');
insert into consultations(id,hospital_id,patient_id,visit_id,doctor_id,workflow_status,completed_at,follow_up_date)
 values ('${consultation}','${first}','${patient}','${visit}','${uid("doctor")}','completed',now(),current_date+2);
insert into departments(id,hospital_id,code,name) values ('${dept}','${first}','QA','QA');
update app_users set department_id='${dept}' where id='${uid("nurse")}';
insert into patient_documents(id,hospital_id,patient_id,document_type,title,file_name,mime_type,storage_key,created_by,document_status)
 values ('${doc}','${first}','${patient}','NURSING_REPORT','Synthetic','qa.pdf','application/pdf','${doc}','${uid("doctor")}','VERIFIED');
insert into document_department_access(id,document_id,department_id,granted_by,access_type)
 values ('${grant}','${doc}','${dept}','${uid("doctor")}','VIEW');
`);
for (const [role, other, kind, id] of [
  ["nurse", "doctor", "ack", grant],
  ["doctor", "nurse", "followup", consultation],
]) {
  const list = base + "/mine?view=tasks&kind=" + kind + "&bucket=open";
  assert.ok((await call(role, list)).items.some((x) => x.id === id));
  assert.equal((await call(other, list)).items.length, 0);
  await call(role, base + "/tasks/" + id, 200, { kind, state: "completed" }, "PATCH");
  assert.equal((await call(role, list)).items.length, 0);
}
await call(admin, base, 201, { action: "STAFF_ROLE_CHANGED", module: "staff", actor_id: uid("doctor") });
assert.equal((await call(admin, base + "?module=client_telemetry")).items[0].action, "CLIENT_EVENT");
assert.equal(
  sql(`select count(*) from audit_logs where actor_id='${uid("doctor")}' and action='login_failed'`),
  "5",
);
const page = await call(admin, base + "?size=2&sort=created_at&dir=asc");
assert.equal(page.items.length, 2);
assert.ok(page.more);
const latest = await call(admin,base+"?size=3");
assert.ok(latest.asOf);
const next = await call(admin,base+"?page=1&size=3&asOf="+encodeURIComponent(latest.asOf));
assert.ok(next.items.every(x=>!latest.items.some(y=>y.id===x.id)));
assert.ok(
  (await call(admin, base + "?size=2&page=1&dir=asc")).items.every((x) => !page.items.some((y) => y.id === x.id)),
);
for (const [format, signature] of [
  ["xlsx", "PK"],
  ["csv", "\uFEFF"],
  ["pdf", "%PDF"],
]) {
  const b = await call(admin, base + "/export?view=events&format=" + format);
  assert.ok(b.toString("utf8").startsWith(signature));
  assert.ok(!b.includes("private" + tag));
}
assert.ok((await call(admin, base + "?category=exports")).items.length >= 3);
assert.ok((await call(admin, base + "?status=failed")).items.some((x) => x.failure?.includes("409")));
assert.equal(sql("select after_state from audit_logs where module='private" + tag + "'"), "{}");
await call("doctor", "/login-activities/session/close", 200, { sessionId: accounts.doctor.sessionId });
assert.equal(
  (await call(admin, base + "?view=sessions&session=" + accounts.doctor.sessionId)).items[0].status,
  "logged_out",
);
console.log("Isolation, review, task, pagination, rollback, masking, session and export checks passed");
if (env.AUDIT_UI) await (await import("./test-activity-monitor-browser.mjs")).browserCheck(accounts);
