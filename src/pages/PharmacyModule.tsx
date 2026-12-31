import { useCallback, useEffect, useRef, useState } from "react";
import { useSearchParams } from "react-router-dom";
import {
  Activity,
  ArrowLeftRight,
  ArrowUpRight,
  Boxes,
  ChartColumn,
  CheckCheck,
  ChevronDown,
  ClipboardCheck,
  ClipboardList,
  Clock3,
  FileCheck2,
  FileText,
  History,
  Layers,
  LayoutDashboard,
  Maximize2,
  Minimize2,
  MoreHorizontal,
  PackageCheck,
  PackageMinus,
  PackagePlus,
  Pill,
  Plus,
  RefreshCw,
  ScanLine,
  Search,
  ShieldCheck,
  TriangleAlert,
  Undo2,
  type LucideIcon,
} from "lucide-react";
import { useAuthStore } from "../stores/authStore";
import { apiRequest } from "../services/apiClient";
import { useToast } from "../components/ui/toast-context";
import { Chip, Empty, Modal, useText } from "../components/pharmacy/Common";
import {
  day,
  errorText,
  match,
  pending,
  priority,
  root,
  scan,
  stockMatch,
  wait,
  type Go,
  type Workspace,
  type Fields,
} from "../components/pharmacy/model";
import { Queue } from "../components/pharmacy/Queue";
import { Inventory, Journal, StockDialog } from "../components/pharmacy/Inventory";
import "./pharmacy.css";

