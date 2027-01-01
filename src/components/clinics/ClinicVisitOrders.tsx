import { useClinicText } from "../../i18n/clinicText";
import { stamp, type Fields } from "../../services/clinicService";

export function resultText(x: Fields) {
  return [
    x.numeric_result,
    x.text_result,
    x.unit,
    x.reference_range && "(" + x.reference_range + ")",
  ]
    .filter((v) => v != null && v !== "")
    .join(" ");
}

export function ClinicVisitOrders({
  orders,
  refresh,
}: {
  orders?: Fields[];
  refresh?: () => void;
}) {
  const tr = useClinicText();
  return (
    <section aria-label={tr("Orders for this visit")} className="cl-requests">
      <div className="cl-head">
        <h3>{tr("Orders for this visit")}</h3>
        {refresh && (
          <button type="button" onClick={refresh}>
            {tr("Refresh")}
          </button>
        )}
      </div>
      {orders?.length ? (
        <div role="table" aria-label={tr("Orders for this visit")}>
          <div className="cl-request-header" role="row">
            {[
              "Department",
              "Request",
              "Requested time",
              "Status",
              "Action",
            ].map((label) => (
              <b key={label} role="columnheader">
                {tr(label)}
              </b>
            ))}
          </div>
          {orders.map((x) => (
            <article role="row" key={x.department + x.id}>
              <span role="cell">{tr(x.department)}</span>
              <b role="cell">{x.name}</b>
              <time role="cell">{stamp(x.created_at)}</time>
              <span role="cell" className="cl-pill">
                {tr(x.status).replaceAll("_", " ")}
              </span>
              <div role="cell">
                <details>
                  <summary>{tr("View")}</summary>
                  <p>
                    {tr("Priority")} · {tr(x.priority)}
                  </p>
                  {x.clinical_reason && <p>{x.clinical_reason}</p>}
                  {x.instructions && <p>{x.instructions}</p>}
                  {x.medicines && <p>{x.medicines}</p>}
                  {x.pharmacy_verified_at && (
                    <p>
                      {tr("Verified")} · {stamp(x.pharmacy_verified_at)}
                    </p>
                  )}
                  {x.dispensed_at && (
                    <p>
                      {tr("Dispensed")} · {stamp(x.dispensed_at)}
                    </p>
                  )}
                  {x.verified_at && (
                    <p>
                      {tr("Verified")} · {stamp(x.verified_at)} ·{" "}
                      {resultText(x)}
                    </p>
                  )}
                </details>
              </div>
            </article>
          ))}
        </div>
      ) : (
        <p>{tr(orders ? "No matching records" : "Unavailable")}</p>
      )}
    </section>
  );
}
