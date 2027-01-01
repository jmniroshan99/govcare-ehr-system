import { useTranslation } from "react-i18next";
import si from "./locales/clinics.si.json";
import ta from "./locales/clinics.ta.json";

// Only UI labels, predefined categories and enumerated workflow states belong here.
// Patient details, facility names, source measurements and clinical notes pass through unchanged.
const resources: Record<string, Record<string, string>> = { si, ta };
const states: Record<string, string> = {
  doctor: "Doctor",
  nurse: "Nurse",
  receptionist: "Receptionist",
  opd_officer: "OPD officer",
  waiting: "Waiting",
  checked: "Checked in",
  called: "Called",
  paused: "Paused",
  scheduled: "Scheduled",
  confirmed: "Confirmed",
  "in-consultation": "In consultation",
  completed: "Completed",
  cancelled: "Cancelled",
  no_show: "Missed",
  review: "Doctor review",
  ckd: "CKD reviews",
  overdue: "Overdue",
  routine: "Routine",
  urgent: "Urgent",
  stat: "Immediate",
  critical: "Critical",
  male: "Male",
  female: "Female",
  other: "Other",
  FINAL: "Final",
  HIGH: "High",
  LOW: "Low",
  MODERATE: "Moderate",
  URGENT_REVIEW: "Urgent review",
};
export function useClinicText() {
  const { i18n } = useTranslation();
  const table = resources[i18n.language.split("-")[0]];
  return (label: string | undefined) => {
    if (!label) return "";
    const key = Object.hasOwn(states, label) ? states[label] : label;
    return table && Object.hasOwn(table, key) ? table[key] : label;
  };
}