const links: [string, string, LucideIcon][] = [
  ["overview", "Overview", LayoutDashboard],
  ["queue", "Prescription queue", ClipboardList],
  ["verification", "Verification", ShieldCheck],
  ["dispensing", "Dispensing", PackageCheck],
  ["inventory", "Inventory", Boxes],
  ["movements", "Stock movements", ArrowLeftRight],
  ["returns", "Returns", Undo2],
  ["reports", "Reports", ChartColumn],
];
const today = () => day(new Date().toISOString());
export function PharmacyModule() {
  const user = useAuthStore((s) => s.profile);
  return (
    <Desk
      key={[user?.id, user?.hospitalId, user?.departmentId, user?.role, user?.permissions?.join()].join(":")}
      role={user?.role ?? ""}
    />
  );
}
function Desk({ role }: { role: string }) {
  const [params, setParams] = useSearchParams();
  const t = useText(),
    { showToast } = useToast();
  const [data, setData] = useState<Workspace>();
  const [error, setError] = useState(""),
    [busy, setBusy] = useState(false),
    [last, setLast] = useState<Date>();
  const [full, setFull] = useState(false),
    [dialog, setDialog] = useState("");
  const [range, setRange] = useState<Fields>({ start: today(), end: today() });
  const [selected, setSelected] = useState(""),
    [query, setQuery] = useState("");
  const [drafts, setDrafts] = useState<Fields>({});
  const [nonce, setNonce] = useState(0),
    [navigation, setNavigation] = useState(0);
  const container = useRef<HTMLDivElement>(null);
  const access = data?.access;
  const fallback = role === "inventory_officer" ? "inventory" : role.endsWith("admin") ? "overview" : "queue";
  const requested = params.get("tab") || fallback;
  const allowed = links.filter(
    ([key]) =>
      !access ||
      key === "overview" ||
      (key === "reports"
        ? access.reports
        : ["movements", "inventory", "returns"].includes(key)
          ? access.inventory
          : key === "verification"
            ? access.verify
            : key === "dispensing"
              ? access.dispense
              : access.queue),
  );
  const tab = allowed.some(([k]) => k === requested) ? requested : fallback;
  const filter = params.get("filter") || "";
  const [contentKey, setContentKey] = useState("");
  const nextKey = [tab, range.start, range.end].join("|");
  const go: Go = (next, f = "", id = "") => {
    setNavigation((k) => k + 1);
    if (next !== tab) container.current?.scrollIntoView({ block: "start" });
    setParams({ tab: next, ...(f ? { filter: f } : {}) });
    setSelected(id);
    setQuery("");
    setDialog("");
    container.current?.querySelectorAll("details.rx-menu[open]").forEach((el) => el.removeAttribute("open"));
  };
  const refresh = useCallback(() => setNonce((n) => n + 1), []);
  useEffect(() => {
    let disposed = false,
      loading = false;
    const abort = new AbortController();
    async function sync() {
      if (loading) return;
      loading = true;
      setBusy(true);
      try {
        const info = await apiRequest<Workspace>(root + "workspace?" + new URLSearchParams({ tab, ...range }), {
          signal: abort.signal,
        });
        if (!disposed) {
          setContentKey(nextKey);
          setData(info);
          setError("");
          setLast(new Date());
        }
      } catch (e) {
        if (!disposed) setError(errorText(e));
      } finally {
        loading = false;
        if (!disposed) setBusy(false);
      }
    }
    void sync();
    const interval = window.setInterval(() => {
      if (!document.hidden) void sync();
    }, 12000);
    return () => {
      disposed = true;
      abort.abort();
      clearInterval(interval);
    };
  }, [tab, range, nonce]);
  useEffect(() => {
    const close = (e: KeyboardEvent) => {
      if (e.key === "Escape" && !document.querySelector("dialog[open]")) setFull(false);
    };
    const hide = (e: Event) =>
      container.current?.querySelectorAll("details.rx-menu[open]").forEach((el) => {
        if (!el.contains(e.target as Node)) el.removeAttribute("open");
      });
    document.addEventListener("keydown", close);
    document.addEventListener("click", hide);
    return () => {
      document.removeEventListener("keydown", close);
      document.removeEventListener("click", hide);
    };
  }, []);
  const jump = (key: string) => {
    if (key === "scan" || key === "receive") {
      container.current?.querySelectorAll("details.rx-menu[open]").forEach((el) => el.removeAttribute("open"));
      setDialog(key);
      return;
    }
    if (key === "find") {
      go("queue");
      requestAnimationFrame(() => document.getElementById("rx-search")?.focus());
      return;
    }
    if (key === "reports") {
      setRange({ start: today(), end: today() });
      go("reports");
      return;
    }
    if (key === "labels") {
      go("queue", "receipts");
      return;
    }
    go(key);
  };
  const actions: [string, string, LucideIcon, boolean | undefined][] = [
    ["scan", "Scan prescription", ScanLine, access?.queue],
    ["find", "Find patient", Search, access?.queue],
    ["verification", "Verify", ShieldCheck, access?.verify],
    ["dispensing", "Dispense", PackageCheck, access?.dispense],
    ["inventory", "Check stock", Boxes, access?.inventory],
    ["receive", "Receive stock", PackagePlus, access?.manage],
    ["returns", "Medicine returns", Undo2, access?.inventory],
    ["labels", "Print labels", FileText, access?.download && access?.queue],
    ["reports", "Daily reports", ChartColumn, access?.reports],
  ];
  const buttons = actions
    .filter((a) => a[3])
    .map(([key, label, Icon]) => (
      <button key={key} onClick={() => jump(key)}>
        <Icon />
        {t(label)}
      </button>
    ));
  const count = data?.items.filter(pending).length;
  const ready = data && !error;
  return (
    <div className={"rx-desk" + (full ? " rx-full" : "")} ref={container}>
      <header className="rx-line rx-header">
        <div className="rx-brand">
          <Pill />
        </div>
        <div>
          <h1>{t("Pharmacy Management")}</h1>
          <p>{t("Prescription verification, dispensing and inventory control")}</p>
        </div>
        <div className="rx-line push">
          <div className="rx-live">
            <strong className={error ? "danger" : "good"}>
              <Activity />
              {t(error ? "Data unavailable" : last ? "Connected" : "Connecting")}
            </strong>
            <small>
              {last ? t("Updated") + " " + last.toLocaleTimeString("en-GB", { timeZone: "Asia/Colombo" }) : "—"}
            </small>
          </div>
          <button onClick={refresh} disabled={busy} title={t("Refresh")} aria-label={t("Refresh")}>
            <RefreshCw />
          </button>
          <button
            title={t("Full screen")}
            aria-label={t("Full screen")}
            aria-pressed={full}
            onClick={() => setFull(!full)}
          >
            {full ? <Minimize2 /> : <Maximize2 />}
          </button>
          {ready && (
            <details className="rx-menu">
              <summary className="rx-primary">
                <Plus />
                {t("Quick actions")}
                <ChevronDown />
              </summary>
              <div>{buttons}</div>
            </details>
          )}
        </div>
      </header>
      {data && (
        <div className="rx-location">
          <span>{data.hospital}</span>
          {data.location && <> / {data.location}</>}
        </div>
      )}
      {data && (
        <select
          className="rx-mobile-nav"
          aria-label={t("Pharmacy Management")}
          value={tab}
          onChange={(e) => go(e.target.value)}
        >
          {allowed.map(([k, label]) => (
            <option value={k} key={k}>
              {t(label)}
              {k === "queue" && count ? " · " + count : ""}
            </option>
          ))}
        </select>
      )}
      {data && (
        <nav className="rx-line rx-tabs" aria-label={t("Pharmacy Management")}>
          {allowed.map(([key, label, Icon]) => (
            <button key={key} onClick={() => go(key)} aria-current={tab === key ? "page" : undefined}>
              <Icon />
              {t(label)}
              {key === "queue" && ready && !!count && <b>{count}</b>}
            </button>
          ))}
          {ready && (
            <details className="rx-menu">
              <summary>
                <MoreHorizontal />
                {t("More")}
              </summary>
              <div>
                {access?.queue && (
                  <button onClick={() => go("queue", "clarification_requested")}>
                    <FileCheck2 />
                    {t("Clarifications")}
                  </button>
                )}
                {access?.inventory && (
                  <button onClick={() => go("inventory", "near")}>
                    <Clock3 />
                    {t("Near expiry")}
                  </button>
                )}
                {access?.queue && (
                  <button onClick={() => go("queue", "receipts")}>
                    <History />
                    {t("Receipt history")}
                  </button>
                )}
              </div>
            </details>
          )}
        </nav>
      )}
      {error ? (
        <div className="rx-panel rx-error" role="alert">
          <TriangleAlert />
          <h2>{t("Data unavailable")}</h2>
          <p>{error}</p>
          <button
            onClick={() => {
              go(fallback);
              refresh();
            }}
          >
            {t("Reset view")}
          </button>{" "}
          <button className="rx-primary" onClick={refresh}>
            {t("Retry")}
          </button>
        </div>
      ) : !data || (contentKey !== nextKey && ["reports", "movements", "returns"].includes(tab)) ? (
        <div aria-busy="true" aria-label={t("Loading")} className="rx-skeleton" />
      ) : (
        <>
          {(tab === "overview" || tab === "queue") && (
            <div className={"rx-summary" + (selected ? " rx-hide-mobile" : "")}>
              <Summary data={data} go={go} />
            </div>
          )}
          {tab === "overview" && (
            <>
              <section className="rx-line rx-shortcuts">{buttons}</section>
              <Overview data={data} go={go} />
            </>
          )}
          {["queue", "verification", "dispensing"].includes(tab) && (
            <Queue
              key={tab + filter + navigation}
              {...{
                data,
                go,
                tab,
                filter,
                query,
                setQuery,
                selected,
                setSelected,
                drafts,
                setDrafts,
                refresh,
                nonce,
              }}
            />
          )}
          {tab === "inventory" && (
            <Inventory key={filter + navigation} data={data} filter={filter} go={go} refresh={refresh} />
          )}
          {["reports", "movements", "returns"].includes(tab) && (
            <Journal key={tab} {...{ data, tab, range, setRange, go, busy }} />
          )}
          {dialog === "receive" && (
            <StockDialog data={data} op="receive" close={() => setDialog("")} refresh={refresh} />
          )}
          {dialog === "scan" && (
            <Modal title={t("Scan prescription")} close={() => setDialog("")}>
              <form
                onSubmit={(e) => {
                  e.preventDefault();
                  const code = scan(String(new FormData(e.currentTarget).get("code")));
                  const item = data.items.find((r) => r.prescription_no.toLowerCase() === code.toLowerCase());
                  if (!item) {
                    showToast(t("No matching prescription"), "warning");
                    return;
                  }
                  go("queue", "", item.id);
                  setQuery(code);
                }}
              >
                <label>
                  {t("Prescription number or scanner input")}
                  <input autoFocus required name="code" autoComplete="off" />
                </label>
                <button className="rx-primary">{t("Open prescription")}</button>
              </form>
            </Modal>
          )}
        </>
      )}
    </div>
  );
}

