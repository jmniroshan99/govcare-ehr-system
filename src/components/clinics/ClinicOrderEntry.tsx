import { useEffect, useState, type ReactNode } from "react";
import { Link } from "react-router-dom";
import { useClinicText } from "../../i18n/clinicText";
import {
  clinicApi,
  type Detail,
  type Visit,
} from "../../services/clinicService";
import { getPatientRecord } from "../../services/patientService";
import type { SelectedPatientContext } from "../../stores/selectedPatientStore";

export type ClinicOrderContext = {
  kind: "lab" | "radiology" | "pharmacy";
  patient: SelectedPatientContext;
  row: Visit;
  diagnosis: string;
  complaint: string;
};

async function activeVisit(
  id: string,
  patientId: string,
  signal?: AbortSignal,
) {
  const data = await clinicApi<Detail>(
    "/visits/" + encodeURIComponent(id),
    undefined,
    undefined,
    signal,
  );
  const { row, note } = data;
  if (
    data.readOnly ||
    row.id !== id ||
    row.patient_id !== patientId ||
    row.state !== "in-consultation" ||
    !row.visit_id ||
    !row.queue_id ||
    !row.consultation_id ||
    !note ||
    note.id !== row.consultation_id ||
    note.patient_id !== patientId ||
    note.visit_id !== row.visit_id ||
    note.doctor_id !== row.doctor_id ||
    ["completed", "cancelled"].includes(note.workflow_status)
  ) {
    throw Error("This clinic consultation is unavailable or has changed.");
  }
  return data;
}

export async function checkOrderVisit({ row }: ClinicOrderContext) {
  const fresh = await activeVisit(row.id, row.patient_id);
  if (
    fresh.row.consultation_id !== row.consultation_id ||
    fresh.row.visit_id !== row.visit_id ||
    fresh.row.doctor_id !== row.doctor_id ||
    fresh.row.queue_id !== row.queue_id
  ) {
    throw Error("Visit changed. Reopen the clinic consultation.");
  }
}

export function ClinicOrderEntry({
  id,
  patientId,
  kind,
  children,
}: {
  id: string;
  patientId: string;
  kind: string | null;
  children: (context: ClinicOrderContext) => ReactNode;
}) {
  const tr = useClinicText();
  const [context, set] = useState<ClinicOrderContext>();
  const [error, fail] = useState("");
  useEffect(() => {
    const ac = new AbortController();
    async function load() {
      if (
        !id ||
        !patientId ||
        (kind !== "lab" && kind !== "radiology" && kind !== "pharmacy")
      )
        throw Error("Invalid clinic order link.");
      const data = await activeVisit(id, patientId, ac.signal);
      const { row, note } = data;
      const { patient: p } = await getPatientRecord(patientId);
      if (ac.signal.aborted) return;
      if (!note || p.id !== patientId || p.hospital_id !== note.hospital_id)
        throw Error("Visit mismatch. Reload this consultation.");
      set({
        kind,
        row,
        diagnosis: note.diagnosis ?? "",
        complaint: note.chief_complaint || data.reason || "",
        patient: {
          patientUuid: p.id,
          patientNo: p.patient_no,
          fullName: p.full_name,
          nic: p.nic,
          dateOfBirth: p.date_of_birth,
          age: p.age_years,
          gender: p.gender,
          bloodGroup: p.blood_group,
          phone: p.phone,
          photoUrl: p.profile_photo_url,
          allergies: p.allergies ?? [],
          chronicDiseases: p.chronic_diseases ?? [],
          riskFlags: p.risk_flags ?? [],
          queueUuid: row.queue_id,
          tokenNo: row.token,
          visitUuid: row.visit_id,
          consultationUuid: row.consultation_id,
          appointmentUuid: row.id,
          appointmentNo: row.appointment_no,
          hospitalId: p.hospital_id,
          departmentName: row.clinic_name,
          reason: data.reason,
          verified: true,
        },
      });
    }
    void load().catch((e) => {
      if (!ac.signal.aborted)
        fail(e instanceof Error ? e.message : "Unable to load clinic records.");
    });
    return () => ac.abort();
  }, [id, patientId, kind]);
  if (context) return children(context);
  return (
    <div className="space-y-3">
      <Link to="/clinics">{tr("Clinic queue")}</Link>
      <p role={error ? "alert" : "status"}>
        {tr(error || "Opening consultation…")}
      </p>
    </div>
  );
}
