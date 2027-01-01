import { ClinicOrderEntry } from "../components/clinics/ClinicOrderEntry";
import { Workspace } from "./DoctorWorkspace";
import { ClinicPatientProfile } from "../components/clinics/ClinicPatientProfile";
import { useClinicText } from "../i18n/clinicText";
import { useEffect, useState, useRef } from "react";
import { useSearchParams } from "react-router-dom";

import {
  RefreshCw,
  CalendarPlus,
  UserPlus,
  Users,
  CalendarDays,
  Stethoscope,
  ClipboardList,
  Activity,
  ArrowRightLeft,
  ChartColumn,
  Settings2,
  LayoutDashboard,
  CalendarClock,
  ChevronRight,
  Clock,
  Printer,
  ArrowUpRight,
} from "lucide-react";
import {
  clinicApi,
  elapsed,
  openState,
  busyState,
  today,
  stamp,
  time,
  message,
  type Board,
  type Visit,
  type Directory,
  type Clinic,
  type Patient,
  type Run,
  type Enrolled,
  type Task,
} from "../services/clinicService";
import {
  Booking,
  Setup,
  Modal,
  Options,
  SessionTimes,
  days,
} from "../components/clinics/ClinicForms";
import {
  ClinicVisit,
  Vitals,
  ClinicMonitor,
} from "../components/clinics/ClinicVisit";
import { ClinicReports } from "../components/clinics/ClinicReports";
import "./clinics.css";

