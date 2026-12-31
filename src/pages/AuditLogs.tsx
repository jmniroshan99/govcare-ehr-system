import { useQuery } from "@tanstack/react-query";
import {
  Activity,
  AlertTriangle,
  ArrowUpRight,
  ChevronRight,
  ClipboardList,
  Download,
  History,
  Pause,
  Play,
  RefreshCw,
  ShieldCheck,
  X,
} from "lucide-react";
import { useEffect, useRef, useState, type FormEvent } from "react";
import { Button } from "../components/ui/button";
import { Input } from "../components/ui/input";
import { Select } from "../components/ui/select";
import { PageHeader } from "../components/ui/page-header";
import { Td, Th } from "../components/ui/table";
import { authorizationContextKey } from "../lib/accessControl";
import { canAccessPath } from "../lib/roleAccess";
import { apiDownload, apiRequest } from "../services/apiClient";
import { useAuthStore } from "../stores/authStore";

type Filters = Record<string, string>;
type Row = Record<string, unknown> & {
  id: string;
  risk?: number;
  status?: string;
  action?: string;
  module?: string;
};
type Group = { dimension: string; label: string; value: number };
type Data = {
  items?: Row[];
  more?: boolean;
  asOf?: string;
  canExport?: boolean;
  canReview?: boolean;
  canAssign?: boolean;
  events?: Record<string, number>;
  tasks?: Record<string, number>;
  sessions?: Record<string, number>;
  groups?: Group[];
  completions?: Group[];
};
type Go = (view: string, filters?: Filters) => void;
const root = "/api/audit-logs";
const zone = "Asia/Colombo";
const day = (ago = 0) => new Intl.DateTimeFormat("sv-SE", { timeZone: zone }).format(Date.now() - ago * 86400000);
const today = () => ({ from: day(), to: day() });
const tabs: Filters = {
  overview: "Overview",
  events: "Activity logs",
  tasks: "Task monitor",
  staff: "Staff activity",
  timeline: "Workflow timeline",
  alerts: "Security alerts",
  sessions: "Login sessions",
  reports: "Reports",
};
const risks = ["Normal", "Information", "Requires attention", "High priority", "Critical"];
const tones = [
  "bg-emerald-100 text-emerald-900",
  "bg-blue-100 text-blue-900",
  "bg-yellow-100 text-yellow-900",
  "bg-orange-100 text-orange-900",
  "bg-red-100 text-red-900",
];
const panel = "rounded-2xl border border-border bg-surface p-4 shadow-sm";
const labelClass = "grid min-w-0 gap-1 text-xs font-semibold text-muted-foreground";
const chip = "rounded-full border border-border px-3 py-1.5 text-xs font-semibold hover:bg-muted focus-ring";
function show(v: unknown) {
  if (v == null || v === "") return "—";
  if (typeof v === "boolean") return v ? "Yes" : "No";
  if (typeof v === "object") return JSON.stringify(v);
  if (typeof v === "string" && /^\d{4}-\d\d-\d\dT/.test(v))
    return new Date(v).toLocaleString("en-GB", { timeZone: zone, dateStyle: "medium", timeStyle: "medium" });
  return String(v).replaceAll("_", " ");
}
function Risk({ row }: { row: Row }) {
  if (row.risk == null) return null;
  return (
    <span className={"inline-flex rounded-full px-2 py-1 text-xs font-bold " + tones[row.risk]}>
      {risks[row.risk]}
    </span>
  );
}
function title(row: Row) {
  return (
    [row.module, row.action]
      .filter(Boolean)
      .map((v) => show(v).toLowerCase())
      .join(" · ") || show(row.staff || row.role)
  );
}
function Overview({ data, go, f }: { data: Data; go: Go; f: Filters }) {
  if (!data.events || !data.tasks) return <p>Overview unavailable.</p>;
  const e = data.events,
    t = data.tasks,
    s = data.sessions;
  const scope = { hospital: f.hospital || "", department: f.department || "" };
  const metrics: [string, number, string, Filters, boolean?][] = [
    [f.from === day() && f.to === day() ? "Activities today" : "Activities", e.total, "events", f],
    ["Failed operations", e.failed, "events", { ...f, status: "failed" }, true],
    ["Access denied", e.denied, "events", { ...f, status: "denied" }, true],
    ["High or critical", e.high, "alerts", { ...f, high: "true" }, true],
    ["Needs review", e.attention, "alerts", { ...f, open: "true" }, true],
    [
      "Tasks completed",
      data.completions?.reduce((n, x) => n + x.value, 0) ?? 0,
      "tasks",
      { ...f, time: "completion", status: "completed" },
    ],
    ["Pending now", t.pending, "tasks", { ...scope, status: "pending" }],
    ["Overdue now", t.overdue, "tasks", { ...scope, bucket: "overdue" }, true],
    ["Task exceptions", t.attention, "tasks", { ...scope, bucket: "attention" }, true],
  ];
  if (s)
    metrics.push(
      ["Active users", s.users, "sessions", { ...scope, status: "active" }],
      ["Active sessions", s.sessions, "sessions", { ...scope, status: "active" }],
    );
  const charts: Filters = {
    hour: "Activity by hour",
    department: "Departments",
    role: "Access roles",
    hospital: "Hospitals",
    status: "Operation outcomes",
    incidents: "Security incidents by day",
    completion: "Completed tasks by day",
  };
  return (
    <>
      <div className="grid grid-cols-2 gap-3 md:grid-cols-3 xl:grid-cols-4">
        {metrics.map(([name, value, view, filters, warn]) => (
          <button
            key={name}
            onClick={() => go(view, filters)}
            className={panel + " group text-left hover:border-accent focus-ring"}
          >
            <div className="flex items-center justify-between gap-1 text-sm font-semibold text-muted-foreground">
              {name}
              <ArrowUpRight size={16} />
            </div>
            <div
              className={
                "mt-2 text-3xl font-bold tabular-nums " + (warn && value ? "text-danger" : "text-foreground")
              }
            >
              {value.toLocaleString()}
            </div>
          </button>
        ))}
      </div>
      <p className="text-xs text-muted-foreground">
        Open work and active sessions show the current snapshot. Activity and completions use the selected dates.
        All times are in Colombo.
      </p>
      <div className="grid gap-4 lg:grid-cols-2">
        {Object.entries(charts).map(([key, name]) => {
          const points =
            key === "completion" ? data.completions || [] : (data.groups ?? []).filter((g) => g.dimension === key);
          if (key === "hour" || key === "incidents")
            points.sort((a, b) => String(a.label).localeCompare(String(b.label), "en", { numeric: true }));
          const max = Math.max(1, ...points.map((g) => g.value));
          return (
            <section key={key} className={panel}>
              <h3 className="mb-3 font-bold">{name}</h3>
              <div className="max-h-60 overflow-auto">
                {!points.length && <p className="text-sm text-muted-foreground">No matching records.</p>}
                {points.map((g) => (
                  <button
                    key={g.label}
                    className="grid w-full grid-cols-[35%_1fr_15%] items-center gap-2 rounded-lg p-2 text-left text-xs hover:bg-muted focus-ring"
                    onClick={() =>
                      key === "completion"
                        ? go("tasks", { ...scope, time: key, status: "completed", from: g.label, to: g.label })
                        : key === "incidents"
                          ? go("alerts", { ...scope, from: g.label, to: g.label })
                          : go("events", { ...f, [key]: String(g.label), match: "exact" })
                    }
                  >
                    <span className="truncate" title={String(g.label)}>
                      {key === "hour" ? String(g.label).padStart(2, "0") + ":00" : show(g.label)}
                    </span>
                    <span className="h-2 rounded-full bg-muted">
                      <span
                        className={
                          "block h-2 rounded-full " + (key === "incidents" ? "bg-orange-500" : "bg-primary")
                        }
                        style={{ width: (g.value / max) * 100 + "%" }}
                      />
                    </span>
                    <strong className="text-right tabular-nums">{g.value}</strong>
                  </button>
                ))}
              </div>
            </section>
          );
        })}
      </div>
    </>
  );
}

