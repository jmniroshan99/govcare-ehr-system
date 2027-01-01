import { useEffect, useState } from "react";
import { useClinicText } from "../../i18n/clinicText";
import type { Visit } from "../../services/clinicService";
import {
  getLaboratoryOrders,
  getRadiologyOrders,
  getWorkflowPrescriptions,
} from "../../services/workflowService";

type Entry = { id: string; name: string; status: string };
type Group = { department: string; entries: Entry[] | null };

export function ClinicVisitOrders({ row }: { row: Visit }) {
  const tr = useClinicText();
  const [groups, setGroups] = useState<Group[]>();
  const [revision, refresh] = useState(0);
  const { patient_id, visit_id, consultation_id } = row;
  useEffect(() => {
    let stale = false;
    const filters = { patientUuid: patient_id };
    function matches(item: {
      patient_id: string;
      visit_id?: string | null;
      consultation_id?: string | null;
    }) {
      return (
        item.patient_id === patient_id &&
        item.visit_id === visit_id &&
        item.consultation_id === consultation_id
      );
    }
    const load = async (
      department: string,
      request: Promise<Entry[]>,
    ): Promise<Group> => {
      try {
        return { department, entries: await request };
      } catch {
        return { department, entries: null };
      }
    };
    void Promise.all([
      load(
        "Laboratory",
        getLaboratoryOrders(filters).then(({ items }) =>
          items
            .filter(matches)
            .map((x) => ({
              id: x.id,
              name: x.test_type,
              status: x.workflow_status,
            })),
        ),
      ),
      load(
        "Radiology",
        getRadiologyOrders(filters).then(({ items }) =>
          items
            .filter(matches)
            .map((x) => ({
              id: x.id,
              name: x.imaging_type,
              status: x.workflow_status,
            })),
        ),
      ),
      load(
        "Pharmacy",
        getWorkflowPrescriptions(filters).then(({ items }) =>
          items
            .filter(matches)
            .map((x) => ({
              id: x.id,
              name: x.prescription_no,
              status: x.pharmacy_status || x.workflow_status,
            })),
        ),
      ),
    ]).then((results) => {
      if (!stale) setGroups(results);
    });
    return () => {
      stale = true;
    };
  }, [patient_id, visit_id, consultation_id, revision]);

  return (
    <section aria-label={tr("Orders for this visit")}>
      <div className="cl-head">
        <h3>{tr("Orders for this visit")}</h3>
        <button
          type="button"
          disabled={!groups}
          onClick={() => {
            setGroups(undefined);
            refresh((n) => n + 1);
          }}
        >
          {tr("Refresh")}
        </button>
      </div>
      <div aria-live="polite">
        {!groups && <small>{tr("Updating…")}</small>}
        {groups?.every((g) => g.entries?.length === 0) && (
          <small>{tr("No matching records")}</small>
        )}
        {groups?.map(({ department, entries }) =>
          entries === null ? (
            <p key={department}>
              {tr(department)} · {tr("Unavailable")}
            </p>
          ) : (
            entries.map((entry) => (
              <article key={entry.id}>
                <small>{tr(department)}</small>
                <div className="cl-head">
                  <b>{entry.name}</b>
                  <span className="cl-pill">
                    {tr(entry.status).replaceAll("_", " ")}
                  </span>
                </div>
              </article>
            ))
          ),
        )}
      </div>
    </section>
  );
}
