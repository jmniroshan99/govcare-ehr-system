import { useRef, useEffect, useState } from "react";
import { ArrowLeft, BrainCircuit, FileText, Save } from "lucide-react";
import { useNavigate } from "react-router-dom";
import {
  clinicApi,
  message,
  stamp,
  today,
  type Detail,
  type Directory,
  type Fields,
  type Run,
  type Visit,
} from "../../services/clinicService";
import { CkdDoctorReview } from "../ai/CkdDoctorReview";
import { CkdGeneratedReports } from "../ai/CkdGeneratedReports";

const labels = {
  chiefComplaint: "Presenting complaint",
  history: "Medical history",
  allergyReview: "Allergy review",
  examination: "Examination",
  diagnosis: "Clinical diagnosis",
  icd10Code: "Clinician-entered ICD-10",
  clinicalNotes: "Clinical notes",
  treatmentPlan: "Treatment plan",
  followUpInstructions: "Follow-up instructions",
  followUpDate: "Follow-up date",
};
const units = {
  systolic: "Systolic BP (mmHg)",
  diastolic: "Diastolic BP (mmHg)",
  pulse: "Pulse (bpm)",
  temperature: "Temperature (°C)",
  weight: "Weight (kg)",
  height: "Height (cm)",
  spo2: "SpO₂ (%)",
};
function fields(src: Fields = {}): Fields {
  return Object.fromEntries(
    Object.keys(labels).map((k) => [
      k,
      src[k.replace(/[A-Z]/g, (m) => "_" + m.toLowerCase())] ?? "",
    ]),
  );
}
function show(v: unknown) {
  return Array.isArray(v)
    ? v.join(", ") || "No entries"
    : v && typeof v === "object"
      ? JSON.stringify(v)
      : String(v || "Not recorded");
}
export function Vitals({
  row,
  run,
  close,
}: {
  row: Visit;
  run: Run;
  close: () => void;
}) {
  return (
    <form
      className="cl-form"
      onSubmit={(e) => {
        e.preventDefault();
        void run(
          "/visits/" + row.id + "/vitals",
          Object.fromEntries(new FormData(e.currentTarget)),
          close,
        );
      }}
    >
      <b className="cl-full">
        {row.token} · {row.full_name} · {row.patient_no}
      </b>
      {Object.entries(units).map(([k, v]) => (
        <label key={k}>
          {v}
          <input type="number" min="0.01" step="0.01" name={k} />
        </label>
      ))}
      <button className="primary cl-full">Record observations</button>
    </form>
  );
}
function Tasks({ d, r, run }: { d: Directory; r: Visit; run: Run }) {
  const [kind, set] = useState("Follow-up");
  return (
    <details>
      <summary>Plan follow-up or referral</summary>
      <form
        className="cl-form"
        onSubmit={(e) => {
          e.preventDefault();
          const f = e.currentTarget;
          void run(
            "/visits/" + r.id + "/task",
            Object.fromEntries(new FormData(f)),
            () => {
              f.reset();
              set("Follow-up");
            },
          );
        }}
      >
        <label>
          Action
          <select
            name="kind"
            value={kind}
            onChange={(e) => set(e.target.value)}
          >
            {["Follow-up", "Referral", "Repeat tests", "CKD reassessment"].map(
              (k) => (
                <option key={k}>{k}</option>
              ),
            )}
          </select>
        </label>
        <label>
          Due date
          <input name="due" required type="date" min={today()} />
        </label>
        <label className="cl-full">
          Receiving clinic
          <select key={kind} name="target" required defaultValue={r.clinic_id}>
            {d.destinations
              ?.filter(
                (x) => kind === "Referral" || x.hospital_id === d.hospital,
              )
              .map((x) => (
                <option key={x.id} value={x.id}>
                  {x.name} · {x.hospital}
                </option>
              ))}
          </select>
        </label>
        <label className="cl-full">
          Instructions
          <textarea name="note" maxLength={2000} required />
        </label>
        <small className="cl-full">
          Assigned to the receiving consultant. Book the appointment separately.
        </small>
        <button className="primary cl-full">Assign task</button>
      </form>
    </details>
  );
}
export function ClinicVisit({
  d,
  id,
  rows,
  go,
  run,
  reload,
  restore,
}: {
  restore: (row: Visit) => void;
  d: Directory;
  id: string;
  rows: Visit[];
  go: (r?: Visit) => void;
  run: Run;
  reload: () => void;
}) {
  const [detail, set] = useState<Detail>(),
    [error, err] = useState(""),
    [form, change] = useState<Fields>({}),
    [saving, status] = useState(""),
    [pending, mark] = useState(false);
  const revision = useRef(0),
    dirty = useRef(false),
    busy = useRef(false),
    nav = useNavigate();
  const url = "/visits/" + id;
  useEffect(() => {
    const ac = new AbortController();
    clinicApi<Detail>(url, undefined, undefined, ac.signal)
      .then((x) => {
        if (ac.signal.aborted || x.row.id !== id) return;
        restore(x.row);
        set(x);
        revision.current = x.versions?.[0]?.revision ?? 0;
        change(fields(x.note));
      })
      .catch((e) => {
        if (!ac.signal.aborted) err(message(e));
      });
    const warn = (e: BeforeUnloadEvent) => {
      if (dirty.current) {
        e.preventDefault();
        e.returnValue = true;
      }
    };
    window.addEventListener("beforeunload", warn);
    return () => {
      ac.abort();
      window.removeEventListener("beforeunload", warn);
    };
  }, [url, id]);
  async function save(finish = false) {
    if (busy.current) return false;
    if (!dirty.current && !finish) return true;
    busy.current = true;
    mark(true);
    status("Saving…");
    err("");
    try {
      const x = await clinicApi<Detail>(
        url + (finish ? "/finalize" : "/draft"),
        { ...form, revision: revision.current },
      );
      if (x.row.id !== id)
        throw Error("Visit mismatch. Reload this consultation.");
      revision.current = x.versions?.[0]?.revision ?? 0;
      set(x);
      dirty.current = false;
      status(finish ? "Finalized" : "Saved");
      if (finish) reload();
      return true;
    } catch (e) {
      err(message(e));
      status("Unsaved");
      return false;
    } finally {
      busy.current = false;
      mark(false);
    }
  }
  useEffect(() => {
    if (!dirty.current) return;
    const t = setTimeout(() => void save(), 1000);
    return () => clearTimeout(t);
  }, [form]);
  const leave = async (fn: () => void) => {
    if (await save()) fn();
  };
  async function exportVisit(fhir: boolean) {
    if (!(await save())) return;
    try {
      if (!fhir) {
        await clinicApi("/output/consultation", { id });
        window.print();
        return;
      }
      const bundle = await clinicApi<unknown>(url + "/fhir");
      const a = document.createElement("a");
      a.href = URL.createObjectURL(
        new Blob([JSON.stringify(bundle, null, 2)], {
          type: "application/fhir+json",
        }),
      );
      a.download = "clinic-encounter.json";
      a.click();
      setTimeout(() => URL.revokeObjectURL(a.href), 1000);
    } catch (e) {
      err(message(e));
    }
  }
  const back = (
    <button disabled={pending} onClick={() => leave(() => go())}>
      <ArrowLeft size={16} />
      Clinic queue
    </button>
  );
  if (!detail)
    return (
      <>
        {back}
        <p role="status">{error || "Opening consultation…"}</p>
      </>
    );
  const r = detail.row,
    active = r.state === "in-consultation" && d.doctor;
  const doctor =
    "/doctor/workspace/" +
    r.patient_id +
    "?" +
    new URLSearchParams({
      queueId: r.queue_id,
      visitId: r.visit_id,
      consultationId: r.consultation_id,
    });
  const ckd =
    "/ai-cdss/ckd?" +
    new URLSearchParams({
      patientId: r.patient_id,
      ...(active ? { clinicAppointment: r.id } : {}),
    });
  return (
    <>
      <div className="cl-head">
        {back}
        <h2>{r.full_name}</h2>
        <b>
          {r.patient_no} · {r.token}
        </b>
        <span className="cl-pill">{r.state}</span>
      </div>
      {error && <p role="alert">{error}</p>}
      <div className="cl-print">
        <h2>Clinic consultation · {r.state}</h2>
        <h3>
          {r.full_name} · {r.patient_no}
        </h3>
        <p>
          {r.clinic_name} · {r.doctor} · {stamp(r.scheduled_at)}
        </p>
        {Object.entries(labels).map(
          ([key, label]) =>
            form[key] && (
              <p key={key}>
                <b>{label}</b> · {form[key]}
              </p>
            ),
        )}
        {Object.entries(detail.clinic_vitals ?? {}).map(([k, v]) => (
          <p key={k}>
            {units[k as keyof typeof units]} · {v}
          </p>
        ))}
      </div>
      <div className="cl-visit">
        <section className="cl-box">
          <h3>Session queue</h3>
          {rows
            .filter((v) => v.clinic_id === r.clinic_id && v.visit_id)
            .map((v) => (
              <button
                key={v.id}
                className={"cl-choice " + (v.id === id ? "chosen" : "")}
                onClick={() => leave(() => go(v))}
              >
                {v.token} · {v.full_name}
                <small>
                  {v.state} · {v.appointment_type}
                </small>
              </button>
            ))}
          <h3>Visit history</h3>
          {detail.history?.map((h) => (
            <details key={h.id}>
              <summary>{stamp(h.started_at)}</summary>
              {h.diagnosis} {h.icd10_code}
              <p>{h.treatment_plan}</p>
              {h.full_name}
            </details>
          ))}
          {!detail.history?.length && <p>No previous consultations</p>}
        </section>
        <section className="cl-box">
          <div className="cl-head">
            <h3>{r.clinic_name}</h3>
            <small>
              {detail.date_of_birth} · {detail.gender}
            </small>
          </div>
          <p>{detail.reason}</p>
          <p>Allergies · {show(detail.allergies)}</p>
          <p>History · {show(detail.chronic_diseases)}</p>
          <h3>Nursing observations</h3>
          <small>
            {detail.clinic_vitals_at
              ? stamp(detail.clinic_vitals_at)
              : "No observations recorded"}
          </small>
          <div className="cl-tags">
            {Object.entries(detail.clinic_vitals ?? {}).map(([k, v]) => (
              <span className="cl-pill" key={k}>
                {units[k as keyof typeof units]} · {v}
              </span>
            ))}
          </div>
          <fieldset disabled={!active || pending} className="cl-form">
            {Object.entries(labels).map(([k, v]) => (
              <label key={k}>
                {v}
                {[
                  "clinicalNotes",
                  "treatmentPlan",
                  "history",
                  "examination",
                  "followUpInstructions",
                ].includes(k) ? (
                  <textarea
                    rows={2}
                    value={form[k] ?? ""}
                    onChange={(e) => {
                      dirty.current = true;
                      status("Unsaved");
                      change({ ...form, [k]: e.target.value });
                    }}
                  />
                ) : (
                  <input
                    type={k === "followUpDate" ? "date" : "text"}
                    value={form[k] ?? ""}
                    onChange={(e) => {
                      dirty.current = true;
                      status("Unsaved");
                      change({ ...form, [k]: e.target.value });
                    }}
                  />
                )}
              </label>
            ))}
          </fieldset>
          <div className="cl-line">
            {active && (
              <>
                <button disabled={pending} onClick={() => save()}>
                  <Save size={16} />
                  Save draft
                </button>
                {d.complete && (
                  <button
                    disabled={pending || !form.clinicalNotes?.trim()}
                    className="primary"
                    onClick={() => {
                      if (
                        confirm(
                          "Finalize this consultation and complete the visit?",
                        )
                      )
                        void save(true);
                    }}
                  >
                    Finalize consultation
                  </button>
                )}
              </>
            )}
            <small aria-live="polite">{saving}</small>
          </div>
          {active && (
            <button
              className="cl-choice"
              onClick={() => leave(() => nav(doctor))}
            >
              <FileText size={16} />
              Prescriptions, laboratory and radiology orders ↗
            </button>
          )}
          {active && r.assessment_id && (
            <details>
              <summary>Record CKD interpretation</summary>
              <form
                className="cl-form"
                onSubmit={async (e) => {
                  e.preventDefault();
                  const f = e.currentTarget;
                  const body = Object.fromEntries(new FormData(f));
                  if (!(await save())) return;
                  try {
                    await clinicApi(url + "/interpret", {
                      ...body,
                      assessment: r.assessment_id,
                    });
                    const fresh = await clinicApi<Detail>(url);
                    set((x) => x && { ...x, decisions: fresh.decisions });
                    f.reset();
                    status("Interpretation saved");
                  } catch (e) {
                    err(message(e));
                  }
                }}
              >
                <label>
                  Decision
                  <select name="decision">
                    {[
                      "Interpretation",
                      "Confirm findings",
                      "Request tests",
                      "Request correction",
                      "Disagree",
                      "Approve follow-up",
                    ].map((s) => (
                      <option key={s}>{s}</option>
                    ))}
                  </select>
                </label>
                <label>
                  Next review
                  <input name="next" type="date" min={today()} />
                </label>
                <label className="cl-full">
                  Doctor comments
                  <textarea name="comments" required maxLength={2000} />
                </label>
                <small className="cl-full">
                  Records an interpretation of this assessment. Use the order
                  and task actions to arrange care.
                </small>
                <button className="primary cl-full">Save interpretation</button>
              </form>
            </details>
          )}
          {detail.decisions?.map((x) => (
            <article key={x.id}>
              <b>{x.decision}</b>
              <p>{x.comments}</p>
              <small>
                {x.full_name} · {stamp(x.recorded_at)}{" "}
                {x.next_review && "· Next review " + x.next_review}
              </small>
            </article>
          ))}
          {d.doctor && <Tasks d={d} r={r} run={run} />}
          <details>
            <summary>Note versions</summary>
            {detail.versions?.map((v) => (
              <details key={v.revision}>
                <summary>
                  {stamp(v.recorded_at)} · #{v.revision}
                </summary>
                {Object.entries(fields(v.snapshot))
                  .filter(([, v]) => v)
                  .map(([k, val]) => (
                    <p key={k}>
                      {labels[k as keyof typeof labels]} · {val}
                    </p>
                  ))}
              </details>
            ))}
          </details>
          <div className="cl-line">
            <button onClick={() => exportVisit(false)}>
              Print consultation
            </button>
            <button onClick={() => exportVisit(true)}>Export FHIR R4</button>
          </div>
        </section>
        <section className="cl-box">
          <h3>Renal review</h3>
          {r.ckd && d.doctor && (
            <>
              <button
                className="primary cl-choice"
                onClick={() => leave(() => nav(ckd))}
              >
                <BrainCircuit size={18} />
                {active ? "Start CKD assessment" : "Open CKD workspace"}
              </button>
              <small>
                Use verified laboratory results or upload a clinical PDF. Review
                sources before assessment.
              </small>
              <button
                className="cl-choice"
                onClick={() => leave(() => nav(ckd + "&view=intelligence"))}
              >
                Related risks and trends ↗
              </button>
            </>
          )}
          {detail.assessments?.slice(0, 3).map((x, i) => (
            <article key={x.id}>
              <b>{x.suggested_ckd_stage || "Stage unavailable"}</b>
              <p>
                {stamp(x.created_at)} · {x.review_status}
              </p>
              <p>Suggested code · {x.suggested_icd_code || "Unavailable"}</p>
              <small>
                {x.model_version} · {x.risk_category}
              </small>
              {x.reviewer && (
                <p>
                  Reviewed by {x.reviewer} · {stamp(x.reviewed_at)}
                </p>
              )}
              {i === 0 && d.doctor && (
                <CkdDoctorReview patientId={r.patient_id} assessmentId={x.id} />
              )}
            </article>
          ))}
          {!detail.assessments?.length && <p>No saved CKD assessment</p>}
          <details>
            <summary>Laboratory history</summary>
            {detail.labs?.map((x, i) => (
              <article key={i}>
                <b>
                  {x.display_name || x.feature_key} · {x.normalized_value}{" "}
                  {x.normalized_unit}
                </b>
                <small>
                  {stamp(x.effective_at)} · {x.status} · {x.source_type}
                </small>
              </article>
            ))}
            {!detail.labs?.length && <p>No results available</p>}
          </details>
          <h3>Investigations</h3>
          {detail.tests?.map((x, i) => (
            <p key={i}>
              {x.name} · {x.workflow_status}
            </p>
          ))}
          {!detail.tests?.length && <p>No investigations recorded</p>}
        </section>
      </div>
      {d.doctor && r.ckd && !!detail.assessments?.length && (
        <CkdGeneratedReports patientId={r.patient_id} />
      )}
    </>
  );
}