function Reports({ go, login, details }: { go: Go; login: boolean; details: boolean }) {
  const reports: [string, string, Filters][] = [
    ["Daily activity summary", "events", { ...today(), summary: "daily" }],
    ["Staff activity", "staff", {}],
    ["Department activity", "events", { sort: "department" }],
    ["Hospital comparison", "events", { sort: "hospital" }],
    ["Task completion and delays", "tasks", { sort: "due_at" }],
    ["Pending and overdue work", "tasks", { bucket: "open", sort: "due_at", dir: "asc" }],
    ["Security incidents", "alerts", {}],
    ["Role and permission changes", "events", { category: "permissions" }],
    ["Document access and exports", "events", { category: "documents" }],
  ];
  if (details) reports.push(["Patient record history", "timeline", { category: "patients" }]);
  if (login) reports.push(["Login and session history", "sessions", {}]);
  return (
    <section className={panel}>
      <h2 className="text-lg font-bold">Reports</h2>
      <p className="mb-4 text-sm text-muted-foreground">
        Choose a view, refine the filters and download the matching records where permitted.
      </p>
      <div className="grid gap-3 md:grid-cols-2">
        {reports.map(([name, v, filters]) => (
          <button
            className="flex items-center justify-between rounded-xl border border-border p-4 text-left font-semibold hover:bg-muted"
            key={name}
            onClick={() => go(v, filters)}
          >
            {name}
            <ChevronRight size={16} />
          </button>
        ))}
      </div>
    </section>
  );
}

