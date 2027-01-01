import { useClinicText } from "../../i18n/clinicText";
import { useState, useEffect, useRef, type ReactNode } from "react";
import { X, Plus } from "lucide-react";
import {
  clinicApi,
  message,
  today,
  type Clinic,
  type Directory,
  type Item,
  type Patient,
  type Run,
  type Session,
  type Visit,
} from "../../services/clinicService";

export function Options({ list }: { list: Item[] }) {
  return (
    <>
      {list.map((k) => (
        <option key={k.id} value={k.id}>
          {k.name}
        </option>
      ))}
    </>
  );
}
export function Modal({
  title,
  close,
  children,
}: {
  title: string;
  close: () => void;
  children: ReactNode;
}) {
  const tr = useClinicText();

  const ref = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    const d = ref.current!;
    d.showModal();
    return () => d.close();
  }, []);
  return (
    <dialog
      className="cl-modal"
      aria-label={title}
      ref={ref}
      onCancel={(e) => {
        e.preventDefault();
        close();
      }}
    >
      <div className="cl-head">
        <h2>{title}</h2>
        <button onClick={close} aria-label={tr("Close")}>
          <X size={17} />
        </button>
      </div>
      {children}
    </dialog>
  );
}
export const days = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"];
const initial: Session = {
  weekday: 1,
  starts: "08:00",
  ends: "12:00",
  minutes: 15,
  capacity: 16,
};
type Props = { d: Directory; run: Run };
export function Setup({
  d,
  run,
  clinic: c,
  close,
}: Props & { clinic?: Clinic; close: () => void }) {
  const tr = useClinicText();

  const [sessions, set] = useState(c?.sessions ?? [initial]);
  const [category, setCategory] = useState("");
  const [date, change] = useState(today());
  const [reason, describe] = useState("");
  function modify(i: number, field: string, v: string) {
    set(
      sessions.map((s, j) =>
        j === i
          ? {
              ...s,
              [field]: ["starts", "ends"].includes(field) ? v : Number(v),
            }
          : s,
      ),
    );
  }
  return (
    <>
      <form
        className="cl-form"
        onSubmit={(e) => {
          e.preventDefault();
          const f = new FormData(e.currentTarget);
          void run(
            "/setup",
            {
              ...Object.fromEntries(f),
              id: c?.id,
              version: c?.version ?? 0,
              active: f.has("active"),
              ckd: f.has("ckd"),
              walkIn: f.has("walkIn"),
              staff: f.getAll("staff"),
              sessions,
            },
            close,
          );
        }}
      >
        <label>
          {tr("Clinic name")}
          <input required name="name" maxLength={120} defaultValue={c?.name} />
        </label>
        <label>
          {tr("Clinic code")}
          <input
            required
            name="code"
            pattern="[A-Z0-9\-]+"
            maxLength={15}
            placeholder="REN01"
            defaultValue={c?.code}
          />
        </label>
        <label>
          {tr("Category")}
          <select required name="category" defaultValue={c?.category_id ?? ""}>
            <option value="">{tr("Select category")}</option>
            <Options
              list={d.categories
                .filter((x) => x.enabled || x.id === c?.category_id)
                .map((x) => ({ ...x, name: tr(x.name) }))}
            />
          </select>
        </label>
        <label>
          {tr("Department")}
          <select
            required
            name="department"
            defaultValue={c?.department_id ?? ""}
          >
            <option value="">{tr("Select department")}</option>
            <Options list={d.departments} />
          </select>
        </label>
        <label>
          {tr("Building, floor and consultation room")}
          <input
            required
            name="location"
            maxLength={180}
            defaultValue={c?.location}
          />
        </label>
        <label>
          {tr("Token prefix")}
          <input
            name="prefix"
            required
            pattern="[A-Z0-9]+"
            maxLength={10}
            defaultValue={c?.prefix ?? "CL"}
          />
        </label>
        <label>
          {tr("Consultant")}
          <select
            required
            name="consultant"
            defaultValue={c?.consultant_id ?? ""}
          >
            <option value="">{tr("Choose doctor")}</option>
            <Options list={d.staff.filter((u) => u.role === "doctor")} />
          </select>
        </label>
        <label>
          {tr("Additional staff · use Ctrl to select several")}
          <select multiple name="staff" defaultValue={c?.staff ?? []}>
            {d.staff.map((u) => (
              <option key={u.id} value={u.id}>
                {u.name} · {tr(u.role)}
              </option>
            ))}
          </select>
        </label>
        <div className="cl-full cl-line">
          {[
            ["active", "Active", c?.active ?? true],
            ["walkIn", "Walk-ins", c?.walk_in],
            ["ckd", "CKD assessment", c?.ckd],
          ].map(([k, name, v]) => (
            <label key={String(k)}>
              <input type="checkbox" name={String(k)} defaultChecked={!!v} />
              {tr(String(name))}
            </label>
          ))}
        </div>
        <div className="cl-full">
          <div className="cl-head">
            <h3>{tr("Weekly sessions")}</h3>
            <button
              type="button"
              onClick={() =>
                set([
                  ...sessions,
                  { ...initial, weekday: (sessions.length % 7) + 1 },
                ])
              }
            >
              <Plus size={15} /> {tr("Session")}
            </button>
          </div>
          {sessions.map((s, i) => (
            <div className="cl-line" key={i}>
              <label>
                {tr("Day")}
                <select
                  value={s.weekday}
                  onChange={(e) => modify(i, "weekday", e.target.value)}
                >
                  {days.map((day, k) => (
                    <option key={day} value={k + 1}>
                      {tr(day)}
                    </option>
                  ))}
                </select>
              </label>
              {(["starts", "ends", "minutes", "capacity"] as const).map((k) => (
                <label key={k}>
                  {tr(k)}
                  <input
                    required
                    type={typeof s[k] === "number" ? "number" : "time"}
                    min={typeof s[k] === "number" ? 1 : undefined}
                    value={s[k]}
                    onChange={(e) => modify(i, k, e.target.value)}
                  />
                </label>
              ))}
              <button
                type="button"
                aria-label={tr("Remove session")}
                disabled={sessions.length === 1}
                onClick={() => set(sessions.filter((_, j) => j !== i))}
              >
                <X size={15} />
              </button>
            </div>
          ))}
        </div>
        <button className="primary cl-full">{tr("Save clinic")}</button>
      </form>
      {c && (
        <section>
          <h3>{tr("Closures and holidays")}</h3>
          <div className="cl-line">
            <input
              aria-label={tr("Closure date")}
              type="date"
              min={today()}
              value={date}
              onChange={(e) => change(e.target.value)}
            />
            <input
              placeholder={tr("Closure reason")}
              value={reason}
              onChange={(e) => describe(e.target.value)}
            />
            <button
              disabled={!reason.trim()}
              onClick={() =>
                run("/settings/close", { date, reason, id: c.id }, close)
              }
            >
              {tr("Close day")}
            </button>
          </div>
          {c.closures?.map((x) => (
            <p key={x.closed_on}>
              {x.closed_on} · {x.reason}{" "}
              <button
                onClick={() =>
                  run("/settings/open", { id: c.id, date: x.closed_on }, close)
                }
              >
                {tr("Reopen")}
              </button>
            </p>
          ))}
        </section>
      )}
      <details>
        <summary>{tr("Hospital categories")}</summary>
        <div className="cl-line">
          <input
            placeholder={tr("New category")}
            value={category}
            onChange={(e) => setCategory(e.target.value)}
          />
          <button
            disabled={!category.trim()}
            onClick={() =>
              run("/settings/category", { name: category }, () =>
                setCategory(""),
              )
            }
          >
            {tr("Add")}
          </button>
        </div>
        {d.categories.map((x) => (
          <label key={x.id}>
            <input
              type="checkbox"
              checked={x.enabled}
              onChange={() =>
                run("/settings/enable", { id: x.id, enabled: !x.enabled })
              }
            />
            {tr(x.name)}
          </label>
        ))}
      </details>
    </>
  );
}
function clock(t: number) {
  return [Math.floor(t / 60), t % 60]
    .map((x) => String(x).padStart(2, "0"))
    .join(":");
}
function mins(s: string) {
  return Number(s.slice(0, 2)) * 60 + Number(s.slice(3, 5));
}
export function SessionTimes({ sessions }: { sessions: Session[] }) {
  const tr = useClinicText();
  const first = sessions[0];
  const daily =
    sessions.length === 7 &&
    new Set(sessions.map((s) => s.weekday)).size === 7 &&
    sessions.every(
      (s) =>
        s.starts === first.starts &&
        s.ends === first.ends &&
        s.minutes === first.minutes,
    );
  return (daily ? [first] : sessions).map((s) => (
    <span key={s.id} className="cl-pill">
      {tr(daily ? "Every day" : days[s.weekday - 1])} {s.starts.slice(0, 5)} –{" "}
      {s.ends.slice(0, 5)} · {s.minutes} {tr("min slots")}
    </span>
  ));
}
export function Booking({
  d,
  run,
  mode,
  clinic,
  date,
  close,
  initialPatient,
  replace,
  done,
}: Props & {
  mode: string;
  clinic: string;
  date: string;
  close: () => void;
  initialPatient?: Patient;
  replace?: Visit;
  done: (date: string, cid: string) => void;
}) {
  const tr = useClinicText();

  const [patient, pick] = useState(initialPatient),
    [search, query] = useState(""),
    [results, set] = useState<Patient[]>(),
    [error, err] = useState("");
  const available = d.clinics.filter((x) => x.active && x.enabled);
  const [cid, choose] = useState(clinic),
    [day, setDay] = useState(date),
    c = available.find((x) => x.id === cid);
  const [type, setType] = useState(
    replace?.appointment_type ?? (initialPatient ? "Follow-up" : "New"),
  );
  useEffect(() => {
    set(undefined);
    if (search.trim().length < 2 || patient) return;
    const ac = new AbortController();
    const t = setTimeout(
      () =>
        clinicApi<Patient[]>("/search", { search }, d.hospital, ac.signal)
          .then((rows) => {
            if (!ac.signal.aborted) {
              set(rows);
              err("");
            }
          })
          .catch((e) => {
            if (!ac.signal.aborted) err(message(e));
          }),
      300,
    );
    return () => {
      clearTimeout(t);
      ac.abort();
    };
  }, [search, patient, d.hospital]);
  const closed = c?.closures?.find((x) => x.closed_on === day);
  const slots = closed
    ? []
    : (c?.sessions
        .filter((s) => s.weekday === (new Date(day).getUTCDay() || 7))
        .flatMap((s) =>
          Array.from(
            { length: Math.floor((mins(s.ends) - mins(s.starts)) / s.minutes) },
            (_, i) => clock(mins(s.starts) + i * s.minutes),
          ),
        ) ?? []);
  const enrol = mode === "Register clinic patient";
  return (
    <form
      className="cl-form"
      onSubmit={(e) => {
        e.preventDefault();
        if (!patient || !c) return;
        const f = Object.fromEntries(new FormData(e.currentTarget));
        void run(
          enrol ? "/enrol" : "/book",
          {
            ...f,
            clinic: cid,
            patient: patient.id,
            date: day,
            type,
            replace: replace?.id,
          },
          () => {
            done(day, cid);
            close();
          },
        );
      }}
    >
      <div className="cl-full">
        {patient ? (
          <div className="cl-head">
            <b>
              {patient.full_name} · {patient.patient_no}
            </b>
            {!replace && (
              <button type="button" onClick={() => pick(undefined)}>
                {tr("Change")}
              </button>
            )}
          </div>
        ) : (
          <>
            <label>
              {tr("Find existing patient")}
              <input
                placeholder={tr("Patient number, NIC, name or scan QR code")}
                autoComplete="off"
                value={search}
                onChange={(e) => query(e.target.value)}
                onKeyDown={(e) => {
                  if (e.key === "Enter") e.preventDefault();
                }}
              />
            </label>
            {error && <p role="alert">{tr(error)}</p>}
            {results?.map((x) => (
              <button
                className="cl-choice"
                type="button"
                key={x.id}
                onClick={() => pick(x)}
              >
                {x.full_name} · {x.patient_no} · {x.date_of_birth}
              </button>
            ))}
            {results?.length === 0 && (
              <p>
                {tr("No matches.")}{" "}
                <a href="/patients/register">{tr("Register in GovCare")}</a>
              </p>
            )}
          </>
        )}
      </div>
      <label className={enrol ? "cl-full" : undefined}>
        {tr("Available clinics")} ({available.length})
        <select
          required
          value={c?.id ?? ""}
          disabled={!!replace || !available.length}
          onChange={(e) => choose(e.target.value)}
        >
          <option value="">
            {tr(
              available.length
                ? "Select clinic"
                : "No active clinics available",
            )}
          </option>
          <Options list={available} />
        </select>
      </label>

      {!enrol && (
        <>
          <label>
            {tr("Doctor")}
            <select
              key={cid}
              name="doctor"
              disabled={!c}
              required
              defaultValue={replace?.doctor_id ?? c?.consultant_id}
            >
              {!c && <option value="">{tr("Select clinic")}</option>}
              <Options
                list={d.staff.filter(
                  (x) => x.role === "doctor" && c?.staff.includes(x.id),
                )}
              />
            </select>
          </label>
          <label>
            {tr("Visit type")}
            <select
              value={type}
              onChange={(e) => {
                setType(e.target.value);
                if (e.target.value === "Walk-in") setDay(today());
              }}
            >
              <option value="New">{tr("New")}</option>
              <option value="Follow-up">{tr("Follow-up")}</option>
              {c?.walk_in && <option value="Walk-in">{tr("Walk-in")}</option>}
            </select>
          </label>
          <label>
            {tr("Date")}
            <input
              required
              type="date"
              disabled={type === "Walk-in"}
              min={today()}
              value={day}
              onChange={(e) => setDay(e.target.value)}
            />
          </label>
          <label>
            {tr("Session slot · SLST")}
            <select
              name="time"
              required
              key={day + cid}
              disabled={!slots.length}
            >
              <option value="">
                {!c
                  ? tr("Select clinic")
                  : slots.length
                    ? tr("Choose time")
                    : closed
                      ? tr("Closed") + " · " + closed.reason
                      : tr("No session this day")}
              </option>
              {slots.map((x) => (
                <option key={x}>{x}</option>
              ))}
            </select>
          </label>
          <label>
            {tr("Visit reason")}
            <input name="reason" required maxLength={500} />
          </label>
        </>
      )}
      {c && (
        <div className="cl-full cl-tags" role="status">
          <strong>{c.location}</strong>
          {c.ckd && <span className="cl-pill">{tr("CKD assessment")}</span>}
          <SessionTimes sessions={c.sessions ?? []} />
        </div>
      )}
      <button
        className="primary cl-full"
        disabled={!patient || !c || (!enrol && !slots.length)}
      >
        {tr(mode)}
      </button>
    </form>
  );
}
