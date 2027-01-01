import { ClinicPatientProfile } from "./ClinicPatientProfile";
import { DiagnosisSearchSelector } from "../selectors/EntitySearchSelectors";
import { ClinicVisitOrders, resultText } from "./ClinicVisitOrders";
import { useClinicText } from "../../i18n/clinicText";
import { useRef, useEffect, useState } from "react";
import {
  ArrowLeft,
  BrainCircuit,
  FlaskConical,
  Pill,
  ScanLine,
  Save,
} from "lucide-react";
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
  currentMedications: "Current medications",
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
function show(v: unknown, tr: (key: string) => string) {
  return Array.isArray(v)
    ? v.join(", ") || tr("No entries")
    : v && typeof v === "object"
      ? JSON.stringify(v)
      : String(v || tr("Not recorded"));
}
function NextSteps({ detail }: { detail: Detail }) {
  const tr = useClinicText(),
    r = detail.row,
    active = r.state === "in-consultation";
  return (
    <>
      <b>{tr("Suggested next steps")}</b>
      <ul>
        {r.state === "called" && (
          <li>{tr("Confirm patient identity before starting")}</li>
        )}
        {active && (
          <li>
            {tr(
              detail.clinic_vitals_at
                ? "Review recorded observations and allergies"
                : "Review allergies and check missing observations",
            )}
          </li>
        )}
        {active &&
          r.ckd &&
          (r.review_status ??
            detail.assessments?.find((x) => x.encounter_id === r.visit_id)
              ?.review_status) === "AWAITING_REVIEW" && (
            <li>{tr("CKD assessments awaiting review")}</li>
          )}
        {active && !detail.note?.clinical_notes && (
          <li>{tr("Record clinical notes before finalising")}</li>
        )}
        {!active && r.state !== "called" && (
          <li>{tr("Review the consultation")}</li>
        )}
      </ul>
    </>
  );
}
function RecordSummary({ detail }: { detail: Detail }) {
  const tr = useClinicText();
  const previous = detail.history?.find(
    (x) => x.id !== detail.row.consultation_id,
  );
  return (
    <div className="cl-summary">
      <div>
        <b>{tr("Allergies")}</b>
        <p>{show(detail.allergies, tr)}</p>
      </div>
      <div>
        <b>{tr("Medical history")}</b>
        <p>{show(detail.chronic_diseases, tr)}</p>
      </div>
      <div>
        <b>{tr("Current medications")}</b>
        <p>{detail.note?.current_medications || tr("Not recorded")}</p>
        {previous?.current_medications &&
          previous.current_medications !== detail.note?.current_medications && (
            <small>
              {stamp(previous.started_at)} · {previous.current_medications}
            </small>
          )}
      </div>
      <div>
        <b>{tr("Visit history")}</b>
        {previous ? (
          <>
            <p>
              {stamp(previous.started_at)} · {previous.full_name}
            </p>
            <p>
              {[
                previous.diagnosis,
                previous.icd10_code,
                previous.clinical_notes,
                previous.treatment_plan,
              ]
                .filter(Boolean)
                .join(" · ")}
            </p>
          </>
        ) : (
          <p>{tr("No previous consultations")}</p>
        )}
      </div>
      <div>
        <b>{tr("Verified laboratory results")}</b>
        {detail.results?.length ? (
          detail.results.map((x) => (
            <p key={x.id}>
              {x.test_type} · {resultText(x)}
              <small>{stamp(x.verified_at)}</small>
            </p>
          ))
        ) : (
          <p>{tr(detail.results ? "No results available" : "Unavailable")}</p>
        )}
      </div>
      <div>
        <b>{tr("Dispensing history")}</b>
        {detail.medications?.length ? (
          detail.medications.map((x) => (
            <p key={x.id}>
              {x.medicines}
              <small>
                {x.prescription_no} · {stamp(x.dispensed_at)}
              </small>
            </p>
          ))
        ) : (
          <p>{tr(detail.medications ? "No entries" : "Unavailable")}</p>
        )}
      </div>
    </div>
  );
}