const taskStates = ["in progress", "requires review", "escalated", "failed", "completed"];
const reviewStates = ["acknowledged", "assigned", "investigating", "escalated", "resolved"];
function Drawer({
  row,
  close,
  go,
  refresh,
  data,
  view,
  details,
}: {
  row: Row;
  close: () => void;
  go: Go;
  refresh: () => void;
  data: Data;
  view: string;
  details: boolean;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const [owner, setOwner] = useState("");
  const task = view === "tasks",
    review = !!data.canReview && !task && (row.risk ?? 0) >= 2;
  const history = useQuery({
    queryKey: ["incident", row.id],
    enabled: review,
    gcTime: 0,
    retry: false,
    queryFn: () => apiRequest<{ history: Row[]; evidence: Row[] }>(root + "/alerts/" + row.id),
  });
  useEffect(() => {
    const d = ref.current;
    d?.showModal();
    return () => d?.close();
  }, []);
  async function change(state: string) {
    setBusy(true);
    try {
      await apiRequest(root + (task ? "/tasks/" : "/alerts/") + row.id, {
        method: task ? "PATCH" : "POST",
        body: JSON.stringify({
          state,
          kind: task ? row.kind : undefined,
          assignee: state === "assigned" ? owner : undefined,
        }),
      });
      close();
      refresh();
    } catch (e) {
      setError(e instanceof Error ? e.message : "Request failed.");
    } finally {
      setBusy(false);
    }
  }
  const previous = (row.previous || {}) as Filters,
    updated = (row.updated || {}) as Filters;
  const fields = [...new Set([...Object.keys(previous), ...Object.keys(updated)])];
  const links = ["staff_id", "session", "record", "patient", "encounter", "correlation", "hospital", "department"];
  return (
    <dialog
      ref={ref}
      onCancel={close}
      aria-label="Activity details"
      className="fixed inset-y-0 left-auto right-0 m-0 h-dvh max-h-dvh w-full max-w-xl overflow-auto border-l border-border bg-surface p-5 text-foreground shadow-xl backdrop:bg-black/40"
    >
      <div className="mb-4 flex items-center justify-between gap-2">
        <h2 className="text-lg font-bold capitalize">{title(row)}</h2>
        <Button variant="outline" aria-label="Close" onClick={close}>
          <X size={17} />
        </Button>
      </div>
      <Risk row={row} />
      {row.reason != null && (
        <p className="my-3 rounded-xl border border-warning-border bg-warning-surface p-3 text-sm">
          {show(row.reason)}. Check the related activity and confirm the operational context with the responsible
          team before escalating.
        </p>
      )}
      {task && row.status !== "completed" && ((row.kind === "followup" && !!row.mine) || !!row.can_ack) && (
        <Button disabled={busy} onClick={() => void change("completed")}>
          {row.kind === "ack" ? "Acknowledge receipt" : "Confirm follow-up completed"}
        </Button>
      )}
      {task && row.kind === "assigned" && !!row.mine && row.status !== "completed" && (
        <div className="my-3 flex flex-wrap gap-2">
          {taskStates
            .filter((x) => x !== row.status)
            .map((state) => (
              <button key={state} className={chip} disabled={busy} onClick={() => void change(state)}>
                Mark {state}
              </button>
            ))}
        </div>
      )}
      {review && (
        <section className="my-4 space-y-3">
          <h3 className="font-bold">Investigation</h3>
          <Input
            aria-label="Reviewer ID"
            placeholder="Reviewer staff UUID for assignment"
            value={owner}
            onChange={(e) => setOwner(e.target.value)}
          />
          <div className="flex flex-wrap gap-2">
            {reviewStates.map((state, i) => (
              <button
                className={chip}
                disabled={busy || (state === "assigned" && !owner)}
                key={state}
                onClick={() => void change(state)}
              >
                {["Acknowledge", "Assign", "Investigate", "Escalate", "Resolve"][i]}
              </button>
            ))}
          </div>
          {history.isError && <p role="alert">Unable to load investigation history.</p>}
          {history.data?.history.map((x, i) => (
            <p key={i} className="break-words text-xs">
              {show(x.created_at)} · {show(x.state)} · {show(x.reviewer)}{" "}
              {x.assigned_to ? " → " + show(x.assigned_to) : ""}
            </p>
          ))}
          <details>
            <summary className="cursor-pointer text-sm font-bold">Supporting activity</summary>
            {history.data?.evidence.map((x) => (
              <p className="py-1 text-xs" key={x.id}>
                {show(x.created_at)} · {title(x)} · {show(x.status)}
              </p>
            ))}
          </details>
        </section>
      )}
      {error && (
        <p role="alert" className="text-danger">
          {error}
        </p>
      )}
      {fields.length > 0 && (
        <section className="my-3 rounded-lg border border-border p-3 text-sm">
          <div className="grid grid-cols-3 font-bold">
            <span>Field</span>
            <span>Previous</span>
            <span>Updated</span>
          </div>
          {fields.map((k) => (
            <div className="grid grid-cols-3 gap-2 break-all py-1" key={k}>
              <span>{show(k)}</span>
              <span>{show(previous[k])}</span>
              <span>{show(updated[k])}</span>
            </div>
          ))}
        </section>
      )}
      {task && details && (
        <Button className="my-3" onClick={() => go("timeline", { record: row.id })}>
          Task timeline
        </Button>
      )}
      <dl>
        {Object.entries(row)
          .filter(([k, v]) => v != null && !["previous", "updated", "mine", "risk"].includes(k))
          .map(([k, v]) => (
            <div key={k} className="grid grid-cols-[33%_1fr] gap-2 border-b border-border py-2.5 text-sm">
              <dt className="font-semibold capitalize text-muted-foreground">{show(k)}</dt>
              <dd className="break-words">
                {details && links.includes(k) ? (
                  <button
                    className="text-left underline"
                    title="Follow in timeline"
                    onClick={() => go("timeline", { [k]: String(v), match: "exact" })}
                  >
                    {show(v)}
                  </button>
                ) : (
                  show(v)
                )}
              </dd>
            </div>
          ))}
      </dl>
    </dialog>
  );
}

function Assign({ refresh }: { refresh: () => void }) {
  const [message, setMessage] = useState("");
  const [name, setName] = useState("");
  const [results, setResults] = useState<Row[]>([]);
  useEffect(() => {
    const abort = new AbortController();
    const timer = setTimeout(() => {
      if (name.length < 2) {
        setResults([]);
        return;
      }
      apiRequest<{ items: Row[] }>(root + "/assignees?q=" + encodeURIComponent(name), { signal: abort.signal })
        .then((r) => setResults(r.items))
        .catch(() => {
          if (!abort.signal.aborted) setMessage("Staff lookup failed.");
        });
    }, 300);
    return () => {
      clearTimeout(timer);
      abort.abort();
    };
  }, [name]);
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = event.currentTarget,
      fields = new FormData(form);
    try {
      await apiRequest(root + "/tasks", {
        method: "POST",
        body: JSON.stringify({
          assignee: fields.get("owner"),
          workflow: fields.get("workflow"),
          priority: fields.get("priority"),
          ward: fields.get("ward") || null,
          due: fields.get("due") ? fields.get("due") + ":00+05:30" : null,
        }),
      });
      setMessage("Task assigned.");
      form.reset();
      refresh();
    } catch (e) {
      setMessage(e instanceof Error ? e.message : "Request failed.");
    }
  }
  return (
    <details className={panel}>
      <summary className="cursor-pointer font-semibold">Assign a task</summary>
      <form className="mt-3 grid items-end gap-3 sm:grid-cols-2 lg:grid-cols-3" onSubmit={submit}>
        <label className={labelClass}>
          Find staff
          <Input value={name} placeholder="Name or employee number" onChange={(e) => setName(e.target.value)} />
        </label>
        <label className={labelClass}>
          Assign to
          <Select required name="owner" defaultValue="">
            <option value="">Select staff</option>
            {results.map((x) => (
              <option key={x.id} value={x.id}>
                {show(x.staff)} · {show(x.role)} · {show(x.hospital)} · {show(x.employee_no)}
              </option>
            ))}
          </Select>
        </label>
        <label className={labelClass}>
          Work type
          <Select name="workflow">
            {[
              "nursing care",
              "document acknowledgement",
              "follow up",
              "discharge",
              "stock review",
              "administration",
              "technical review",
            ].map((v) => (
              <option key={v}>{v}</option>
            ))}
          </Select>
        </label>
        <label className={labelClass}>
          Priority
          <Select name="priority">
            {["routine", "urgent", "stat", "critical"].map((v) => (
              <option key={v}>{v}</option>
            ))}
          </Select>
        </label>
        <label className={labelClass}>
          Ward UUID (optional)
          <Input name="ward" />
        </label>
        <label className={labelClass}>
          Due in Colombo (optional)
          <Input name="due" type="datetime-local" />
        </label>
        <Button type="submit">Assign</Button>
      </form>
      <p role="status">{message}</p>
    </details>
  );
}

