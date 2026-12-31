import { useState } from "react";
import {
  Check,
  ChevronDown,
  Download,
  PackageCheck,
  Printer,
  ShieldCheck,
  TriangleAlert,
  Undo2,
} from "lucide-react";
import { useToast } from "../ui/toast-context";
import { useAuthStore } from "../../stores/authStore";
import { verifyPharmacyPrescription, dispensePharmacyPrescription } from "../../services/workflowService";
import { downloadPdfReport, printPdfReport } from "../../services/pdfReportService";
import { formatStringList, normalizeStringList } from "../../utils/dataNormalization";
import { Chip, Modal, useText } from "./Common";
import {
  move,
  pending,
  recordPrint,
  stamp,
  stockFor,
  errorText,
  type Rx,
  type Receipt,
  type Workspace,
  type Fields,
} from "./model";

type Props = {
  rx: Rx;
  data: Workspace;
  changed: boolean;
  acknowledge: () => void;
  notes: string;
  edit: (s: string) => void;
  done: () => void;
  refresh: () => void;
};
type Action = "verified" | "rejected" | "clarification_requested" | "pending" | "issue" | "partial" | "return";
const labels: Record<Action, string> = {
  verified: "Verify prescription",
  rejected: "Reject",
  clarification_requested: "Request clarification",
  pending: "Answer clarification",
  issue: "Dispense all",
  partial: "Partial dispensing",
  return: "Medicine returns",
};

