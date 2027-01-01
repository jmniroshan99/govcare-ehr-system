// Run after clinic-api.mjs --with-orders on the isolated clinic QA database only.
const assert = require("node:assert/strict");
const make = async (role) => {
  const base = "http://127.0.0.1:56785/api";
  const r = await fetch(base + "/auth/local-login", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({
      email: role + "@clinic.test",
      password: process.env.CLINIC_TEST_PASSWORD,
    }),
  });
  assert.ok(r.ok, role);
  const { token } = await r.json();
  return async (url, body, method = body ? "PATCH" : "GET", expected) => {
    const response = await fetch(base + url, {
      method,
      headers: {
        authorization: "Bearer " + token,
        "content-type": "application/json",
      },
      body: JSON.stringify(body),
    });
    if (expected) {
      assert.equal(response.status, expected);
      return;
    }
    if (!response.ok)
      throw Error(
        role +
          " " +
          url +
          " " +
          response.status +
          " " +
          (await response.text()).slice(0, 210),
      );
    return response.json();
  };
};
(async () => {
  const admin = await make("super_admin"),
    dr = await make("doctor"),
    tech = await make("lab_technician"),
    ph = await make("pharmacist");
  const date = new Date(Date.now() + 19800000).toISOString().slice(0, 10);
  const row = (await admin("/clinics/board?date=" + date)).rows.find(
    (x) => x.patient_no === "SYNTH-ENHANCE-11361115",
  );
  const path = "/clinics/visits/" + row.id;
  let info = await admin(path);
  assert.ok(info.readOnly);
  assert.equal(info.orders.length, 3);
  assert.ok(info.note.clinical_notes);
  for (const action of ["draft", "finalize", "start", "vitals"])
    await admin(path + "/" + action, {}, "POST", 403);
  const payload = {
    patientUuid: row.patient_id,
    visitUuid: row.visit_id,
    consultationUuid: row.consultation_id,
    clinicalIndication: "Synthetic tests",
    diagnosis: "Synthetic tests",
  };
  for (const route of [
    "/laboratory/orders",
    "/radiology/orders",
    "/prescriptions",
  ])
    await admin(route, payload, "POST", 403);
  console.log("Super Admin can read and cannot submit clinic orders");
  const lab = info.orders.find((x) => x.department === "Laboratory"),
    rx = info.orders.find((x) => x.department === "Pharmacy");
  const labPath = "/laboratory/orders/" + lab.id;
  assert.ok(
    (await tech("/laboratory/orders")).items.some((x) => x.id === lab.id),
  );
  const stages = ["ordered", "received", "sample_collected", "in_progress"];
  for (let i = stages.indexOf(lab.status); i >= 0 && i < stages.length - 1; i++)
    await tech(labPath + "/status", { status: stages[i + 1] });
  if (stages.includes(lab.status))
    await tech(
      labPath + "/results",
      { textResult: "Synthetic verified result", classification: "normal" },
      "POST",
    );
  const record = (await tech("/laboratory/orders")).items.find(
    (x) => x.id === lab.id,
  );
  if (record.workflow_status === "result_entered") {
    assert.equal((await admin(path)).results.length, 0);
    const reviewer = await make("pathologist");
    await reviewer("/laboratory/results/" + record.result_id + "/verify", {
      release: true,
    });
  }
  const results = (await admin(path)).results;
  assert.equal(results[0].text_result, "Synthetic verified result");
  console.log("Verified lab result visible to Super Admin");
  const rxPath = "/pharmacy/prescriptions/" + rx.id;
  let order = await ph(rxPath);
  if (order.pharmacy_status === "pending") {
    await ph(rxPath + "/verify", {
      status: "verified",
      revision: order.revision,
    });
    order = await ph(rxPath);
  }
  if (order.pharmacy_status === "verified") {
    assert.equal(
      (await admin(path)).orders.find((x) => x.department === "Pharmacy")
        .status,
      "verified",
    );
    await ph(rxPath + "/dispense", {
      revision: order.revision,
      items: order.lines.map((x) => ({
        prescriptionItemUuid: x.id,
        quantity: Number(x.quantity),
      })),
    });
  }
  for (const get of [dr, admin]) {
    const fresh = await get(path);
    assert.equal(
      fresh.orders.find((x) => x.department === "Pharmacy").status,
      "dispensed",
    );
    assert.ok(fresh.medications.length);
    assert.equal(
      fresh.orders.find((x) => x.department === "Laboratory").text_result,
      "Synthetic verified result",
    );
  }
  console.log(
    "Pharmacy verified and dispensed. Both views show results and medication history.",
  );
  const view = await dr(path);
  if (view.row.state === "in-consultation") {
    const completed = await dr(
      path + "/finalize",
      {
        revision: view.versions[0].revision,
        clinicalNotes: "Synthetic visit complete",
        currentMedications: "Synthetic medication review",
        icd10Code: "N18.9",
        followUpInstructions: "Synthetic review requested",
      },
      "POST",
    );
    assert.equal(completed.row.state, "completed");
  }
  const end = await admin(path);
  assert.equal(end.row.state, "completed");
  assert.ok(end.history.some((x) => x.id === row.consultation_id));
  assert.equal(end.note.current_medications, "Synthetic medication review");
  assert.equal(end.note.icd10_code, "N18.9");
  assert.equal(end.orders.length, 3);
  await dr("/laboratory/orders", payload, "POST", 403);
  console.log("Completed visit, history and closed order guard passed");
})().catch((e) => {
  console.log(e.stack.slice(0, 410));
  process.exitCode = 1;
});
