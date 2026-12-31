import { useEffect, useMemo, useRef, useState, type Dispatch, type SetStateAction } from "react";
import {
  ArrowLeft,
  ArrowUpDown,
  ChevronRight,
  ClipboardList,
  Filter,
  Search,
  TriangleAlert,
} from "lucide-react";
import { Chip, Empty, Pages, useText } from "./Common";
import {
  day,
  errorText,
  loadRx,
  match,
  open,
  pageRows,
  priority,
  scan,
  stamp,
  wait,
  type Fields,
  type Go,
  type Row,
  type Rx,
  type Workspace,
} from "./model";
import { Review } from "./Review";
type Props = {
  data: Workspace;
  go: Go;
  tab: string;
  filter: string;
  query: string;
  setQuery: (v: string) => void;
  selected: string;
  setSelected: (v: string) => void;
  drafts: Fields;
  setDrafts: Dispatch<SetStateAction<Fields>>;
  refresh: () => void;
  nonce: number;
};
export function Queue({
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
}: Props) {
  const t = useText();
  const [fields, setFields] = useState<Fields>({ status: filter });
  const [sort, setSort] = useState("priority"),
    [page, setPage] = useState(1);
  const [rx, setRx] = useState<Rx>(),
    [failure, setFailure] = useState(""),
    [changed, setChanged] = useState(false);
  const previous = useRef("");

  const mode = tab === "verification" ? "pending" : tab === "dispensing" ? "issue" : "";
  const list = useMemo(() => {
    const term = scan(query).toLowerCase();
    return data.items
      .filter(
        (r) =>
          match(r, mode, data.today) &&
          match(r, fields.status, data.today) &&
          (!term ||
            [r.prescription_no, r.patient_name, r.patient_no, r.doctor_name, r.token_no, r.admission_no]
              .join(" ")
              .toLowerCase()
              .includes(term)) &&
          (!fields.from || day(r.queued_at) >= fields.from) &&
          (!fields.to || day(r.queued_at) <= fields.to) &&
          (["ward", "department", "doctor_name"] as const).every((k) => !fields[k] || r[k] === fields[k]),
      )
      .sort((a, b) =>
        sort === "newest"
          ? b.queued_at.localeCompare(a.queued_at)
          : sort === "oldest"
            ? a.queued_at.localeCompare(b.queued_at)
            : Number(open(b)) - Number(open(a)) ||
              priority(b) - priority(a) ||
              a.queued_at.localeCompare(b.queued_at),
      );
  }, [data, query, fields, sort, mode]);
  const current = list.find((r) => r.id === selected);
  const revision = current?.revision;

  const { current: currentPage, pages, rows } = pageRows(list, page);
  useEffect(() => {
    if (!current) {
      setRx(undefined);
      setChanged(false);
      setFailure("");
      previous.current = "";
      if (selected) setSelected("");
      return;
    }
    const key = current.id + ":" + revision;
    if (previous.current && previous.current.startsWith(current.id + ":") && previous.current !== key)
      setChanged(true);
    if (!previous.current.startsWith(current.id + ":")) setChanged(false);
    previous.current = key;
    const abort = new AbortController();
    setFailure("");
    loadRx(current.id, abort.signal)
      .then((detail) => {
        if (abort.signal.aborted) return;
        if (detail.revision !== revision) {
          refresh();
          return;
        }
        setRx(detail);
        if (window.matchMedia("(max-width:920px)").matches)
          requestAnimationFrame(() => document.querySelector(".rx-review")?.scrollIntoView({ block: "start" }));
      })
      .catch((e) => {
        if (!abort.signal.aborted) setFailure(errorText(e));
      });
    return () => abort.abort();
  }, [selected, revision, nonce]);
  function change(key: string, val: string) {
    setFields((f) => ({ ...f, [key]: val }));
    setPage(1);
  }
  function reset() {
    setQuery("");
    setFields({ status: "" });
    setPage(1);
    if (filter) go(tab);
  }
  function edit(value: string) {
    setDrafts((d) => ({ ...d, [selected]: value }));
  }
  const statuses =
    mode === "pending"
      ? ["pending"]
      : mode === "issue"
        ? ["ready", "verified", "partially_dispensed"]
        : [
            "pending",
            "verified",
            "ready",
            "partially_dispensed",
            "dispensed",
            "rejected",
            "clarification_requested",
            "cancelled",
            "today",
            "receipts",
            "short",
            "urgent",
            "delayed",
            "allergies",
          ];
  const filtered = query || Object.values(fields).some(Boolean);
  return (
    <div className={"rx-split" + (current ? " has-selection" : "")}>
      <section className="rx-panel rx-queue">
        <div className="rx-line">
          <ClipboardList />
          <h2>{t("Prescription queue")}</h2>
          <b>{list.length}</b>
          <button className="push" onClick={reset}>
            {t("Clear filters")}
          </button>
        </div>
        <div className="rx-line">
          <label className="rx-search">
            <Search />
            <input
              aria-label={t("Search prescriptions")}
              placeholder={t("Search prescription, patient, doctor or token")}
              id="rx-search"
              value={query}
              onChange={(e) => {
                setQuery(e.target.value);
                setPage(1);
              }}
            />
          </label>
          <details className="rx-menu">
            <summary>
              <ArrowUpDown />
              {t(sort)}
            </summary>
            <div>
              {["priority", "oldest", "newest"].map((k) => (
                <button
                  key={k}
                  onClick={(e) => {
                    setSort(k);
                    setPage(1);
                    e.currentTarget.closest("details")!.open = false;
                  }}
                >
                  {t(k)}
                </button>
              ))}
            </div>
          </details>
        </div>
        <div className="rx-line rx-filter">
          <select
            aria-label={t("Status")}
            value={fields.status}
            onChange={(e) => change("status", e.target.value)}
          >
            <option value="">{t("All statuses")}</option>
            {statuses.map((k) => (
              <option value={k} key={k}>
                {t(k)}
              </option>
            ))}
          </select>
          {["urgent", ...(mode === "issue" ? ["ready"] : ["pending"])].map((f) => (
            <button
              key={f}
              aria-pressed={fields.status === f}
              onClick={() => change("status", fields.status === f ? "" : f)}
            >
              {t(f)}
            </button>
          ))}
        </div>
        <details className="rx-filters">
          <summary>
            <Filter />
            {t("More filters")}
          </summary>
          <div className="rx-fields">
            <label>
              {t("Hospital")}
              <input value={data.hospital} readOnly />
            </label>
            {(["department", "ward", "doctor_name"] as const).map((k) => (
              <label key={k}>
                {t(k === "doctor_name" ? "Prescriber" : k)}
                <select value={fields[k] || ""} onChange={(e) => change(k, e.target.value)}>
                  <option value="">{t("All")}</option>
                  {[...new Set(data.items.map((r) => r[k]).filter(Boolean))].sort().map((s) => (
                    <option key={s}>{s}</option>
                  ))}
                </select>
              </label>
            ))}
            {["from", "to"].map((k) => (
              <label key={k}>
                {t(k)}
                <input
                  type="date"
                  max={k === "from" ? fields.to : undefined}
                  min={k === "to" ? fields.from : undefined}
                  value={fields[k] || ""}
                  onChange={(e) => change(k, e.target.value)}
                />
              </label>
            ))}
          </div>
        </details>
        <div className="rx-rows">
          {rows.map((r: Row) => (
            <button
              key={r.id}
              className="rx-item"
              aria-pressed={r.id === selected}
              onClick={() => setSelected(r.id)}
            >
              <span className="rx-line">
                <strong>{r.patient_name}</strong>
                <small>{r.patient_no}</small>
                <span className="push" />
                <Chip value={r.priority} />
              </span>
              <span>
                {r.doctor_name} · {r.ward || r.department || "—"} · {r.items} {t("medicines")}
              </span>
              <small>
                {r.prescription_no} · {stamp(r.queued_at)}
              </small>
              <span className="rx-line">
                <Chip value={r.pharmacy_status} />
                {r.allergy_flag && <TriangleAlert className="danger" aria-label={t("Recorded allergies")} />}
                <small className="push">{open(r) && wait(r.queued_at)}</small>
                <ChevronRight />
              </span>
            </button>
          ))}
        </div>
        {!rows.length && (
          <Empty
            text={filtered ? "No matching prescription" : "No prescriptions are waiting for verification."}
          >
            {filtered && <button onClick={reset}>{t("Clear filters")}</button>}
          </Empty>
        )}
        <Pages total={pages} page={currentPage} set={setPage} />
      </section>
      <section className="rx-panel rx-review">
        {current && (
          <button className="rx-back" onClick={() => setSelected("")}>
            <ArrowLeft />
            {t("Back to queue")}
          </button>
        )}
        {!current ? (
          <Empty text="Select a prescription to review patient details and medicines." />
        ) : failure ? (
          <div role="alert">
            {failure} <button onClick={refresh}>{t("Retry")}</button>
          </div>
        ) : rx?.id !== selected || rx.revision !== revision ? (
          <div className="rx-skeleton" />
        ) : (
          <Review
            key={selected + revision}
            {...{ rx, data, changed, refresh, edit }}
            acknowledge={() => setChanged(false)}
            notes={drafts[selected] ?? ""}
            done={() => {
              setDrafts((d) => {
                const next = { ...d };
                delete next[rx.id];
                return next;
              });
              previous.current = "";
              setSelected("");
              refresh();
            }}
          />
        )}
      </section>
    </div>
  );
}