export function ClinicMonitor({
  row,
  hospital,
  counter,
}: {
  row: Visit;
  hospital: string;
  counter: number;
}) {
  const tr = useClinicText();
  const [data, setData] = useState<Detail>();
  const [error, fail] = useState("");
  const [revision, refresh] = useState(0);
  const { id, patient_id, state, consultation_id } = row;
  useEffect(() => {
    const ac = new AbortController();
    fail("");
    setData(undefined);
    clinicApi<Detail>("/visits/" + id, undefined, hospital, ac.signal)
      .then((next) => {
        if (ac.signal.aborted) return;
        if (
          !next.readOnly ||
          next.row.id !== id ||
          next.row.patient_id !== patient_id
        )
          throw Error("Visit mismatch. Reload this consultation.");
        setData(next);
      })
      .catch((e) => {
        if (!ac.signal.aborted) fail(message(e));
      });
    return () => ac.abort();
  }, [hospital, id, patient_id, state, consultation_id, counter, revision]);
  const latest = data?.assessments?.[0];
  const note = fields(data?.note);
  return (
    <div className="cl-monitor">
      <div className="cl-head">
        <b>
          {tr("Read-only consultation")} {data && " · " + tr(data.row.state)}
        </b>
        <button
          type="button"
          onClick={() => refresh((n) => n + 1)}
          disabled={!error && !data}
        >
          {tr(error ? "Retry" : "Refresh")}
        </button>
      </div>
      {error ? (
        <p role="alert">{tr(error)}</p>
      ) : !data ? (
        <p role="status">{tr("Opening consultation…")}</p>
      ) : (
        <>
          {["called", "in-consultation"].includes(data.row.state) && (
            <div className="cl-suggestions">
              <NextSteps detail={data} />
            </div>
          )}
          <RecordSummary detail={data} />
          <div className="cl-head">
            <h3>{tr("Clinic consultation")}</h3>
            <small>
              {tr("Visit reason")} · {data.reason || tr("Not recorded")}
            </small>
          </div>
          <div className="cl-tags">
            {Object.entries(units).map(([k, label]) => (
              <span className="cl-pill" key={k}>
                {tr(label)} · {data.clinic_vitals?.[k] ?? "—"}
              </span>
            ))}
          </div>
          <dl className="cl-summary">
            {Object.entries(labels).map(([k, label]) => (
              <div key={k}>
                <dt>{tr(label)}</dt>
                <dd>{note[k] || tr("Not recorded")}</dd>
              </div>
            ))}
          </dl>
          <ClinicVisitOrders orders={data.orders} />
          {(data.row.ckd || latest) && (
            <div>
              <h3>{tr("Renal review")}</h3>
              {latest ? (
                <p>
                  {stamp(latest.created_at)} ·{" "}
                  {latest.suggested_ckd_stage || tr("Stage unavailable")} ·{" "}
                  {tr("Suggested code")} {latest.suggested_icd_code || "—"} ·{" "}
                  {tr(latest.risk_category || "Unavailable")} ·{" "}
                  {tr(latest.review_status)}{" "}
                  {latest.reviewer && " · " + latest.reviewer}
                </p>
              ) : (
                <p>{tr("No saved CKD assessment")}</p>
              )}
              {data.decisions?.map((x) => (
                <p key={x.id}>
                  {stamp(x.recorded_at)} · {x.full_name} · {tr(x.decision)} ·{" "}
                  {x.comments}
                </p>
              ))}
            </div>
          )}
        </>
      )}
    </div>
  );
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
  const tr = useClinicText();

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
          {tr(v)}
          <input type="number" min="0.01" step="0.01" name={k} />
        </label>
      ))}
      <button className="primary cl-full">{tr("Record observations")}</button>
    </form>
  );
}
function Tasks({ d, r, run }: { d: Directory; r: Visit; run: Run }) {
  const tr = useClinicText();

  const [kind, set] = useState("Follow-up");
  return (
    <details>
      <summary>{tr("Plan follow-up or referral")}</summary>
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
          {tr("Action")}
          <select
            name="kind"
            value={kind}
            onChange={(e) => set(e.target.value)}
          >
            {["Follow-up", "Referral", "Repeat tests", "CKD reassessment"].map(
              (k) => (
                <option key={k} value={k}>
                  {tr(k)}
                </option>
              ),
            )}
          </select>
        </label>
        <label>
          {tr("Due date")}
          <input name="due" required type="date" min={today()} />
        </label>
        <label className="cl-full">
          {tr("Receiving clinic")}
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
          {tr("Instructions")}
          <textarea name="note" maxLength={2000} required />
        </label>
        <small className="cl-full">
          {tr(
            "Assigned to the receiving consultant. Book the appointment separately.",
          )}
        </small>
        <button className="primary cl-full">{tr("Assign task")}</button>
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
  const tr = useClinicText();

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
  const [refreshVisit, refresh] = useState(0);
  useEffect(() => {
    const ac = new AbortController();
    set(undefined);
    clinicApi<Detail>(url, undefined, d.hospital, ac.signal)
      .then((x) => {
        if (ac.signal.aborted || x.row.id !== id) return;
        err("");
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
  }, [url, id, refreshVisit, d.hospital]);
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
      {tr("Clinic queue")}
    </button>
  );
  if (!detail)
    return (
      <>
        {back}
        <p role="status">{tr(error) || tr("Opening consultation…")}</p>
      </>
    );
  const r = detail.row,
    active =
      r.state === "in-consultation" && d.doctor && d.user === r.doctor_id;
  if (d.monitor)
    return (
      <>
        {back}
        <ClinicPatientProfile row={r} hospital={d.hospital}>
          <ClinicMonitor row={r} hospital={d.hospital} counter={refreshVisit} />
        </ClinicPatientProfile>
      </>
    );
  const refreshDetails = () => leave(() => refresh((n) => n + 1));
  const orderPath = (order: string) =>
    "/clinics?" +
    new URLSearchParams({
      visit: r.id,
      patient: r.patient_id,
      order,
    });
  const ckd =
    "/ai-cdss/ckd?" +
    new URLSearchParams({
      patientId: r.patient_id,
      ...(active ? { clinicAppointment: r.id } : {}),
    });
  return (
    <>
      <div className="cl-head">{back}</div>
      <ClinicPatientProfile
        key={r.id}
        row={r}
        hospital={d.hospital}
        leave={leave}
      >
        <div className="cl-head">
          <div>
            <small>
              {r.location} · {r.appointment_no}
            </small>
            <strong>
              {tr("Visit reason")} · {detail.reason || tr("Not recorded")}
            </strong>
          </div>
        </div>
        {d.doctor && (
          <div className="cl-suggestions">
            <NextSteps detail={detail} />
            {detail.note?.treatment_plan && (
              <p>
                <b>{tr("Treatment plan")}</b> · {detail.note.treatment_plan}
              </p>
            )}
            {detail.note?.follow_up_instructions && (
              <p>
                <b>{tr("Follow-up instructions")}</b> ·{" "}
                {detail.note.follow_up_instructions}
              </p>
            )}
            {detail.note?.follow_up_date && (
              <p>
                <b>{tr("Follow-up date")}</b> · {detail.note.follow_up_date}
              </p>
            )}
          </div>
        )}
        {d.doctor && r.state === "called" && (
          <button
            className="primary cl-choice"
            onClick={() => run(url + "/start", {}, () => refresh((n) => n + 1))}
          >
            {tr("Start consultation")}
          </button>
        )}
        {active && (
          <div className="cl-line cl-orders">
            <button
              disabled={pending}
              onClick={() => leave(() => nav(orderPath("lab")))}
            >
              <FlaskConical size={16} />
              {tr("Laboratory")}
            </button>
            <button
              disabled={pending}
              onClick={() => leave(() => nav(orderPath("radiology")))}
            >
              <ScanLine size={16} />
              {tr("Radiology")}
            </button>
            <button
              disabled={pending}
              onClick={() => leave(() => nav(orderPath("pharmacy")))}
            >
              <Pill size={16} />
              {tr("Pharmacy")}
            </button>
          </div>
        )}
      </ClinicPatientProfile>
      {error && <p role="alert">{tr(error)}</p>}
      <div className="cl-print">
        <h2>
          {tr("Clinic consultation")} · {tr(r.state)}
        </h2>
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
                <b>{tr(label)}</b> · {form[key]}
              </p>
            ),
        )}
        {Object.entries(detail.clinic_vitals ?? {}).map(([k, v]) => (
          <p key={k}>
            {tr(units[k as keyof typeof units])} · {v}
          </p>
        ))}
      </div>
      <div className="cl-visit">
        <section className="cl-box">
          <h3>{tr("Session queue")}</h3>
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
                  {tr(v.state)} · {tr(v.appointment_type)}
                </small>
              </button>
            ))}
          <h3>{tr("Visit history")}</h3>
          {detail.history?.map((h) => (
            <details key={h.id}>
              <summary>{stamp(h.started_at)}</summary>
              {h.diagnosis} {h.icd10_code}
              <p>{h.treatment_plan}</p>
              {h.full_name}
            </details>
          ))}
          {!detail.history?.length && <p>{tr("No previous consultations")}</p>}
        </section>
        <section className="cl-box">
          <h3>{tr("Clinic consultation")}</h3>
          {d.doctor ? (
            <RecordSummary detail={detail} />
          ) : (
            <>
              <p>
                {tr("Allergies")} · {show(detail.allergies, tr)}
              </p>
              <p>
                {tr("History")} · {show(detail.chronic_diseases, tr)}
              </p>
            </>
          )}
          <h3>{tr("Nursing observations")}</h3>
          <small>
            {detail.clinic_vitals_at
              ? stamp(detail.clinic_vitals_at)
              : tr("No observations recorded")}
          </small>
          <div className="cl-tags">
            {Object.entries(detail.clinic_vitals ?? {}).map(([k, v]) => (
              <span className="cl-pill" key={k}>
                {tr(units[k as keyof typeof units])} · {v}
              </span>
            ))}
          </div>
          {d.doctor &&
            !detail.clinic_vitals_at &&
            (r.state === "called" || active) && (
              <details>
                <summary>{tr("Record observations")}</summary>
                <Vitals
                  row={r}
                  run={async (path, body, done) => {
                    if (await save()) await run(path, body, done);
                  }}
                  close={() => refresh((n) => n + 1)}
                />
              </details>
            )}
          {active && (
            <div className="cl-icd">
              <b>{tr("Search ICD-10")}</b>
              <DiagnosisSearchSelector
                disabled={pending}
                onChange={(_, option) => {
                  if (!option?.meta?.code) return;
                  dirty.current = true;
                  status("Unsaved");
                  change({
                    ...form,
                    icd10Code: String(option.meta.code),
                    diagnosis:
                      option.label.split(" · ").slice(1).join(" · ") ||
                      option.label,
                  });
                }}
              />
            </div>
          )}
          <fieldset disabled={!active || pending} className="cl-form">
            {Object.entries(labels).map(([k, v]) => (
              <label key={k}>
                {tr(v)}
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
                  {tr("Save draft")}
                </button>
                {d.complete && (
                  <button
                    disabled={pending || !form.clinicalNotes?.trim()}
                    className="primary"
                    onClick={() => {
                      if (
                        confirm(
                          tr(
                            "Finalize this consultation and complete the visit?",
                          ),
                        )
                      )
                        void save(true);
                    }}
                  >
                    {tr("Finalize consultation")}
                  </button>
                )}
              </>
            )}
            <small aria-live="polite">{tr(saving)}</small>
          </div>

          {d.doctor && r.consultation_id && (
            <ClinicVisitOrders
              orders={detail.orders}
              refresh={refreshDetails}
            />
          )}
          {active && r.assessment_id && (
            <details>
              <summary>{tr("Record CKD interpretation")}</summary>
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
                  {tr("Decision")}
                  <select name="decision">
                    {[
                      "Interpretation",
                      "Confirm findings",
                      "Request tests",
                      "Request correction",
                      "Disagree",
                      "Approve follow-up",
                    ].map((s) => (
                      <option key={s} value={s}>
                        {tr(s)}
                      </option>
                    ))}
                  </select>
                </label>
                <label>
                  {tr("Next review")}
                  <input name="next" type="date" min={today()} />
                </label>
                <label className="cl-full">
                  {tr("Doctor comments")}
                  <textarea name="comments" required maxLength={2000} />
                </label>
                <small className="cl-full">
                  {tr(
                    "Records an interpretation of this assessment. Use the order and task actions to arrange care.",
                  )}
                </small>
                <button className="primary cl-full">
                  {tr("Save interpretation")}
                </button>
              </form>
            </details>
          )}
          {detail.decisions?.map((x) => (
            <article key={x.id}>
              <b>{tr(x.decision)}</b>
              <p>{x.comments}</p>
              <small>
                {x.full_name} · {stamp(x.recorded_at)}{" "}
                {x.next_review &&
                  "· " + tr("Next review") + " " + x.next_review}
              </small>
            </article>
          ))}
          {d.doctor && <Tasks d={d} r={r} run={run} />}
          <details>
            <summary>{tr("Note versions")}</summary>
            {detail.versions?.map((v) => (
              <details key={v.revision}>
                <summary>
                  {stamp(v.recorded_at)} · #{v.revision}
                </summary>
                {Object.entries(fields(v.snapshot))
                  .filter(([, v]) => v)
                  .map(([k, val]) => (
                    <p key={k}>
                      {tr(labels[k as keyof typeof labels])} · {val}
                    </p>
                  ))}
              </details>
            ))}
          </details>
          <div className="cl-line">
            <button onClick={() => exportVisit(false)}>
              {tr("Print consultation")}
            </button>
            <button onClick={() => exportVisit(true)}>
              {tr("Export FHIR R4")}
            </button>
          </div>
        </section>
        <section className="cl-box">
          <h3>{tr("Renal review")}</h3>
          {r.ckd && d.doctor && (
            <>
              <button
                className="primary cl-choice"
                onClick={() => leave(() => nav(ckd))}
              >
                <BrainCircuit size={18} />
                {active ? tr("Start CKD assessment") : tr("Open CKD workspace")}
              </button>
              <small>
                {tr(
                  "Use verified laboratory results or upload a clinical PDF. Review sources before assessment.",
                )}
              </small>
              <button
                className="cl-choice"
                onClick={() => leave(() => nav(ckd + "&view=intelligence"))}
              >
                {tr("Related risks and trends ↗")}
              </button>
            </>
          )}
          {detail.assessments?.slice(0, 3).map((x, i) => (
            <article key={x.id}>
              <b>{x.suggested_ckd_stage || tr("Stage unavailable")}</b>
              <p>
                {stamp(x.created_at)} · {tr(x.review_status)}
              </p>
              <p>
                {tr("Suggested code")} ·{" "}
                {x.suggested_icd_code || tr("Unavailable")}
              </p>
              <small>
                {x.model_version} · {tr(x.risk_category)}
              </small>
              {x.reviewer && (
                <p>
                  {tr("Reviewed by")} {x.reviewer} · {stamp(x.reviewed_at)}
                </p>
              )}
              {i === 0 && d.doctor && (
                <CkdDoctorReview patientId={r.patient_id} assessmentId={x.id} />
              )}
            </article>
          ))}
          {!detail.assessments?.length && (
            <p>{tr("No saved CKD assessment")}</p>
          )}
          <details>
            <summary>{tr("Laboratory history")}</summary>
            {detail.labs?.map((x, i) => (
              <article key={i}>
                <b>
                  {x.display_name || x.feature_key} · {x.normalized_value}{" "}
                  {x.normalized_unit}
                </b>
                <small>
                  {stamp(x.effective_at)} · {tr(x.status)} · {x.source_type}
                </small>
              </article>
            ))}
            {!detail.labs?.length && <p>{tr("No results available")}</p>}
          </details>
          <h3>{tr("Investigations")}</h3>
          {detail.tests?.map((x, i) => (
            <p key={i}>
              {x.name} · {tr(x.workflow_status)}
            </p>
          ))}
          {!detail.tests?.length && <p>{tr("No investigations recorded")}</p>}
        </section>
      </div>
      {d.doctor && r.ckd && !!detail.assessments?.length && (
        <CkdGeneratedReports patientId={r.patient_id} />
      )}
    </>
  );
}
