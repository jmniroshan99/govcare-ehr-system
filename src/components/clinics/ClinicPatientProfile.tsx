import { useEffect, useState, type ReactNode } from "react";
import { ArrowUpRight, Stethoscope, X } from "lucide-react";
import { useNavigate } from "react-router-dom";
import { useClinicText } from "../../i18n/clinicText";
import { canAccessPath } from "../../lib/roleAccess";
import { stamp, type Visit } from "../../services/clinicService";
import {
  getPatientRecord,
  type PatientRecord,
} from "../../services/patientService";
import { useAuthStore } from "../../stores/authStore";
import { PatientPhoto } from "../patient/PatientPhoto";

type Props = {
  row: Visit;
  hospital: string;
  children: ReactNode;
  dismiss?: () => void;
  leave?: (next: () => void) => void;
};

export function ClinicPatientProfile({
  row,
  hospital,
  children,
  dismiss,
  leave,
}: Props) {
  const tr = useClinicText();
  const nav = useNavigate();
  const profile = useAuthStore((s) => s.profile);
  const path = "/patients/" + encodeURIComponent(row.patient_id);
  const permitted = canAccessPath(profile, path);
  const [record, setRecord] = useState<PatientRecord>();
  const [failed, setFailed] = useState(false);
  const [attempt, retry] = useState(0);
  useEffect(() => {
    if (!permitted) return;
    let current = true;
    setFailed(false);
    setRecord(undefined);
    getPatientRecord(row.patient_id)
      .then(({ patient }) => {
        if (!current) return;
        if (
          patient.id !== row.patient_id ||
          patient.hospital_id !== hospital ||
          patient.patient_no !== row.patient_no
        ) {
          setFailed(true);
          return;
        }
        setRecord(patient);
      })
      .catch(() => {
        if (current) setFailed(true);
      });
    return () => {
      current = false;
    };
  }, [permitted, row.patient_id, row.patient_no, hospital, attempt]);
  const patient =
    permitted &&
    record?.id === row.patient_id &&
    record.hospital_id === hospital &&
    record.patient_no === row.patient_no
      ? record
      : undefined;
  const open = () => nav(path);
  const unknown = tr("Not recorded");
  return (
    <section className="cl-box cl-profile" aria-label={tr("Patient profile")}>
      <div className="cl-profile-body">
        <div className="cl-head">
          <div className="cl-profile-identity">
            <PatientPhoto
              name={row.full_name}
              src={patient?.profile_photo_url}
              className="size-14 rounded-full bg-accent-surface text-accent"
            />
            <div>
              <small className="cl-eyebrow">
                {tr("Patient profile")} · {row.patient_no}
              </small>
              <h2>{patient?.full_name ?? row.full_name}</h2>
            </div>
          </div>
          <div className="cl-tags">
            <span className="cl-pill">
              {row.token} · {tr(row.state)}
            </span>
            {patient && (
              <button
                type="button"
                onClick={() => (leave ? leave(open) : open())}
              >
                {tr("Full patient profile")} <ArrowUpRight size={15} />
              </button>
            )}
            {dismiss && (
              <button
                type="button"
                aria-label={tr("Close patient profile")}
                onClick={dismiss}
              >
                <X size={16} />
              </button>
            )}
          </div>
        </div>
        {permitted &&
          !patient &&
          (failed ? (
            <p role="alert">
              {tr("Patient profile unavailable")}{" "}
              <button onClick={() => retry((n) => n + 1)}>{tr("Retry")}</button>
            </p>
          ) : (
            <small role="status">{tr("Updating…")}</small>
          ))}
        <dl className="cl-profile-data">
          {patient && (
            <>
              <div>
                <dt>{tr("Date of birth")}</dt>
                <dd>
                  {patient.date_of_birth || unknown}
                  {patient.age_years != null &&
                    " · " + patient.age_years + " " + tr("years")}
                </dd>
              </div>
              <div>
                <dt>{tr("Gender")}</dt>
                <dd>{tr(patient.gender || "") || unknown}</dd>
              </div>
              <div>
                <dt>{tr("Blood group")}</dt>
                <dd>{patient.blood_group || unknown}</dd>
              </div>
            </>
          )}
          <div>
            <dt>{tr("Clinic")}</dt>
            <dd>{row.clinic_name}</dd>
          </div>
          <div>
            <dt>{tr("Doctor")}</dt>
            <dd>{row.doctor}</dd>
          </div>
          <div>
            <dt>{tr("Appointment")}</dt>
            <dd>{stamp(row.scheduled_at)}</dd>
          </div>
        </dl>
      </div>
      <div className="cl-profile-next">
        <h3>
          <Stethoscope size={17} />
          {tr("Doctor workspace")}
        </h3>
        {children}
      </div>
    </section>
  );
}