function TimelineEntry({ row, prior, select }: { row: Row; prior?: Row; select: (r: Row) => void }) {
  const interval = prior
    ? Math.round((Date.parse(String(row.created_at)) - Date.parse(String(prior.created_at))) / 60000)
    : 0;
  return (
    <li className="ml-2 border-l-2 border-border pl-4">
      {interval > 0 && (
        <p className="px-3 text-xs text-muted-foreground">
          {interval.toLocaleString()} min since previous visible event
        </p>
      )}
      <button onClick={() => select(row)} className="w-full rounded-xl p-3 text-left hover:bg-muted">
        <span className="text-xs text-muted-foreground">
          {show(row.created_at)} · {show(row.staff || row.role)}
        </span>
        <div className="my-1 font-bold capitalize">{title(row)}</div>
        <Risk row={row} />{" "}
        <span className="text-sm">
          {show(row.status)} · {show(row.department || row.hospital)}
        </span>
        {row.reason != null && <p className="text-sm text-warning">{show(row.reason)}</p>}
      </button>
    </li>
  );
}

function Records({
  view,
  rows,
  select,
  sort,
  f,
}: {
  view: string;
  rows: Row[];
  select: (r: Row) => void;
  sort: (s: string) => void;
  f: Filters;
}) {
  if (!rows.length) return <p className={panel}>No matching records in your authorized scope.</p>;
  if (view === "timeline")
    return (
      <ol className={panel}>
        {rows.map((r, i) => (
          <TimelineEntry key={r.id} row={r} prior={rows[i - 1]} select={select} />
        ))}
      </ol>
    );
  const tasks = view === "tasks",
    sessions = view === "sessions";
  const columns: Filters = {
    created_at: "Time",
    role: "Staff / role",
    hospital: "Location",
    ...(sessions ? { session: "Session" } : { action: tasks ? "Task" : "Activity" }),
    status: "Status",
    ...(sessions ? { ip: "IP address" } : tasks ? { due_at: "Deadline" } : { risk: "Risk" }),
  };
  return (
    <div className="max-h-[65vh] overflow-auto rounded-xl border border-border bg-surface">
      <table className="gov-table w-full min-w-[820px] border-separate border-spacing-0 text-left text-sm">
        <thead>
          <tr>
            {Object.entries(columns).map(([k, name]) => (
              <Th key={k}>
                {["session", "ip"].includes(k) ? (
                  name
                ) : (
                  <button onClick={() => sort(k)}>
                    {name} {f.sort === k ? (f.dir === "asc" ? "↑" : "↓") : "↕"}
                  </button>
                )}
              </Th>
            ))}
            <Th>Details</Th>
          </tr>
        </thead>
        <tbody>
          {rows.map((r) => (
            <tr key={String(r.kind) + r.id} className="cursor-pointer hover:bg-muted" onClick={() => select(r)}>
              <Td>{show(r.created_at)}</Td>
              <Td>
                <strong>{show(r.staff || (r.unassigned ? "Unassigned" : r.role))}</strong>
                {!!r.staff && <div className="text-xs text-muted-foreground">{show(r.role)}</div>}
              </Td>
              <Td>
                {show(r.hospital)}
                <div className="text-xs text-muted-foreground">{show(r.department)}</div>
              </Td>
              <Td>
                <span className="font-semibold capitalize">{sessions ? show(r.session) : title(r)}</span>
                <div className="text-xs text-muted-foreground">
                  {show(
                    sessions
                      ? r.device
                      : tasks
                        ? r.next_action
                        : r.reason || r.failure || r.record || r.entity_type,
                  )}
                </div>
              </Td>
              <Td className="capitalize">
                {show(r.status)}
                {tasks && !!r.overdue && <p className="font-semibold text-danger">Overdue</p>}
                {view === "alerts" && <p className="font-semibold">{show(r.review)}</p>}
              </Td>
              <Td>
                {sessions ? (
                  show(r.ip)
                ) : tasks ? (
                  <>
                    {show(r.due_at)}
                    <div className="text-xs">{show(r.priority)}</div>
                  </>
                ) : (
                  <Risk row={r} />
                )}
              </Td>
              <Td>
                <button className={chip} aria-label={"Open " + title(r)}>
                  <ChevronRight size={15} />
                </button>
              </Td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

export function Monitor({ personal = false, initial = "overview" }: { personal?: boolean; initial?: string }) {
  const profile = useAuthStore((s) => s.profile);
  const auth = authorizationContextKey(profile);
  const login = !personal && canAccessPath(profile, "/admin/login-activity");
  const details = !personal && ["super_admin", "hospital_admin"].includes(profile?.role || "");
  const [view, setView] = useState(initial);
  const [filters, setFilters] = useState<Filters>(initial === "overview" ? today() : {});
  const [page, setPage] = useState(0);
  const [live, setLive] = useState(false);
  const [selected, setSelected] = useState<Row | null>(null);
  const [notice, setNotice] = useState("");
  const [term, setTerm] = useState("");
  const [saved, setSaved] = useState<Record<string, Filters>>({});
  const [busy, setBusy] = useState(false);
  const overview = view === "overview",
    tasks = view === "tasks",
    sessions = view === "sessions",
    reports = view === "reports";
  const menu = personal ? { events: "My activity", tasks: "My tasks" } : tabs;
  const [snapshot, setSnapshot] = useState("");
  const search = new URLSearchParams({
    ...filters,
    view,
    page: String(page),
    ...(page && snapshot ? { asOf: snapshot } : {}),
  }).toString();
  const invalid = filters.from && filters.to && filters.from > filters.to;
  const query = useQuery({
    queryKey: ["audit", auth, personal, search],
    gcTime: 0,
    retry: false,
    queryFn: ({ signal }) =>
      apiRequest<Data>(root + (personal ? "/mine" : overview ? "/overview" : "") + "?" + search, { signal }),
    enabled: !reports && !invalid,
    refetchInterval: live && !selected && !page ? 30000 : false,
    refetchOnWindowFocus: false,
  });
  const data = query.data;
  function change(key: string, value: string) {
    setPage(0);
    setFilters((old) => {
      const n = { ...old };
      if (value) n[key] = value;
      else delete n[key];
      return n;
    });
  }
  useEffect(() => {
    if (term === (filters.q || "")) return;
    const timer = setTimeout(() => change("q", term), 300);
    return () => clearTimeout(timer);
  }, [term, filters.q]);
  const go: Go = (v, f = {}) => {
    setSelected(null);
    setView(v);
    setFilters(f);
    setTerm(f.q || "");
    setPage(0);
    setNotice("");
  };
  async function download(format: string) {
    setBusy(true);
    setNotice("");
    try {
      const file = await apiDownload(
        root +
          "/export?" +
          new URLSearchParams({ ...filters, view, format, ...(data?.asOf ? { asOf: data.asOf } : {}) }),
      );
      const link = document.createElement("a");
      link.href = URL.createObjectURL(file.blob);
      link.download = file.filename;
      link.click();
      setTimeout(() => URL.revokeObjectURL(link.href), 30000);
    } catch (e) {
      setNotice(e instanceof Error ? e.message : "Request failed.");
    } finally {
      setBusy(false);
    }
  }
  const fields = [
    "hospital",
    "department",
    ...(!overview
      ? [
          "after",
          "before",
          "role",
          ...(!personal && profile?.role !== "quality_officer" ? ["staff", "staff_id"] : []),
          "status",
          ...(!sessions ? ["ward", "module", "action", "risk"] : []),
          ...(!tasks && login ? ["session", "ip"] : []),
          ...(!tasks && !sessions && details ? ["patient", "record", "encounter", "correlation"] : []),
          ...(view === "alerts" ? ["review"] : []),
        ]
      : []),
  ];
  const quick: [string, string, Filters][] = [
    ["Today", "events", today()],
    ["My activity", "events", { mine: "true" }],
    ["Pending work", "tasks", { status: "pending" }],
    ["Overdue", "tasks", { bucket: "overdue" }],
    ["Failed operations", "events", { status: "failed" }],
    ["Suspicious activity", "alerts", { high: "true" }],
    ["Permission changes", "events", { category: "permissions" }],
    ["Recent exports", "events", { category: "exports", from: day(6), to: day() }],
  ];
  const controls = (
    <div className="flex flex-wrap items-center gap-2">
      {query.dataUpdatedAt > 0 && (
        <span className="text-xs text-muted-foreground">
          Updated {new Date(query.dataUpdatedAt).toLocaleTimeString("en-GB", { timeZone: zone })}
        </span>
      )}
      <Button variant="outline" onClick={() => setLive(!live)}>
        {live ? <Pause size={15} /> : <Play size={15} />}
        {live ? "Pause" : "Live · 30s"}
      </Button>
      <Button variant="outline" disabled={query.isFetching} onClick={() => void query.refetch()}>
        <RefreshCw size={15} />
        Refresh
      </Button>
    </div>
  );
  return (
    <div className="min-w-0 space-y-4 text-foreground">
      {!personal && (
        <PageHeader
          eyebrow="Governance"
          title="Activity & audit center"
          icon={<ShieldCheck size={17} />}
          description="Monitor work, investigate exceptions and trace changes across your authorized scope."
          actions={!reports && controls}
        />
      )}
      <div className="flex flex-wrap items-center justify-between gap-2">
        <nav
          className="flex max-w-full gap-1 overflow-x-auto rounded-xl border border-border bg-surface p-1"
          aria-label="Monitoring views"
        >
          {Object.entries(menu)
            .filter(([k]) => k !== "sessions" || login)
            .map(([v, name]) => (
              <button
                key={v}
                aria-current={view === v ? "page" : undefined}
                onClick={() => go(v, v === "overview" ? today() : {})}
                className={
                  "flex shrink-0 items-center gap-2 rounded-lg px-3 py-2.5 text-sm font-semibold " +
                  (v === view ? "bg-primary text-primary-foreground" : "hover:bg-muted")
                }
              >
                {v === "events" ? (
                  <Activity size={16} />
                ) : v === "tasks" ? (
                  <ClipboardList size={16} />
                ) : v === "alerts" ? (
                  <AlertTriangle size={16} />
                ) : v === "timeline" ? (
                  <History size={16} />
                ) : null}
                {name}
              </button>
            ))}
        </nav>
        {personal && controls}
      </div>
      {reports ? (
        <Reports go={go} login={login} details={details} />
      ) : (
        <>
          <section className={panel + " space-y-3"}>
            <div className="flex flex-wrap items-end gap-2">
              {!overview && (
                <label className={labelClass + " min-w-44 flex-1"}>
                  Search visible records
                  <Input
                    type="search"
                    placeholder="Search by reference, role or activity"
                    value={term}
                    onChange={(e) => setTerm(e.target.value)}
                  />
                </label>
              )}
              <label className={labelClass}>
                {filters.time === "completion" ? "Completed" : "Date range"}
                <Select
                  value={
                    ["Today", "Yesterday", "Last 7 days", "Last 30 days"].find(
                      (_, i) => filters.from === day([0, 1, 6, 29][i]) && filters.to === day(i === 1 ? 1 : 0),
                    ) || (!filters.from && !filters.to ? "All dates" : "Custom")
                  }
                  onChange={(e) => {
                    const i = e.target.selectedIndex;
                    const n = { ...filters };
                    delete n.from;
                    delete n.to;
                    go(view, i === 0 ? n : { ...n, from: day([0, 0, 1, 6, 29, 2][i]), to: day(i === 2 ? 1 : 0) });
                  }}
                >
                  {["All dates", "Today", "Yesterday", "Last 7 days", "Last 30 days", "Custom"].map((v) => (
                    <option key={v}>{v}</option>
                  ))}
                </Select>
              </label>
              {["from", "to"].map((k) => (
                <label key={k} className={labelClass + " capitalize"}>
                  {k}
                  <Input type="date" value={filters[k] || ""} onChange={(e) => change(k, e.target.value)} />
                </label>
              ))}
              <Button variant="outline" onClick={() => go(view, overview ? today() : {})}>
                Clear filters
              </Button>
            </div>
            <details>
              <summary className="cursor-pointer text-sm font-semibold">More filters</summary>
              <div className="mt-3 grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
                {fields.map((k) => (
                  <label className={labelClass + " capitalize"} key={k}>
                    {show(k)}
                    {k === "risk" ? (
                      <Select value={filters.risk ?? ""} onChange={(e) => change(k, e.target.value)}>
                        <option value="">Any</option>
                        {risks.map((v, i) => (
                          <option key={v} value={i}>
                            {v}
                          </option>
                        ))}
                      </Select>
                    ) : (
                      <Input
                        type={["after", "before"].includes(k) ? "time" : "text"}
                        value={filters[k] || ""}
                        onChange={(e) => change(k, e.target.value)}
                        placeholder={
                          ["record", "patient", "encounter", "correlation", "staff_id"].includes(k) ? "UUID" : "Any"
                        }
                      />
                    )}
                  </label>
                ))}
              </div>
              <div className="mt-3 flex flex-wrap gap-2">
                <Button
                  variant="outline"
                  onClick={() => {
                    const key = "Filter " + (Object.keys(saved).length + 1);
                    setSaved({ ...saved, [key]: { ...filters, view } });
                  }}
                >
                  Save for this visit
                </Button>
                {Object.entries(saved).map(([name, { view: v, ...f }]) => (
                  <button className={chip} key={name} onClick={() => go(v, f)}>
                    {name} · {menu[v]}
                  </button>
                ))}
              </div>
            </details>
            <div className="flex flex-wrap gap-2">
              {Object.entries(filters)
                .filter(([k]) => !["from", "to", "q"].includes(k))
                .map(([k, v]) => (
                  <button className={chip + " break-all"} key={k} onClick={() => change(k, "")}>
                    {show(k)} · {show(v)} ×
                  </button>
                ))}
            </div>
            {!personal && !tasks && (
              <div className="flex flex-wrap gap-2">
                {quick.map(([n, v, f]) => (
                  <button key={n} className={chip} onClick={() => go(v, f)}>
                    {n}
                  </button>
                ))}
              </div>
            )}
            {tasks && (
              <div className="flex flex-wrap gap-2">
                {[
                  "All authorized tasks",
                  "My tasks",
                  "Unassigned",
                  "Pending",
                  "In progress",
                  "Completed",
                  "Overdue",
                  "Failed",
                  "Escalated",
                  "Requires review",
                ].map((name, i) => {
                  const v = name.toLowerCase();
                  return (
                    <button
                      key={name}
                      className={chip}
                      onClick={() =>
                        go(
                          "tasks",
                          i === 0
                            ? {}
                            : i === 1
                              ? { mine: "true" }
                              : [2, 6, 8].includes(i)
                                ? { bucket: v }
                                : { status: v },
                        )
                      }
                    >
                      {name}
                    </button>
                  );
                })}
              </div>
            )}
          </section>
          {invalid ? (
            <p role="alert">Start date must precede or match the end date.</p>
          ) : query.isError ? (
            <p role="alert" className={panel + " text-danger"}>
              {query.error.message}
            </p>
          ) : !data ? (
            <p role="status" className={panel}>
              Loading monitoring data…
            </p>
          ) : overview ? (
            <Overview data={data} go={go} f={filters} />
          ) : (
            <>
              {tasks && data.canAssign && <Assign refresh={() => void query.refetch()} />}
              <div className="flex flex-wrap items-center justify-between gap-2">
                <h2 className="font-bold">{menu[view]} · Colombo time</h2>
                {data.canExport && (
                  <div className="flex flex-wrap gap-2">
                    {["pdf", "xlsx", "csv"].map((x) => (
                      <Button variant="outline" key={x} disabled={busy} onClick={() => void download(x)}>
                        <Download size={15} />
                        {x === "xlsx" ? "Excel" : x.toUpperCase()}
                      </Button>
                    ))}
                  </div>
                )}
              </div>
              {filters.summary === "daily" && (
                <p className="text-sm text-muted-foreground">
                  Exports group the matching events below by day, hospital, department, role and outcome.
                </p>
              )}
              {view === "alerts" && (
                <p className="text-sm text-muted-foreground">
                  Alerts flag activity for review. Confirm context before drawing conclusions.
                </p>
              )}
              {notice && (
                <p role="alert" className="text-danger">
                  {notice}
                </p>
              )}
              <Records
                rows={data.items || []}
                view={view}
                f={filters}
                select={setSelected}
                sort={(key) =>
                  go(view, {
                    ...filters,
                    sort: key,
                    dir: filters.sort === key && filters.dir === "asc" ? "desc" : "asc",
                  })
                }
              />
              <div className="flex items-center justify-end gap-3 text-sm">
                <Button variant="outline" disabled={!page} onClick={() => setPage(page - 1)}>
                  Previous
                </Button>
                Page {page + 1}
                <Button
                  variant="outline"
                  disabled={!data.more}
                  onClick={() => {
                    setSnapshot(data.asOf || "");
                    setPage(page + 1);
                  }}
                >
                  Next
                </Button>
              </div>
              {selected && (
                <Drawer
                  row={selected}
                  data={data}
                  go={go}
                  view={view}
                  details={details}
                  refresh={() => void query.refetch()}
                  close={() => setSelected(null)}
                />
              )}
            </>
          )}
        </>
      )}
    </div>
  );
}

export default function AuditLogs() {
  const profile = useAuthStore((s) => s.profile);
  return <Monitor key={authorizationContextKey(profile)} />;
}