const tabs = [
  "Overview",
  "Queue",
  "Appointments",
  "Consultations",
  "Register",
  "CKD monitoring",
  "Follow-ups",
  "Referrals",
  "Reports",
  "Settings",
];
const icons = [
  LayoutDashboard,
  Users,
  CalendarDays,
  Stethoscope,
  ClipboardList,
  Activity,
  CalendarClock,
  ArrowRightLeft,
  ChartColumn,
  Settings2,
];
type Popup = {
  name: string;
  c?: Clinic;
  row?: Visit;
  person?: Patient;
  card?: Enrolled;
  task?: Task;
};
const pending = (t: Task) => ["Pending", "Accepted"].includes(t.state);
const matches = (r: Visit, f: string) => {
  switch (f) {
    case "checked":
      return !!r.checked_in_at;
    case "waiting":
      return busyState(r);
    case "review":
      return (
        r.consultation_state === "ready_for_review" ||
        r.consultation_state === "awaiting_results"
      );
    case "ckd":
      return r.review_status === "AWAITING_REVIEW";
    default:
      return !f || r.state === f;
  }
};
const asPatient = (r: Enrolled) => ({
  id: r.patient_id,
  patient_no: r.patient_no,
  full_name: r.full_name,
});
export function ClinicManagement() {
  const tr = useClinicText();

  const [params, route] = useSearchParams(),
    visit = params.get("visit") || "";
  const [hospital, setHospital] = useState(""),
    [cid, setClinic] = useState(""),
    [date, setDate] = useState(today()),
    [page, setPage] = useState(0);
  const [tab, setTab] = useState(0),
    [filter, select] = useState(""),
    [term, search] = useState(""),
    [period, range] = useState("All"),
    [doc, who] = useState("");
  const [directory, setDirectory] = useState<Directory>(),
    [board, setBoard] = useState<Board>(),
    [busy, setBusy] = useState(false),
    [error, err] = useState(""),
    [notice, say] = useState(""),
    [counter, bump] = useState(0),
    [loading, load] = useState(true),
    [pop, open] = useState<Popup>();
  const [profileId, showProfile] = useState<string>();
  const profileAnchor = useRef<HTMLDivElement>(null);
  const ticket = useRef(0),
    lock = useRef(false);
  const reload = () => bump((i) => i + 1);
  function switchTab(t: number, f = "") {
    select(f);
    setTab(t);
    showProfile(undefined);
    search("");
    range("All");
    setPage(0);
    say("");
  }
  function go(r?: Visit) {
    window.scrollTo({ top: 0, behavior: "instant" });
    route(r ? { visit: r.id } : {});
    if (!r) {
      switchTab(1);
      reload();
    }
  }
  function close() {
    if (!lock.current) {
      open(undefined);
      err("");
    }
  }
  useEffect(() => {
    const ac = new AbortController(),
      n = ++ticket.current;
    const scope = new URLSearchParams({ date, page: String(page) });
    if (cid) scope.set("clinic", cid);
    load(true);
    err("");
    Promise.all([
      clinicApi<Directory>("", undefined, hospital, ac.signal),
      clinicApi<Board>("/board?" + scope, undefined, hospital, ac.signal),
    ])
      .then(([d, b]) => {
        if (!ac.signal.aborted && ticket.current === n) {
          // Keep the API's alphabetical order within each group.
          const renal = (c: Clinic) =>
            Number(
              c.active && c.enabled && c.category === "Nephrology / Renal",
            );
          setDirectory({
            ...d,
            clinics: [...d.clinics].sort((a, b) => renal(b) - renal(a)),
          });
          setBoard(b);
        }
      })
      .catch((e) => {
        if (!ac.signal.aborted) {
          err(message(e));
          setBoard(undefined);
        }
      })
      .finally(() => {
        if (!ac.signal.aborted) load(false);
      });
    return () => ac.abort();
  }, [hospital, cid, date, page, counter]);
  const run: Run = async (path, body, done) => {
    if (lock.current) return;
    lock.current = true;
    setBusy(true);
    err("");
    say("");
    try {
      const result = await clinicApi<{ id?: string }>(path, body, hospital);
      lock.current = false;
      done?.(result);
      reload();
      window.dispatchEvent(new Event("clinic-changed"));
      say("Changes saved.");
    } catch (e) {
      err(message(e));
    } finally {
      lock.current = false;
      setBusy(false);
    }
  };
  const d = directory!,
    b = board!;
  if (!d || !b)
    return (
      <div className="cl">
        <div className="cl-box">
          {error ? (
            <>
              <p role="alert">{tr(error)}</p>
              <button onClick={reload}>{tr("Retry")}</button>
            </>
          ) : (
            <p className="cl-load">{tr("Loading clinic sessions…")}</p>
          )}
        </div>
      </div>
    );
  function afterCall(appointment?: string) {
    switchTab(3);
    if (d.doctor && appointment) route({ visit: appointment });
    else showProfile(appointment);
  }
  const c = d.clinics.find((k) => k.id === cid),
    clinics = d.clinics.filter((k) => !c || c.id === k.id),
    clinical = d.doctor || d.nurse;
  const active = clinics.filter((x) => x.active && x.enabled),
    rows = b.rows.filter((x) => !doc || x.doctor_id === doc);
  const tasks = b.tasks.filter((x) => !doc || x.assigned_to === doc),
    late = tasks.filter((x) => pending(x) && x.due < today());
  const patients = rows.filter(
    (r) =>
      matches(r, filter) &&
      [
        r.full_name,
        r.token,
        r.patient_no,
        r.doctor,
        r.appointment_no,
        r.clinic_name,
      ]
        .join(" ")
        .toLowerCase()
        .includes(term.toLowerCase()),
  );
  const kpis: [string, number, number, string][] = [
    ["Active clinics", active.length, 9, "active"],
    ["Appointments", rows.length, 2, ""],
    [
      "Checked in",
      rows.filter((r) => matches(r, "checked")).length,
      1,
      "checked",
    ],
    ["Waiting", rows.filter(busyState).length, 1, "waiting"],
    [
      "In consultation",
      rows.filter((r) => r.state === "in-consultation").length,
      3,
      "in-consultation",
    ],
    [
      "Completed",
      rows.filter((r) => r.state === "completed").length,
      3,
      "completed",
    ],
    ["Missed", rows.filter((r) => r.state === "no_show").length, 2, "no_show"],
    ["Overdue tasks", late.length, 6, "overdue"],
  ];
  if (clinical)
    kpis.push(
      [
        "Doctor review",
        rows.filter((r) => matches(r, "review")).length,
        3,
        "review",
      ],
      ["CKD reviews", rows.filter((r) => matches(r, "ckd")).length, 5, "ckd"],
    );
  const docs = d.staff.filter(
    (x) => x.role === "doctor" && (!c || c.staff.includes(x.id)),
  );
  function selectPatient(row: Visit) {
    if (d.doctor && (row.state === "called" || row.consultation_id)) {
      go(row);
      return;
    }
    showProfile(row.id);
    requestAnimationFrame(() =>
      profileAnchor.current?.scrollIntoView({ block: "nearest" }),
    );
  }
  function patientPanel(row: Visit, dialog = false) {
    const canStart =
      d.doctor && (row.state === "called" || row.state === "waiting");
    const canOpen = d.doctor && !!row.consultation_id;
    const canMeasure = d.nurse && busyState(row) && !row.clinic_vitals_at;
    const guidance =
      row.state === "called"
        ? "Awaiting assigned doctor"
        : row.state === "in-consultation"
          ? "In consultation"
          : row.state === "waiting"
            ? "Waiting to be called"
            : openState(row)
              ? "Check in on the session date"
              : row.state;
    return (
      <ClinicPatientProfile
        key={row.id}
        row={row}
        hospital={d.hospital}
        dismiss={dialog ? undefined : () => showProfile("")}
      >
        <div className="cl-head">
          <div>
            <small>
              {row.location} · {row.appointment_no}
            </small>
            {!d.monitor && (
              <strong>
                {tr(
                  canStart
                    ? "Confirm patient identity before starting"
                    : canOpen
                      ? "Review the consultation"
                      : guidance,
                )}
              </strong>
            )}
            {row.state === "called" && !d.doctor && !d.monitor && (
              <p>
                {tr(
                  "The assigned doctor can start the consultation and review orders.",
                )}
              </p>
            )}
          </div>
          {canStart && (
            <button
              className="primary"
              onClick={() =>
                run("/visits/" + row.id + "/start", {}, () => {
                  close();
                  go(row);
                })
              }
            >
              {tr("Start consultation")}
            </button>
          )}
          {canOpen && (
            <button
              className="primary"
              onClick={() => {
                close();
                go(row);
              }}
            >
              {tr("Open consultation")}
            </button>
          )}
          {canMeasure && (
            <button onClick={() => open({ name: "Nursing assessment", row })}>
              {tr("Record observations")}
            </button>
          )}
        </div>
        {d.monitor && (
          <ClinicMonitor
            key={row.id + d.hospital}
            row={row}
            hospital={d.hospital}
            counter={counter}
          />
        )}
      </ClinicPatientProfile>
    );
  }
  function operations(r: Visit) {
    const waiting = busyState(r),
      booked = openState(r);
    const act = (action: string, data = {}) =>
      run(
        "/visits/" + r.id + "/" + action,
        data,
        action === "call" || action === "recall"
          ? () => afterCall(r.id)
          : undefined,
      );
    return (
      <div className="cl-line">
        {booked && d.manage && (
          <button
            className="primary"
            disabled={date !== today()}
            onClick={() => act("check-in")}
          >
            {tr("Check in")}
          </button>
        )}
        {waiting && d.manage && (
          <button
            onClick={() =>
              act(
                r.state === "called"
                  ? "recall"
                  : r.state === "paused"
                    ? "resume"
                    : "call",
              )
            }
          >
            {r.state === "called"
              ? tr("Recall")
              : r.state === "paused"
                ? tr("Resume")
                : tr("Call")}
          </button>
        )}
        {waiting && clinical && !r.clinic_vitals_at && (
          <button onClick={() => open({ name: "Nursing assessment", row: r })}>
            {tr("Vitals")}
          </button>
        )}
        {waiting && d.doctor && r.state !== "paused" && (
          <button
            className="primary"
            onClick={() => run("/visits/" + r.id + "/start", {}, () => go(r))}
          >
            {tr("Start consultation")}
          </button>
        )}
        {r.state === "called" && !d.doctor && (
          <small>{tr("Awaiting assigned doctor")}</small>
        )}
        {r.consultation_id && d.doctor && (
          <button className="primary" onClick={() => go(r)}>
            {tr("Open")} <ArrowUpRight size={14} />
          </button>
        )}
        <button
          aria-label={tr("More for") + " " + r.token}
          onClick={() => open({ name: "Appointment actions", row: r })}
        >
          •••
        </button>
      </div>
    );
  }
  function table(list: Visit[]) {
    if (!list.length)
      return (
        <div className="cl-empty">
          <CalendarDays size={27} />
          <b>{tr("No matching visits")}</b>
          <p>{tr("Check the session date or change the filters.")}</p>
        </div>
      );
    return (
      <div className="cl-table">
        <table>
          <thead>
            <tr>
              {[
                "Token",
                "Patient",
                "Clinic & doctor",
                "Status",
                "Time",
                "Actions",
              ].map((k) => (
                <th key={k}>{tr(k)}</th>
              ))}
            </tr>
          </thead>
          <tbody>
            {list.map((r) => (
              <tr key={r.id}>
                <td>
                  <b>{r.token}</b>
                  <small>{time(r.scheduled_at)}</small>
                </td>
                <td>
                  <button
                    className="cl-profile-name"
                    onClick={() => selectPatient(r)}
                    title={tr("Patient profile")}
                  >
                    {r.full_name}
                  </button>
                  <small>
                    {r.patient_no} · {tr(r.appointment_type)}
                  </small>
                </td>
                <td>
                  {r.clinic_name}
                  <small>{r.doctor}</small>
                </td>
                <td>
                  <span className="cl-pill">
                    {tr(r.state).replaceAll("_", " ")}
                  </span>
                  <small>
                    {tr(r.priority)}
                    {r.clinic_vitals_at ? " · " + tr("Vitals saved") : ""}
                  </small>
                  {r.review_status && (
                    <small>
                      CKD · {tr(r.review_status).replaceAll("_", " ")}
                    </small>
                  )}
                </td>
                <td>
                  {r.started_at
                    ? elapsed(r.started_at, r.completed_at) +
                      " " +
                      tr("min consult")
                    : r.checked_in_at && busyState(r)
                      ? elapsed(r.checked_in_at) + " " + tr("min wait")
                      : "—"}
                </td>
                <td>{operations(r)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    );
  }
  const filteredTasks = tasks.filter((x) => {
    if (filter === "overdue") return late.includes(x);
    if ((tab === 7) !== (x.kind === "Referral")) return false;
    const delta = (Date.parse(x.due) - Date.parse(date)) / 86400000;
    return (
      period === "All" ||
      (period === "Day"
        ? delta === 0
        : period === "Week"
          ? delta >= 0 && delta < 7
          : x.due.slice(0, 7) === date.slice(0, 7))
    );
  });
  const v = pop?.row,
    card = pop?.card;
  async function print(kind: string, id: string) {
    try {
      await clinicApi("/output/" + kind, { id }, hospital);
      window.print();
    } catch (e) {
      err(message(e));
    }
  }
  const list =
    tab === 1
      ? patients.filter((r) => !!r.checked_in_at)
      : tab === 3
        ? patients
            .filter((r) => r.state === "called" || !!r.consultation_id)
            .sort(
              (a, b) =>
                Number(b.state === "called") - Number(a.state === "called"),
            )
        : tab === 5
          ? patients.filter((r) => r.ckd || r.assessment_id)
          : patients;
  const selectedRow =
    profileId === undefined &&
    tab === 3 &&
    list.length === 1 &&
    (list[0].state === "called" || (d.monitor && !!list[0].consultation_id))
      ? list[0]
      : list.find((r) => r.id === profileId);
  const order = params.get("order");
  if (visit && order && d.doctor)
    return (
      <main className="mx-auto w-full max-w-5xl">
        <ClinicOrderEntry
          key={JSON.stringify([visit, order, params.get("patient")])}
          id={visit}
          patientId={params.get("patient") ?? ""}
          kind={order}
        >
          {(clinic) => <Workspace clinic={clinic} />}
        </ClinicOrderEntry>
      </main>
    );
  const clinicHeader = (
    <div className="cl-head">
      <div>
        <small className="cl-eyebrow">{tr("OUTPATIENT CARE")}</small>
        <h1>{tr("Clinic management")}</h1>
      </div>
      <div className="cl-line">
        <button onClick={reload} disabled={loading}>
          <RefreshCw size={16} />
          {loading ? tr("Updating…") : tr("Refresh")}
        </button>
        {d.book && (
          <>
            <button onClick={() => open({ name: "Register clinic patient" })}>
              <UserPlus size={17} />
              {tr("Register patient")}
            </button>
            <button
              className="primary"
              onClick={() => open({ name: "New appointment" })}
            >
              <CalendarPlus size={17} />
              {tr("New appointment")}
            </button>
          </>
        )}
      </div>
    </div>
  );
  return (
    <main className="cl">
      {!visit && (
        <>
          {clinicHeader}
          <div className="cl-filters">
            <label>
              {tr("Hospital")}
              <select
                value={d.hospital}
                disabled={d.hospitals.length <= 1}
                onChange={(e) => {
                  setHospital(e.target.value);
                  setDirectory(undefined);
                  setBoard(undefined);
                  setClinic("");
                  who("");
                  switchTab(0);
                }}
              >
                <Options list={d.hospitals} />
              </select>
            </label>
            <label>
              {tr("Clinic")}
              <select
                value={cid}
                onChange={(e) => {
                  setBoard(undefined);
                  setClinic(e.target.value);
                  setPage(0);
                  who("");
                  select("");
                }}
              >
                <option value="">{tr("All assigned clinics")}</option>
                <Options list={d.clinics} />
              </select>
            </label>
            <label>
              {tr("Doctor")}
              <select value={doc} onChange={(e) => who(e.target.value)}>
                <option value="">{tr("All doctors")}</option>
                <Options list={docs} />
              </select>
            </label>
            <label>
              {tr("Session date")}
              <input
                type="date"
                value={date}
                onChange={(e) => {
                  if (e.target.value) {
                    setDate(e.target.value);
                    setBoard(undefined);
                  }
                }}
              />
            </label>
          </div>
          <nav aria-label={tr("Clinic sections")}>
            {tabs.map((name, i) => {
              const Icon = icons[i];
              return !clinical && i === 5 ? null : (
                <button
                  key={name}
                  aria-current={tab === i ? "page" : undefined}
                  onClick={() => switchTab(i)}
                >
                  <Icon size={16} />
                  {tr(i === 9 && !d.admin ? "Sessions" : name)}
                </button>
              );
            })}
          </nav>
        </>
      )}
      {!pop && error && (
        <p role="alert">
          {tr(error)} <button onClick={reload}>{tr("Retry")}</button>
        </p>
      )}
      {notice && <small role="status">{tr(notice)}</small>}
      {visit ? (
        <ClinicVisit
          key={visit}
          restore={(row) => {
            setClinic(row.clinic_id);
            setDate(
              new Intl.DateTimeFormat("sv-SE", {
                timeZone: "Asia/Colombo",
              }).format(new Date(row.scheduled_at)),
            );
          }}
          d={d}
          id={visit}
          rows={rows}
          go={go}
          run={run}
          reload={reload}
        />
      ) : (
        <fieldset disabled={busy || loading}>
          {tab === 0 && (
            <>
              <div className="cl-metrics">
                {kpis.map(([name, count, t, f]) => (
                  <button key={name} onClick={() => switchTab(t, f)}>
                    <span>{tr(name)}</span>
                    <b>{count}</b>
                    <ChevronRight size={15} />
                  </button>
                ))}
              </div>
              <div className="cl-split">
                <section className="cl-box">
                  <div className="cl-head">
                    <h2>{tr("Session capacity")}</h2>
                    <button onClick={() => switchTab(9)}>
                      {tr("View clinics")} <ChevronRight size={14} />
                    </button>
                  </div>
                  <div className="cl-capacity">
                    {b.capacity.map((s) => (
                      <article key={s.id}>
                        <div className="cl-head">
                          <b>
                            {d.clinics.find((k) => k.id === s.clinic_id)?.name}
                          </b>
                          <span>
                            {s.used} / {s.capacity} {tr("booked")}
                          </span>
                        </div>
                        <progress value={s.used} max={s.capacity} />
                        <small>
                          {s.starts.slice(0, 5)} – {s.ends.slice(0, 5)} ·{" "}
                          {s.minutes} {tr("min slots")}
                        </small>
                      </article>
                    ))}
                  </div>
                  {!b.capacity.length && (
                    <div className="cl-empty">
                      <Clock />
                      <b>{tr("No sessions scheduled")}</b>
                      {d.admin && (
                        <button onClick={() => open({ name: "Create clinic" })}>
                          {tr("Set up clinic")}
                        </button>
                      )}
                    </div>
                  )}
                </section>
                <section className="cl-box">
                  <h2>{tr("Needs attention")}</h2>
                  {clinical && (
                    <button
                      className="cl-choice"
                      onClick={() => switchTab(5, "ckd")}
                    >
                      {tr("CKD assessments awaiting review")}{" "}
                      <b>{rows.filter((x) => matches(x, "ckd")).length}</b>
                    </button>
                  )}
                  <button
                    className="cl-choice"
                    onClick={() => switchTab(6, "overdue")}
                  >
                    {tr("Overdue tasks")} <b>{late.length}</b>
                  </button>
                  <button className="cl-choice" onClick={() => switchTab(7)}>
                    {tr("Open referrals")}{" "}
                    <b>
                      {
                        tasks.filter((x) => x.kind === "Referral" && pending(x))
                          .length
                      }
                    </b>
                  </button>
                  <button
                    className="cl-choice"
                    onClick={() => switchTab(2, "no_show")}
                  >
                    {tr("Missed appointments")}{" "}
                    <b>{rows.filter((x) => x.state === "no_show").length}</b>
                  </button>
                </section>
              </div>
            </>
          )}
          {[0, 1, 2, 3, 5].includes(tab) && (
            <section className="cl-box">
              <div className="cl-head">
                <h2>
                  {tab === 0 ? tr("Session activity") : tr(tabs[tab])} ·{" "}
                  {list.length}
                </h2>
                <div className="cl-line">
                  <input
                    type="search"
                    placeholder={tr("Patient, token or clinic")}
                    value={term}
                    onChange={(e) => search(e.target.value)}
                  />
                  {filter && (
                    <button onClick={() => select("")}>{tr(filter)} ×</button>
                  )}
                  {d.manage && date === today() && (
                    <button
                      className="primary"
                      disabled={
                        !!doc || !rows.some((r) => r.state === "waiting")
                      }
                      onClick={() =>
                        run(
                          "/next" + (cid ? "?clinic=" + cid : ""),
                          {},
                          (result) => afterCall(result.id),
                        )
                      }
                    >
                      {tr("Call next")}
                    </button>
                  )}
                </div>
              </div>
              {selectedRow && (
                <div ref={profileAnchor} className="cl-profile-anchor">
                  {patientPanel(selectedRow)}
                </div>
              )}
              {table(tab === 0 ? list.slice(0, 6) : list)}
              {tab === 0 && list.length > 6 && (
                <button onClick={() => switchTab(2)}>
                  {tr("View all visits")}
                </button>
              )}
            </section>
          )}
          {tab === 4 && (
            <section className="cl-box">
              <div className="cl-head">
                <h2>{tr("Patient register")}</h2>
                <div className="cl-line">
                  <button disabled={!page} onClick={() => setPage(page - 1)}>
                    {tr("Previous")}
                  </button>
                  {page + 1}
                  <button
                    disabled={(b.register[0]?.total ?? 0) <= (page + 1) * 50}
                    onClick={() => setPage(page + 1)}
                  >
                    {tr("Next")}
                  </button>
                </div>
              </div>
              {!b.register.length && (
                <p>{tr("No enrolments in this scope.")}</p>
              )}
              {b.register.map((r) => (
                <article key={r.id} className="cl-head">
                  <div>
                    <b>
                      CL-{r.number} · {r.full_name}
                    </b>
                    <small>
                      {r.patient_no} · {r.clinic_name}
                    </small>
                  </div>
                  <div className="cl-line">
                    <button
                      onClick={() => open({ name: "Clinic card", card: r })}
                    >
                      {tr("Clinic card")}
                    </button>
                    {d.book && (
                      <button
                        onClick={() =>
                          open({
                            name: "New appointment",
                            person: asPatient(r),
                            c: d.clinics.find((x) => x.id === r.clinic_id),
                          })
                        }
                      >
                        {tr("Book")}
                      </button>
                    )}
                  </div>
                </article>
              ))}
            </section>
          )}
          {[6, 7].includes(tab) && (
            <section className="cl-box">
              <div className="cl-head">
                <h2>{filter ? tr("Overdue tasks") : tr(tabs[tab])}</h2>
                <div className="cl-line">
                  {filter ? (
                    <button onClick={() => select("")}>
                      {tr("Clear overdue filter")}
                    </button>
                  ) : (
                    ["All", "Day", "Week", "Month"].map((x) => (
                      <button
                        key={x}
                        className={period === x ? "chosen" : ""}
                        onClick={() => range(x)}
                      >
                        {tr(x)}
                      </button>
                    ))
                  )}
                </div>
              </div>
              {["Month", "Week"].includes(period) && !filter && (
                <div className="cl-week">
                  {Array.from(
                    {
                      length:
                        period === "Week"
                          ? 7
                          : new Date(
                              Date.UTC(
                                Number(date.slice(0, 4)),
                                Number(date.slice(5, 7)),
                                0,
                              ),
                            ).getUTCDate(),
                    },
                    (_, i) => {
                      const day = new Date(
                        Date.parse(
                          period === "Month" ? date.slice(0, 8) + "01" : date,
                        ) +
                          i * 86400000,
                      )
                        .toISOString()
                        .slice(0, 10);
                      return (
                        <button
                          key={day}
                          className={day === date ? "chosen" : ""}
                          onClick={() => {
                            setDate(day);
                            range("Day");
                          }}
                        >
                          <span>
                            {tr(days[(new Date(day).getUTCDay() + 6) % 7])}{" "}
                            {day.slice(-2)}
                          </span>
                          <b>
                            {filteredTasks.filter((t) => t.due === day).length}
                          </b>
                        </button>
                      );
                    },
                  )}
                </div>
              )}
              {!filteredTasks.length && <p>{tr("No matching tasks.")}</p>}
              {filteredTasks.map((t) => (
                <article className="cl-head" key={t.id}>
                  <div>
                    <b>
                      {t.due} · {tr(t.kind)} · {tr(t.state)}
                    </b>
                    <small>
                      {t.full_name ?? tr("External referral")} · {t.origin} →{" "}
                      {t.clinic_name} · {t.doctor}
                    </small>
                    {t.note && <p>{t.note}</p>}
                  </div>
                  <div className="cl-line">
                    {pending(t) && t.assigned_to === d.user && d.doctor && (
                      <>
                        {[
                          t.state === "Pending" ? "Accepted" : "Completed",
                          "Cancelled",
                        ].map((s) => (
                          <button
                            key={s}
                            onClick={() => run("/tasks/" + t.id + "/" + s, {})}
                          >
                            {s === "Accepted"
                              ? tr("Accept")
                              : s === "Completed"
                                ? tr("Complete")
                                : tr("Cancel")}
                          </button>
                        ))}
                      </>
                    )}
                    {t.patient_id && d.book && pending(t) && (
                      <button
                        onClick={() =>
                          open({
                            name: "New appointment",
                            person: {
                              id: t.patient_id!,
                              patient_no: t.patient_no!,
                              full_name: t.full_name!,
                            },
                            task: t,
                            c: d.clinics.find((k) => k.id === t.target_id),
                          })
                        }
                      >
                        {tr("Book")}
                      </button>
                    )}
                    {t.note && (
                      <button
                        onClick={() =>
                          open({ name: t.kind + " letter", task: t })
                        }
                      >
                        {tr("Print")}
                      </button>
                    )}
                  </div>
                </article>
              ))}
            </section>
          )}
          {tab === 8 && (
            <ClinicReports
              attendance={(b.attendance ?? []).filter(
                (a) => !doc || a.doctor_id === doc,
              )}
              rows={rows}
              tasks={tasks}
              date={date}
              d={d}
            />
          )}
          {tab === 9 && (
            <section className="cl-box">
              <div className="cl-head">
                <h2>{tr("Clinic directory")}</h2>
                {d.admin && (
                  <button
                    className="primary"
                    onClick={() => open({ name: "Create clinic" })}
                  >
                    {tr("Create clinic")}
                  </button>
                )}
              </div>
              {(filter ? active : clinics).map((x) => (
                <article key={x.id}>
                  <div className="cl-head">
                    <h3>
                      {x.name} · {x.code}
                    </h3>
                    <span className="cl-pill">
                      {x.active && x.enabled ? tr("Active") : tr("Inactive")}
                    </span>
                    {d.admin && (
                      <button
                        onClick={() => open({ name: "Edit clinic", c: x })}
                      >
                        {tr("Edit schedule")}
                      </button>
                    )}
                  </div>
                  <p>
                    {tr(x.category)} · {x.location} ·{" "}
                    {d.staff.find((k) => k.id === x.consultant_id)?.name}
                  </p>
                  <div className="cl-tags">
                    <SessionTimes sessions={x.sessions ?? []} />
                  </div>
                </article>
              ))}
            </section>
          )}
        </fieldset>
      )}
      {pop && (
        <Modal
          title={
            pop.task && pop.name.endsWith(" letter")
              ? tr(pop.task.kind) + " · " + tr("Letter")
              : tr(pop.name)
          }
          close={close}
        >
          {error && <p role="alert">{tr(error)}</p>}
          <fieldset disabled={busy}>
            {["Create clinic", "Edit clinic"].includes(pop.name) && (
              <Setup d={d} run={run} clinic={pop.c} close={close} />
            )}
            {[
              "New appointment",
              "Register clinic patient",
              "Reschedule",
            ].includes(pop.name) && (
              <Booking
                d={d}
                run={run}
                mode={pop.name}
                clinic={v?.clinic_id || pop.c?.id || cid}
                date={pop.task?.due || date}
                close={close}
                initialPatient={pop.person}
                replace={v}
                done={(day, key) => {
                  setClinic(key);
                  setDate(day);
                  who("");
                  switchTab(pop.name === "Register clinic patient" ? 4 : 2);
                }}
              />
            )}
            {pop.name === "Nursing assessment" && v && (
              <Vitals row={v} run={run} close={close} />
            )}
            {pop.name === "Appointment actions" && v && (
              <>
                {patientPanel(v, true)}
                <div className="cl-slip-only">
                  <h3>
                    {v.token} · {v.full_name}
                  </h3>
                  <p>
                    {v.patient_no} · {v.clinic_name} · {v.location}
                  </p>
                  <p>
                    {stamp(v.scheduled_at)} · {v.doctor} · {v.appointment_no}
                  </p>
                </div>
                <div className="cl-line">
                  <button onClick={() => print("slip", v.id)}>
                    <Printer size={16} />
                    {tr("Print slip")}
                  </button>
                  {openState(v) && d.book && (
                    <>
                      <button
                        onClick={() =>
                          run("/visits/" + v.id + "/remind", {}, close)
                        }
                      >
                        {tr("Send reminder")}
                      </button>
                      {d.edit && (
                        <button
                          onClick={() =>
                            open({
                              name: "Reschedule",
                              person: asPatient(v),
                              row: v,
                            })
                          }
                        >
                          {tr("Reschedule")}
                        </button>
                      )}
                    </>
                  )}
                  {busyState(v) && d.manage && v.state !== "paused" && (
                    <button
                      onClick={() =>
                        run("/visits/" + v.id + "/hold", {}, close)
                      }
                    >
                      {tr("Hold")}
                    </button>
                  )}
                  {busyState(v) && clinical && (
                    <select
                      aria-label={tr("Adjust priority")}
                      value={v.priority}
                      onChange={(e) =>
                        run(
                          "/visits/" + v.id + "/priority",
                          { priority: e.target.value },
                          close,
                        )
                      }
                    >
                      {["routine", "urgent", "stat", "critical"].map((x) => (
                        <option key={x} value={x}>
                          {tr(x)}
                        </option>
                      ))}
                    </select>
                  )}
                  {(busyState(v) || openState(v)) && d.manage && !d.nurse && (
                    <select
                      aria-label={tr("Transfer doctor")}
                      value=""
                      onChange={(e) =>
                        run(
                          "/visits/" + v.id + "/transfer",
                          { doctor: e.target.value },
                          close,
                        )
                      }
                    >
                      <option value="" disabled>
                        {tr("Transfer to doctor")}
                      </option>
                      <Options
                        list={docs.filter(
                          (x) =>
                            x.id !== v.doctor_id &&
                            d.clinics
                              .find((k) => k.id === v.clinic_id)
                              ?.staff.includes(x.id),
                        )}
                      />
                    </select>
                  )}
                  {(busyState(v) || openState(v)) &&
                    d.edit &&
                    ["missed", "cancel"].map((x) => (
                      <button
                        key={x}
                        onClick={() => {
                          if (
                            confirm(
                              tr(
                                x === "missed"
                                  ? "Mark missed"
                                  : "Cancel booking",
                              ) +
                                " · " +
                                v.token +
                                "?",
                            )
                          )
                            void run("/visits/" + v.id + "/" + x, {}, close);
                        }}
                      >
                        {x === "missed"
                          ? tr("Mark missed")
                          : tr("Cancel booking")}
                      </button>
                    ))}
                </div>
              </>
            )}
            {card && (
              <>
                <h2>
                  CL-{card.number} · {card.clinic_name}
                </h2>
                <p>
                  {card.full_name} · {card.patient_no}
                </p>
                <p>
                  {tr("Registered")} {stamp(card.registered_at)}
                </p>
                <button onClick={() => print("card", card.id)}>
                  {tr("Print card")}
                </button>
              </>
            )}
            {pop.task && !pop.person && (
              <>
                <h3>
                  {pop.task.full_name} · {pop.task.patient_no}
                </h3>
                <p>
                  {pop.task.origin} → {pop.task.clinic_name} · {pop.task.doctor}
                </p>
                <p>
                  {pop.task.due} · {pop.task.note}
                </p>
                <button onClick={() => print("letter", pop.task!.id)}>
                  {tr("Print letter")}
                </button>
              </>
            )}
          </fieldset>
        </Modal>
      )}
    </main>
  );
}