export function Review({ rx, data, changed, acknowledge, notes, edit, done, refresh }: Props) {
  const t = useText(),
    { showToast } = useToast();
  const role = useAuthStore((s) => s.profile?.role);
  const { access } = data;
  const [action, setAction] = useState<Action>();
  const [quantities, setQuantities] = useState<Fields>({});
  const [reason, setReason] = useState(""),
    [busy, setBusy] = useState(false),
    [problem, setProblem] = useState("");
  const [receipt, setReceipt] = useState<Receipt>(),
    [request, setRequest] = useState("");
  const status = rx.pharmacy_status;
  const reviewing = rx.record_state === "active" && access.verify && pending(rx);
  const issuing =
    rx.record_state === "active" && access.dispense && ["verified", "partially_dispensed"].includes(status);
  const reply = rx.record_state === "active" && access.reply && status === "clarification_requested";
  const lines = rx.lines
    .filter((l) => l.status !== "deleted")
    .map((line) => {
      const balance = rx.balances.find((b) => b.id === line.id);
      const stock = data.stock.find((s) => s.id === line.medicineId);
      return {
        ...line,
        issued: balance?.issued ?? 0,
        remaining: balance?.remaining,
        stock,
        batches: stockFor(stock, data.today),
      };
    });
  const active = lines.filter((l) => l.status === "active");
  const all = active.every(
    (l) =>
      l.remaining != null &&
      l.remaining > 0 &&
      l.stock &&
      l.stock.available >=
        active.filter((x) => x.medicineId === l.medicineId).reduce((n, x) => n + (x.remaining ?? 0), 0),
  );
  const missing = lines.some((l) => !l.quantity || !l.medicineId);
  const step =
    status === "dispensed" ? 4 : status === "partially_dispensed" ? 3 : status === "verified" ? 2 : 1;
  function ask(a: Action, r?: Receipt) {
    setAction(a);
    setReason("");
    setProblem("");
    setReceipt(r);
    setRequest(crypto.randomUUID());
    setQuantities(Object.fromEntries(active.map((l) => [l.id, a === "issue" ? String(l.remaining) : ""])));
  }
  async function submit(form: FormData) {
    if (!action || busy || changed) return;
    setBusy(true);
    setProblem("");
    try {
      if (action === "return" && receipt) {
        await move({
          operation: "return",
          receipt: receipt.id,
          request,
          line: String(form.get("line")),
          quantity: String(form.get("quantity")),
          reason,
        });
      } else if (action === "partial" || action === "issue") {
        const items = active
          .map((l) => ({ prescriptionItemUuid: l.id, quantity: Number(quantities[l.id]) }))
          .filter((i) => i.quantity > 0);
        if (!items.length) throw Error(t("Select at least one quantity"));
        await dispensePharmacyPrescription(rx.id, items, rx.revision, notes);
      } else if (action !== "return") {
        await verifyPharmacyPrescription(
          rx.id,
          action,
          rx.revision,
          action === "verified" ? notes : reason.trim(),
        );
      }
      showToast(t("Saved successfully"), "success");
      done();
    } catch (e) {
      setProblem(errorText(e));
      refresh();
    } finally {
      setBusy(false);
    }
  }
  async function print(kind: "receipt" | "labels" | "pdf" | "prescription", r?: Receipt) {
    setBusy(true);
    try {
      await recordPrint(rx.id, kind);
      if (kind === "pdf") {
        await downloadPdfReport("pharmacy", rx.id);
        return;
      }
      if (kind === "prescription") {
        await printPdfReport("pharmacy", rx.id);
        return;
      }
      if (!r) return;
      const frame = document.createElement("iframe");
      frame.style.cssText = "position:fixed;left:-9999px;width:1px;height:1px";
      document.body.append(frame);
      const doc = frame.contentDocument!;
      doc.title = r.receipt_no;
      for (const item of r.issued_items) {
        const line = lines.find((l) => l.id === item.prescriptionItemUuid);
        const part = doc.createElement("section");
        part.style.cssText =
          "break-inside:avoid;white-space:pre-line;padding:12px;border:1px solid #777;font:14px/1.6 sans-serif";
        if (kind === "labels") part.style.breakAfter = "page";
        const batch = r.movements
          ?.filter((m) => m.line === item.prescriptionItemUuid && m.operation === "issue")
          .map((m) => [m.batch, m.expiry, Math.abs(m.quantity)].join(" · "))
          .join("\n");
        part.textContent = [
          data.hospital,
          r.receipt_no + " · " + stamp(r.created_at),
          rx.patient_name + " · " + rx.patient_no + " · " + rx.prescription_no,
          item.medicineName + " " + (line?.strength ?? "") + " × " + item.issuedQuantity,
          [line?.dosage, line?.route, line?.frequency, line?.duration].filter(Boolean).join(" · "),
          line?.instructions,
          batch,
          r.actor,
        ]
          .filter(Boolean)
          .join("\n");
        doc.body.append(part);
      }
      frame.contentWindow?.print();
      window.setTimeout(() => frame.remove(), 60000);
    } catch (e) {
      showToast(errorText(e), "danger");
    } finally {
      setBusy(false);
    }
  }
  const canPdf = access.download && ["pharmacist", "doctor", "surgeon", "anesthetist"].includes(role ?? "");
  return (
    <>
      <div className="rx-line">
        <h2>{t("Prescription review")}</h2>
        <Chip value={status} />
        {canPdf && (
          <div className="rx-line push">
            <button disabled={busy} onClick={() => void print("pdf")}>
              <Download /> PDF
            </button>
            <button
              disabled={busy}
              aria-label={t("Print prescription")}
              title={t("Print prescription")}
              onClick={() => void print("prescription")}
            >
              <Printer />
            </button>
          </div>
        )}
      </div>
      {changed && (
        <div className="rx-notice" role="alert">
          {t("This prescription changed. Review the latest details before continuing.")}{" "}
          <button onClick={acknowledge}>{t("Reviewed")}</button>
        </div>
      )}
      <div className="rx-patient">
        <div className="rx-line">
          <h2>{rx.patient_name}</h2>
          <strong>{rx.patient_no}</strong>
          <span className="push">
            {t("Age")} {rx.age_years ?? "—"} · {rx.gender || "—"} · {t("Blood group")} {rx.blood_group || "—"}
          </span>
        </div>
        <p>
          {[data.hospital, rx.department, rx.ward, rx.token_no, rx.admission_no].filter(Boolean).join(" / ")}
        </p>
        <div className={"rx-line rx-notice " + (normalizeStringList(rx.allergies).length ? "danger" : "")}>
          <TriangleAlert />
          <strong>{t("Allergies")}</strong>
          {normalizeStringList(rx.allergies).length
            ? formatStringList(rx.allergies)
            : t("No allergy information recorded")}
        </div>
      </div>
      <dl className="rx-fields">
        <div>
          <dt>{t("Prescription")}</dt>
          <dd>
            {rx.prescription_no} · {stamp(rx.created_at)}
          </dd>
        </div>
        <div>
          <dt>{t("Prescriber")}</dt>
          <dd>{rx.doctor_name}</dd>
        </div>
        <div>
          <dt>{t("Diagnosis")}</dt>
          <dd>{rx.diagnosis || "—"}</dd>
        </div>
        <div>
          <dt>{t("Digital signature")}</dt>
          <dd>{rx.digital_signature || t("Not signed")}</dd>
        </div>
      </dl>
      <ol className="rx-steps">
        {["Prescribed", "pending", "verified", "Dispensing", "Completed"].map((k, i) => (
          <li key={k} className={i <= step ? "past" : ""}>
            {i < step ? <Check /> : null}
            {t(i === 1 && ["rejected", "cancelled", "clarification_requested"].includes(status) ? status : k)}
          </li>
        ))}
      </ol>
      <div className="rx-line">
        <h3>{t("Medication details")}</h3>
        <b>{lines.length}</b>
      </div>
      {lines.map((l) => (
        <details className="rx-drug" key={l.id}>
          <summary>
            <span>
              <strong>
                {l.medicineName} {l.strength}
              </strong>
              <small>{[l.dosage, l.route, l.frequency, l.duration].filter(Boolean).join(" · ")}</small>
            </span>
            <span>
              {t("Remaining")}
              <strong>
                {l.remaining ?? "—"} / {l.quantity ?? "—"}
              </strong>
            </span>
            {access.inventory && (
              <span className={!l.stock || l.stock.available < (l.remaining ?? 0) ? "danger" : "good"}>
                {t("Stock")}
                <strong>{l.stock?.available ?? "—"}</strong>
              </span>
            )}
            <ChevronDown />
          </summary>
          <div>
            <p>
              {l.genericName} · {t("Issued")} {l.issued} · {t(l.status ?? "unknown")}
            </p>
            <p>
              {l.instructions} {l.notes}
            </p>
            {l.batches.map((b, i) => (
              <p key={b.id}>
                {i === 0 ? "FEFO · " : ""}
                {b.batch} · {b.location} · {t("Expiry")} {b.expiry} · {b.quantity}
              </p>
            ))}
          </div>
        </details>
      ))}
      {missing && <div className="rx-notice warn">{t("Missing prescribed quantity or inventory link")}</div>}
      <small>{t("Automated interaction and duplicate checks are unavailable.")}</small>
      <details
        className="rx-filters"
        open={status === "clarification_requested" || rx.events.some((e) => e.action === "pending")}
      >
        <summary>
          {t("Review history")} <ChevronDown />
        </summary>
        <p>
          {t("Prescribed")} · {rx.doctor_name} · {stamp(rx.signed_at || rx.created_at)}
        </p>
        {rx.events.map((event, i) => (
          <p key={i}>
            {t(event.action === "pending" ? "Clarification answered" : event.action)} · {event.actor} ·{" "}
            {stamp(event.at_time)} · {event.notes}
          </p>
        ))}
        {rx.receipts.map((r) => (
          <p key={r.id}>
            {r.receipt_no} · {r.actor} · {stamp(r.created_at)}
          </p>
        ))}
      </details>

      {rx.receipts.map((r) => (
        <div className="rx-line rx-receipt" key={r.id}>
          <strong>{r.receipt_no}</strong>
          {access.download && (
            <>
              <button disabled={busy} onClick={() => void print("receipt", r)}>
                <Printer />
                {t("Print receipt")}
              </button>
              <button disabled={busy} onClick={() => void print("labels", r)}>
                {t("Print labels")}
              </button>
            </>
          )}
          {access.dispense && (
            <button disabled={busy} onClick={() => ask("return", r)}>
              <Undo2 />
              {t("Return")}
            </button>
          )}
        </div>
      ))}
      {(reviewing || issuing) && (
        <label>
          {t("Pharmacist notes")}
          <textarea value={notes} rows={2} onChange={(e) => edit(e.target.value)} />
        </label>
      )}
      {(reviewing || issuing || reply) && (
        <footer className="rx-line">
          {reviewing && (
            <>
              <button className="danger" disabled={busy || changed} onClick={() => ask("rejected")}>
                {t("Reject")}
              </button>
              <button disabled={busy || changed} onClick={() => ask("clarification_requested")}>
                {t("Request clarification")}
              </button>
              <button
                className="rx-primary push"
                disabled={busy || changed || !rx.signed || !lines.length}
                onClick={() => ask("verified")}
              >
                <ShieldCheck />
                {t("Verify prescription")}
              </button>
            </>
          )}
          {reply && (
            <button className="rx-primary" disabled={busy || changed} onClick={() => ask("pending")}>
              {t("Answer clarification")}
            </button>
          )}
          {issuing && (
            <>
              <button disabled={busy || changed || !active.length} onClick={() => ask("partial")}>
                {t("Partial dispensing")}
              </button>
              <button
                className="rx-primary push"
                disabled={busy || changed || !active.length || !all}
                onClick={() => ask("issue")}
              >
                <PackageCheck />
                {t("Dispense all")}
              </button>
            </>
          )}
        </footer>
      )}
      {action && (
        <Modal title={t(labels[action])} busy={busy} close={() => setAction(undefined)}>
          <form
            onSubmit={(e) => {
              e.preventDefault();
              void submit(new FormData(e.currentTarget));
            }}
          >
            <strong>
              {rx.patient_name} · {rx.patient_no} · {rx.prescription_no}
            </strong>
            {action === "return" && receipt && (
              <>
                <p>{t("Returned medicines are quarantined and do not increase available stock.")}</p>
                <label>
                  {receipt.receipt_no}
                  <select name="line" required>
                    {receipt.issued_items.map((l) => {
                      const returned =
                        receipt.movements
                          ?.filter((m) => m.operation === "return" && m.line === l.prescriptionItemUuid)
                          .reduce((n, m) => n + m.quantity, 0) ?? 0;
                      const remaining = +(l.issuedQuantity - returned).toFixed(2);
                      return (
                        <option
                          disabled={remaining <= 0}
                          key={l.prescriptionItemUuid}
                          value={l.prescriptionItemUuid}
                        >
                          {l.medicineName} · {remaining}
                        </option>
                      );
                    })}
                  </select>
                </label>
                <label>
                  {t("Quantity")}
                  <input name="quantity" type="number" required min="0.01" step="0.01" />
                </label>
              </>
            )}
            {action === "issue" || action === "partial" ? (
              active.map((l) => (
                <label key={l.id}>
                  {l.medicineName} {l.strength} · {t("Remaining")} {l.remaining ?? "—"} · {t("Stock")}{" "}
                  {l.stock?.available ?? "—"}
                  <input
                    type="number"
                    min="0"
                    step="0.01"
                    max={Math.min(l.remaining ?? 0, l.stock?.available ?? 0)}
                    disabled={!l.remaining || !l.stock?.available}
                    readOnly={action === "issue"}
                    value={quantities[l.id] ?? ""}
                    onChange={(e) => setQuantities({ ...quantities, [l.id]: e.target.value })}
                  />
                </label>
              ))
            ) : action === "verified" ? (
              <p>{t("Verify the selected prescription after reviewing all medicines and allergies.")}</p>
            ) : (
              <label>
                {t(action === "pending" ? "Clarification response" : "Reason")}
                <textarea
                  required
                  maxLength={500}
                  rows={3}
                  value={reason}
                  onChange={(e) => setReason(e.target.value)}
                />
              </label>
            )}
            {problem && (
              <p role="alert" className="danger">
                {problem}
              </p>
            )}
            <div className="rx-line">
              <button type="button" disabled={busy} onClick={() => setAction(undefined)}>
                {t("Cancel")}
              </button>
              <button disabled={busy || changed} className="rx-primary push">
                {busy ? t("Saving") : t("Confirm")}
              </button>
            </div>
          </form>
        </Modal>
      )}
    </>
  );
}
