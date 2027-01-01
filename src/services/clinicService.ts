import { useEffect, useState } from "react";
import { apiRequest } from "./apiClient";

export type Item = {
  id: string;
  name: string;
  role?: string;
  enabled?: boolean;
  hospital?: string;
  hospital_id?: string;
};
export type Session = {
  id?: string;
  weekday: number;
  starts: string;
  ends: string;
  minutes: number;
  capacity: number;
};
export type Clinic = Item & {
  department_id: string;
  category_id: string;
  consultant_id: string;
  category: string;
  prefix: string;
  code: string;
  location: string;
  ckd: boolean;
  active: boolean;
  walk_in: boolean;
  staff: string[];
  sessions: Session[];
  closures?: { closed_on: string; reason: string }[];
  version: number;
};
export type Directory = {
  user: string;
  hospital: string;
  hospitals: Item[];
  departments: Item[];
  staff: Item[];
  categories: Item[];
  clinics: Clinic[];
  destinations?: Item[];
  admin: boolean;
  monitor: boolean;
  doctor: boolean;
  nurse: boolean;
  book: boolean;
  manage: boolean;
  complete: boolean;
  edit: boolean;
};
export type Patient = {
  id: string;
  patient_no: string;
  full_name: string;
  date_of_birth?: string;
};
export type Enrolled = Patient & {
  patient_id: string;
  number: number;
  clinic_id: string;
  clinic_name: string;
  registered_at: string;
  total: number;
};
export type Visit = Enrolled & {
  location: string;
  ckd: boolean;
  appointment_no: string;
  token: string;
  appointment_type: string;
  scheduled_at: string;
  priority: string;
  checked_in_at?: string;
  doctor_id: string;
  doctor: string;
  queue_id: string;
  visit_id: string;
  consultation_id: string;
  consultation_state?: string;
  started_at: string;
  completed_at: string;
  clinic_vitals_at: string;
  assessment_id: string;
  review_status: string;
  suggested_ckd_stage: string;
  state: string;
};
export type Task = {
  id: string;
  due: string;
  state: string;
  kind: string;
  clinic_name: string;
  origin: string;
  target_id: string;
  assigned_to: string;
  doctor: string;
  note?: string;
  full_name?: string;
  patient_no?: string;
  patient_id?: string;
  appointment_id?: string;
};
export type Board = {
  attendance: {
    day: string;
    doctor_id: string;
    attended: number;
    booked: number;
  }[];
  rows: Visit[];
  register: Enrolled[];
  tasks: Task[];
  date: string;
  capacity: (Session & { clinic_id: string; used: number })[];
};
export type Fields = Record<string, string>;
export type Detail = {
  row: Visit;
  date_of_birth: string;
  gender: string;
  allergies: unknown;
  chronic_diseases: unknown;
  reason: string;
  clinic_vitals_at?: string;
  clinic_vitals?: Fields;
  note?: Fields;
  versions?: { revision: number; recorded_at: string; snapshot: Fields }[];
  history?: Fields[];
  decisions?: Fields[];
  tests?: Fields[];
  readOnly?: boolean;
  orders?: Fields[];
  medications?: Fields[];
  results?: Fields[];
  labs?: Fields[];
  assessments?: Fields[];
};
export const today = () =>
  new Intl.DateTimeFormat("sv-SE", { timeZone: "Asia/Colombo" }).format(
    new Date(),
  );
export const time = (s: string) =>
  new Date(s).toLocaleTimeString("en-GB", {
    hour: "2-digit",
    minute: "2-digit",
    timeZone: "Asia/Colombo",
  });
export const stamp = (s: string) =>
  s
    ? new Date(s).toLocaleString("en-GB", {
        timeZone: "Asia/Colombo",
        dateStyle: "medium",
        timeStyle: "short",
      })
    : "Undated";
export function clinicApi<T>(
  path: string,
  body?: unknown,
  hospital?: string,
  signal?: AbortSignal,
) {
  const url =
    "/api/clinics" +
    path +
    (hospital
      ? (path.includes("?") ? "&" : "?") +
        "hospital=" +
        encodeURIComponent(hospital)
      : "");
  return apiRequest<T>(url, {
    signal,
    ...(body === undefined
      ? {}
      : { method: "POST", body: JSON.stringify(body) }),
  });
}
export function useClinicCount(user: string | undefined, path: string) {
  const [count, set] = useState(0);
  useEffect(() => {
    set(0);
    if (!user) return;
    const ac = new AbortController();
    const refresh = () =>
      clinicApi<{ count: number }>("/pending", undefined, undefined, ac.signal)
        .then((x) => {
          if (!ac.signal.aborted) set(x.count);
        })
        .catch(() => {});
    void refresh();
    window.addEventListener("clinic-changed", refresh);
    return () => {
      ac.abort();
      window.removeEventListener("clinic-changed", refresh);
    };
  }, [user, path === "/clinics"]);
  return count;
}
export const message = (e: unknown) =>
  e instanceof Error ? e.message : "Unable to load clinic records.";
export const busyState = (r: Visit) =>
  ["waiting", "paused", "called"].includes(r.state);
export const openState = (r: Visit) =>
  ["scheduled", "confirmed"].includes(r.state);
export const elapsed = (start: string, end?: string) =>
  start
    ? Math.max(
        0,
        Math.round(
          ((end ? Date.parse(end) : Date.now()) - Date.parse(start)) / 60000,
        ),
      )
    : 0;
export type Run = (
  path: string,
  body: unknown,
  success?: (result: { id?: string }) => void,
) => Promise<void>;