function Summary({ data, go }: { data: Workspace; go: Go }) {
  const t = useText();
  const { access, items, stock, today } = data;
  const cards: [string, string, LucideIcon, string][] = [
    ["pending", "Pending verification", Clock3, "warn"],
    ["verified", "Verified", ClipboardCheck, "info"],
    ["ready", "Ready to dispense", PackageCheck, "good"],
    ["partially_dispensed", "Partially dispensed", Layers, "warn"],
    ["today", "Dispensed today", CheckCheck, "good"],
    ["low", "Low stock", PackageMinus, "danger"],
  ];
  const alerts = [
    ["urgent", "Urgent prescriptions"],
    ["allergies", "Recorded allergies"],
    ["short", "Insufficient or unconfirmed stock"],
    ["clarification_requested", "Clarifications"],
    ["delayed", "Waiting 60+ minutes"],
    ["partially_dispensed", "Partially dispensed"],
    ["out", "Out of stock"],
    ["expired", "Expired batches"],
    ["near", "Expiry within 30 days"],
    ["unknown", "Missing expiry"],
  ];
  const count = (f: string, inv: boolean) =>
    inv ? stock.filter((s) => stockMatch(s, f, today)).length : items.filter((r) => match(r, f, today)).length;
  const active = alerts
    .map(([f, label]) => {
      const inv = ["out", "expired", "near", "unknown"].includes(f);
      const n = count(f, inv);
      return n ? (
        <button key={f} onClick={() => go(inv ? "inventory" : "queue", f)}>
          {t(label)} <b>{n}</b>
          <ArrowUpRight />
        </button>
      ) : null;
    })
    .filter(Boolean);
  return (
    <>
      {access.queue && (
        <div className="rx-kpis">
          {cards
            .filter(([f]) => f !== "low" || access.inventory)
            .map(([f, label, Icon, tone]) => (
              <button key={f} onClick={() => go(f === "low" ? "inventory" : "queue", f)}>
                <span className={"rx-icon " + tone}>
                  <Icon />
                </span>
                <span>
                  {t(label)}
                  <strong>{count(f, f === "low")}</strong>
                </span>
              </button>
            ))}
        </div>
      )}
      {active.length > 0 && (
        <details className="rx-alerts">
          <summary>
            <TriangleAlert />
            {t("Requires attention")}
            <b>{active.length}</b>
            <span className="push">{t("View alerts")}</span>
            <ChevronDown />
          </summary>
          <div className="rx-line">{active}</div>
        </details>
      )}
    </>
  );
}
function Overview({ data, go }: { data: Workspace; go: Go }) {
  const t = useText();
  const next = data.items
    .filter(pending)
    .sort((a, b) => priority(b) - priority(a) || a.queued_at.localeCompare(b.queued_at))
    .slice(0, 5);
  return (
    <div className="rx-overview">
      {data.access.queue && (
        <section className="rx-panel">
          <div className="rx-line">
            <h2>{t("Awaiting review")}</h2>
            <button className="push" onClick={() => go("queue")}>
              {t("View queue")}
              <ArrowUpRight />
            </button>
          </div>
          {next.map((r) => (
            <button className="rx-entry" key={r.id} onClick={() => go("queue", "", r.id)}>
              <span>
                <strong>{r.patient_name}</strong>
                <small>
                  {r.prescription_no} · {r.doctor_name}
                </small>
              </span>
              <Chip value={r.priority} />
              <span>{wait(r.queued_at)}</span>
              <ArrowUpRight />
            </button>
          ))}
          {!next.length && <Empty text="No prescriptions are waiting for verification." />}
        </section>
      )}
      {data.access.inventory && (
        <section className="rx-panel">
          <div className="rx-line">
            <h2>{t("Inventory overview")}</h2>
            <button className="push" onClick={() => go("inventory")}>
              {t("Inventory")}
              <ArrowUpRight />
            </button>
          </div>
          {["available", "low", "out", "near", "expired"].map((f) => {
            const n = data.stock.filter((s) => stockMatch(s, f, data.today)).length;
            return (
              <button key={f} className="rx-entry" onClick={() => go("inventory", f)}>
                <Chip value={f} />
                <progress aria-label={t(f)} max={data.stock.length || 1} value={n} />
                <strong>{n}</strong>
              </button>
            );
          })}
        </section>
      )}
    </div>
  );
}
