import { apiRequest, apiDownload } from "../../services/apiClient";
import type { PrescriptionRecord } from "../../services/workflowService";

export type Row = {
  id: string;
  record_state: string;
  prescription_no: string;
  patient_name: string;
  patient_no: string;
  doctor_name: string;
  department?: string;
  ward?: string;
  token_no?: string;
  admission_no?: string;
  pharmacy_status: string;
  priority: string;
  queued_at: string;
  dispensed_at?: string;
  allergy_flag: boolean;
  signed: boolean;
  revision: string;
  items: number;
  covered: boolean;
  ready: boolean;
};
export type Batch = {
  id: string;
  batch?: string;
  location?: string;
  supplier?: string;
  quantity: number;
  expiry?: string;
  received?: string;
  revision: string;
};
export type Stock = {
  id: string;
  name: string;
  generic_name?: string;
  strength?: string;
  dosage_form?: string;
  supplier?: string;
  reorder_level: number;
  available: number;
  batches: Batch[];
};
export type Receipt = {
  id: string;
  receipt_no: string;
  actor: string;
  created_at: string;
  issued_items: { prescriptionItemUuid: string; medicineName: string; issuedQuantity: number }[];
  movements?: {
    operation: string;
    line: string;
    quantity: number;
    batch: string;
    expiry: string;
    location: string;
  }[];
};
export type Rx = PrescriptionRecord &
  Row & {
    balances: { id: string; issued: number; remaining: number | null }[];
    events: { action: string; actor: string; at_time: string; notes?: string }[];
    receipts: Receipt[];
    signed_at?: string;
  };
export type Access = Record<
  "queue" | "inventory" | "manage" | "dispense" | "verify" | "reports" | "reply" | "download",
  boolean
>;
export type Workspace = {
  access: Access;
  hospital: string;
  location?: string;
  today: string;
  items: Row[];
  stock: Stock[];
  history?: { id: string; generated_at: string; start_date: string; end_date: string }[];
  reports?: { category: string; label: string; amount: number }[];
  movements?: {
    id: string;
    operation: string;
    actor: string;
    quantity: number;
    name: string;
    location?: string;
    destination?: string;
    batch_no?: string;
    receipt_no?: string;
    created_at: string;
    reason?: string;
  }[];
};
export type Fields = Record<string, string>;
export type Go = (tab: string, filter?: string, id?: string) => void;
export const root = "/api/pharmacy/";
export const stamp = (v?: string) =>
  v
    ? new Date(v).toLocaleString("en-GB", { timeZone: "Asia/Colombo", dateStyle: "medium", timeStyle: "short" })
    : "—";
export const day = (v: string) =>
  new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Colombo" }).format(new Date(v));
export const age = (v: string) => Math.max(0, Math.floor((Date.now() - Date.parse(v)) / 60000));
export const wait = (v: string) => {
  const n = age(v);
  return n >= 1440
    ? Math.floor(n / 1440) + "d " + Math.floor((n % 1440) / 60) + "h"
    : n >= 60
      ? Math.floor(n / 60) + "h " + (n % 60) + "m"
      : n + "m";
};
export const pending = (r: Row) => ["pending", "pending_verification"].includes(r.pharmacy_status);
export const open = (r: Row) =>
  pending(r) || ["verified", "partially_dispensed", "clarification_requested"].includes(r.pharmacy_status);
export const priority = (r: Row) =>
  ["critical", "stat"].includes(r.priority) ? 2 : r.priority === "urgent" ? 1 : 0;
export const match = (r: Row, f: string, today: string) => {
  switch (f) {
    case "":
    case "all":
      return true;
    case "pending":
      return pending(r);
    case "active":
      return open(r);
    case "urgent":
      return open(r) && priority(r) > 0;
    case "delayed":
      return pending(r) && age(r.queued_at) >= 60;
    case "allergies":
      return open(r) && r.allergy_flag;
    case "ready":
      return r.ready;
    case "short":
      return open(r) && !r.covered;
    case "today":
      return r.pharmacy_status === "dispensed" && !!r.dispensed_at && day(r.dispensed_at) === today;
    case "issue":
      return r.pharmacy_status === "verified" || r.pharmacy_status === "partially_dispensed";
    case "receipts":
      return !!r.dispensed_at;
    default:
      return r.pharmacy_status === f;
  }
};
export const stockMatch = (s: Stock, f: string, today: string) => {
  switch (f) {
    case "low":
      return s.available <= (s.reorder_level ?? 0);
    case "out":
      return s.available === 0;
    case "available":
      return s.available > 0;
    case "expired":
      return s.batches.some((b) => b.quantity > 0 && b.expiry && b.expiry < today);
    case "near":
      return s.batches.some(
        (b) =>
          b.quantity > 0 &&
          b.expiry &&
          b.expiry >= today &&
          Date.parse(b.expiry) - Date.parse(today) <= 30 * 86400000,
      );
    case "unknown":
      return s.batches.some((b) => b.quantity > 0 && !b.expiry);
    default:
      return true;
  }
};
export const stockFor = (s: Stock | undefined, today: string) =>
  s?.batches.filter((b) => b.quantity > 0 && b.expiry && b.expiry >= today) ?? [];
export function scan(value: string) {
  const raw = value.trim();
  try {
    const code = JSON.parse(raw);
    if (typeof code?.prescriptionNo === "string") return code.prescriptionNo;
  } catch {
    /* plain scanner input */
  }
  return raw;
}
export function pageRows<T>(items: T[], page: number, size = 8) {
  const pages = Math.max(1, Math.ceil(items.length / size)),
    current = Math.min(page, pages);
  return { current, pages, rows: items.slice((current - 1) * size, current * size) };
}
export const errorText = (e: unknown) => (e instanceof Error ? e.message : "Unable to load pharmacy data.");
export const loadRx = (id: string, signal: AbortSignal) =>
  apiRequest<Rx>(root + "prescriptions/" + id, { signal });
export const move = (fields: Fields) =>
  apiRequest(root + "movements", { method: "POST", body: JSON.stringify(fields) });
export const recordPrint = (id: string, kind: string) =>
  apiRequest(root + "prescriptions/" + id + "/print", { method: "POST", body: JSON.stringify({ kind }) });
export async function report(fields: Fields, format: string, id?: string) {
  const { blob, filename } = await apiDownload(
    id
      ? root + "reports/" + id
      : root +
          "reports?" +
          new URLSearchParams({ ...fields, format: format === "print" ? "pdf" : format, action: format }),
  );
  const url = URL.createObjectURL(blob);
  if (format === "print") {
    const frame = document.createElement("iframe");
    frame.style.cssText = "position:fixed;left:-9999px;width:1px;height:1px";
    frame.src = url;
    frame.onload = () => window.setTimeout(() => frame.contentWindow?.print(), 300);
    document.body.append(frame);
    setTimeout(() => frame.remove(), 120000);
  } else {
    const a = document.createElement("a");
    a.href = url;
    a.download = filename;
    a.click();
  }
  setTimeout(() => URL.revokeObjectURL(url), 120000);
}
