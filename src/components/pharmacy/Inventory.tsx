import { useState } from "react";
import { ArrowRightLeft, ChevronDown, Download, PackagePlus, Printer, Search, Undo2 } from "lucide-react";
import { useToast } from "../ui/toast-context";
import { Chip, Empty, Modal, Pages, useText } from "./Common";
import {
  errorText,
  move,
  pageRows,
  report,
  stamp,
  stockFor,
  stockMatch,
  type Batch,
  type Fields,
  type Go,
  type Stock,
  type Workspace,
} from "./model";

type StockOp = { op: string; medicine?: Stock; batch?: Batch };
export function StockDialog({
  data,
  close,
  refresh,
  op,
  medicine,
  batch,
}: StockOp & { data: Workspace; close: () => void; refresh: () => void }) {
  const t = useText(),
    { showToast } = useToast();
  const [busy, setBusy] = useState(false),
    [err, setErr] = useState("");
  const [request] = useState(() => crypto.randomUUID());
  async function submit(form: FormData) {
    if (busy) return;
    setBusy(true);
    try {
      await move({
        ...(Object.fromEntries(form) as Fields),
        operation: op,
        request,
        batchId: batch?.id ?? "",
        revision: batch?.revision ?? "",
      });
      showToast(t("Saved successfully"), "success");
      refresh();
      close();
    } catch (e) {
      setErr(errorText(e));
      refresh();
    } finally {
      setBusy(false);
    }
  }
  return (
    <Modal title={t(op)} busy={busy} close={close}>
      <form
        onSubmit={(e) => {
          e.preventDefault();
          void submit(new FormData(e.currentTarget));
        }}
      >
        {op === "receive" ? (
          <>
            <label>
              {t("Medicine")}
              <select required defaultValue={medicine?.id ?? ""} name="medicine">
                <option value="">{t("Select medicine")}</option>
                {data.stock.map((s) => (
                  <option value={s.id} key={s.id}>
                    {s.name} {s.strength}
                  </option>
                ))}
              </select>
            </label>
            <div className="rx-fields">
              <label>
                {t("Batch")}
                <input name="batch" required />
              </label>
              <label>
                {t("Expiry")}
                <input type="date" min={data.today} name="expiry" required />
              </label>
            </div>
            <label>
              {t("Supplier")}
              <input name="supplier" required />
            </label>
          </>
        ) : (
          <strong>
            {medicine?.name} · {batch?.batch} · {batch?.location} · {batch?.quantity}
          </strong>
        )}
        {op !== "adjust" && (
          <label>
            {t(op === "transfer" ? "Destination" : "Location")}
            <input name="location" required />
          </label>
        )}
        <label>
          {t(op === "adjust" ? "Quantity change (+/−)" : "Quantity")}
          <input
            type="number"
            step="0.01"
            min={op === "adjust" ? -(batch?.quantity ?? 0) : 0.01}
            max={op === "transfer" ? batch?.quantity : undefined}
            name="quantity"
            required
          />
        </label>
        <label>
          {t("Reason")}
          <textarea name="reason" maxLength={500} required />
        </label>
        {err && (
          <p role="alert" className="danger">
            {err}
          </p>
        )}
        <div className="rx-line">
          <button type="button" disabled={busy} onClick={close}>
            {t("Cancel")}
          </button>
          <button disabled={busy} className="rx-primary push">
            {t("Confirm")}
          </button>
        </div>
      </form>
    </Modal>
  );
}
export function Inventory({
  data,
  filter,
  go,
  refresh,
}: {
  data: Workspace;
  filter: string;
  go: Go;
  refresh: () => void;
}) {
  const t = useText();
  const [action, setAction] = useState<StockOp>(),
    [term, setTerm] = useState(""),
    [page, setPage] = useState(1);
  const { stock, today, access } = data;
  const list = stock.filter(
    (s) =>
      stockMatch(s, filter, today) &&
      [s.name, s.generic_name, s.supplier, ...s.batches.flatMap((b) => [b.batch, b.location, b.supplier])]
        .join(" ")
        .toLowerCase()
        .includes(term.toLowerCase()),
  );
  const { current, pages, rows } = pageRows(list, page, 12);
  return (
    <section className="rx-panel">
      <div className="rx-line">
        <h2>{t("Inventory")}</h2>
        <label className="rx-search">
          <Search />
          <input
            type="search"
            aria-label={t("Search stock")}
            placeholder={t("Medicine, batch, supplier or location")}
            value={term}
            onChange={(e) => {
              setTerm(e.target.value);
              setPage(1);
            }}
          />
        </label>
        {access.manage && (
          <button className="rx-primary" onClick={() => setAction({ op: "receive" })}>
            <PackagePlus />
            {t("Receive stock")}
          </button>
        )}
      </div>
      <div className="rx-line rx-filter">
        {["", "available", "low", "out", "near", "expired", "unknown"].map((f) => (
          <button key={f} aria-pressed={filter === f} onClick={() => go("inventory", f)}>
            {t(f || "All medicines")} <b>{stock.filter((s) => stockMatch(s, f, today)).length}</b>
          </button>
        ))}
      </div>
      <small>{t("Available stock excludes expired batches and batches without expiry dates.")}</small>
      {rows.map((s) => {
        const first = stockFor(s, today)[0];
        return (
          <details key={s.id} className="rx-drug">
            <summary>
              <span>
                <strong>
                  {s.name} {s.strength}
                </strong>
                <small>{[s.generic_name, s.dosage_form, s.supplier].filter(Boolean).join(" · ")}</small>
              </span>
              <span>
                {t("Reorder level")}
                <strong>{s.reorder_level ?? "—"}</strong>
              </span>
              <span>
                {t("Available")}
                <strong>{s.available}</strong>
              </span>
              <Chip value={!s.available ? "out" : stockMatch(s, "low", today) ? "low" : "available"} />
              <ChevronDown />
            </summary>
            <div>
              {s.batches.map((b) => (
                <div className="rx-line rx-batch" key={b.id}>
                  <strong>
                    {b.batch || "—"} · {b.quantity}
                  </strong>
                  {b.id === first?.id && <Chip value="FEFO" />}
                  <span>
                    {b.location} · {b.supplier || s.supplier} · {t("Received")} {b.received || "—"}
                  </span>
                  <span className={!b.expiry || b.expiry < today ? "danger" : ""}>
                    {t("Expiry")} {b.expiry || "—"}
                  </span>
                  {access.manage && (
                    <>
                      <button
                        className="push"
                        onClick={() => setAction({ op: "adjust", medicine: s, batch: b })}
                      >
                        {t("Adjust")}
                      </button>
                      <button
                        disabled={!b.quantity || !b.expiry || !b.batch}
                        onClick={() => setAction({ op: "transfer", medicine: s, batch: b })}
                      >
                        <ArrowRightLeft />
                        {t("Transfer")}
                      </button>
                    </>
                  )}
                </div>
              ))}
              {access.manage && (
                <button onClick={() => setAction({ op: "receive", medicine: s })}>{t("Receive stock")}</button>
              )}
            </div>
          </details>
        );
      })}
      {!list.length && <Empty text="No matching medicines" />}
      <Pages page={current} set={setPage} total={pages} />
      {action && <StockDialog {...action} data={data} close={() => setAction(undefined)} refresh={refresh} />}
    </section>
  );
}
export function Journal({
  data,
  tab,
  range,
  setRange,
  go,
  busy,
}: {
  data: Workspace;
  tab: string;
  range: Fields;
  setRange: (r: Fields) => void;
  go: Go;
  busy: boolean;
}) {
  const t = useText(),
    { showToast } = useToast();
  const [dates, setDates] = useState(range),
    [page, setPage] = useState(1),
    [saving, setSaving] = useState(false);
  const reports = tab === "reports",
    returns = tab === "returns";
  const { current, rows, pages } = pageRows(data.movements ?? [], page, 15);
  const metrics = data.reports ?? [];
  async function save(format: string, id?: string) {
    setSaving(true);
    try {
      await report(range, format, id);
      if (!id && format !== "xlsx") setRange({ ...range });
    } catch (e) {
      showToast(errorText(e), "danger");
    } finally {
      setSaving(false);
    }
  }
  return (
    <section className="rx-panel">
      <div className="rx-line">
        <h2>{t(reports ? "Reports" : returns ? "Medicine returns" : "Stock movements")}</h2>
        {returns && data.access.dispense && (
          <button className="push rx-primary" onClick={() => go("queue", "receipts")}>
            <Undo2 />
            {t("Select a receipt")}
          </button>
        )}
        {reports && data.access.download && (
          <div className="rx-line push">
            {["pdf", "xlsx", "print"].map((k) => (
              <button disabled={saving || busy} key={k} onClick={() => void save(k)}>
                {k === "print" ? <Printer /> : <Download />}
                {k === "xlsx" ? "Excel" : k === "pdf" ? "PDF" : t("Print")}
              </button>
            ))}
          </div>
        )}
      </div>
      <form
        className="rx-line"
        onSubmit={(e) => {
          e.preventDefault();
          setPage(1);
          setRange({ ...dates });
        }}
      >
        {["start", "end"].map((k) => (
          <label key={k}>
            {t(k === "start" ? "from" : "to")}
            <input
              type="date"
              required
              max={k === "start" ? dates.end : undefined}
              min={k === "end" ? dates.start : undefined}
              value={dates[k]}
              onChange={(e) => setDates({ ...dates, [k]: e.target.value })}
            />
          </label>
        ))}
        <button>{t("Apply")}</button>
      </form>
      {reports && (
        <small>
          {t(
            "Colombo dates. Stock is a current snapshot. Waiting time is measured to first review in minutes.",
          )}
        </small>
      )}
      {returns && <p>{t("Returned medicines are quarantined and do not increase available stock.")}</p>}
      {reports ? (
        <div className="rx-metrics">
          {[...new Set(metrics.map((r) => r.category))].map((c) => (
            <div className="rx-panel" key={c}>
              <h3>{t(c)}</h3>
              {metrics
                .filter((r) => r.category === c)
                .map((r, i) => (
                  <div className="rx-line" key={i}>
                    <span>{t(r.label)}</span>
                    <strong className="push">{r.amount}</strong>
                  </div>
                ))}
            </div>
          ))}
        </div>
      ) : (
        rows.map((r) => (
          <article className="rx-line rx-batch" key={r.id}>
            <Chip value={r.operation} />
            <strong>
              {r.name} · {r.quantity}
            </strong>
            <span>
              {r.batch_no} {r.location} {r.destination && " → " + r.destination} {r.receipt_no}
            </span>
            <span>{r.reason}</span>
            <small className="push">
              {r.actor} · {stamp(r.created_at)}
            </small>
          </article>
        ))
      )}
      {!busy && !(reports ? metrics.length : rows.length) && <Empty text="No records in this date range" />}
      {reports && !!data.history?.length && (
        <details className="rx-filters">
          <summary>
            {t("My recent PDF reports")} <ChevronDown />
          </summary>
          {data.history.map((r) => (
            <button key={r.id} className="rx-entry" disabled={saving} onClick={() => void save("pdf", r.id)}>
              <Download />
              {r.start_date} – {r.end_date}
              <small>{stamp(r.generated_at)}</small>
            </button>
          ))}
        </details>
      )}
      {!reports && <Pages page={current} set={setPage} total={pages} />}
    </section>
  );
}
