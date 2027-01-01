import { useClinicText } from "../../i18n/clinicText";
import { useState } from "react";
import {
  clinicApi,
  message,
  elapsed,
  type Board,
  type Directory,
  type Visit,
  type Task,
} from "../../services/clinicService";
function group(list: string[]) {
  const m = new Map<string, number>();
  for (const k of list) m.set(k, (m.get(k) ?? 0) + 1);
  return [...m.entries()];
}
export function ClinicReports({
  d,
  rows,
  tasks,
  date,
  attendance,
}: {
  attendance: Board["attendance"];
  d: Directory;
  rows: Visit[];
  tasks: Task[];
  date: string;
}) {
  const tr = useClinicText();

  function mean(times: number[]) {
    return times.length
      ? Math.round(times.reduce((a, b) => a + b, 0) / times.length) +
          " " +
          tr("min")
      : "—";
  }
  const [error, err] = useState("");
  async function output(kind: string) {
    try {
      await clinicApi("/output/" + kind, { id: d.hospital }, d.hospital);
      if (kind === "csv") csv();
      else window.print();
    } catch (e) {
      err(message(e));
    }
  }
  const week = Array.from({ length: 7 }, (_, i) => {
    const day = new Date(Date.parse(date) + (i - 6) * 86400000)
      .toISOString()
      .slice(0, 10);
    const records = attendance.filter((r) => r.day === day);
    return {
      day,
      n: records.reduce((sum, r) => sum + r.attended, 0),
      booked: records.reduce((sum, r) => sum + r.booked, 0),
    };
  });
  const attended = rows.filter((x) => x.checked_in_at);
  const groups: [string, string[]][] = [
    [
      "Attendance by category",
      attended.map((r) =>
        tr(d.clinics.find((c) => c.id === r.clinic_id)?.category ?? "Unknown"),
      ),
    ],
    ["Doctor workload", rows.map((x) => x.doctor)],
    ["Appointment status", rows.map((x) => tr(x.state))],
    [
      "Tasks due on this date",
      tasks
        .filter((t) => t.due === date)
        .map((t) => tr(t.kind) + " · " + tr(t.state)),
    ],
  ];
  if (d.doctor || d.nurse)
    groups.push(
      [
        "CKD screening · latest per visit",
        rows.filter((x) => x.assessment_id).map((x) => tr(x.review_status)),
      ],
      [
        "Suggested CKD classification",
        rows
          .filter((x) => x.assessment_id)
          .map((x) => x.suggested_ckd_stage || tr("Unavailable")),
      ],
    );
  function csv() {
    const text = [
      ["Date", "Metric", "Count"].map(tr),
      ...week.map((r) => [r.day, tr("Attended"), String(r.n)]),
      ...groups.flatMap(([k, list]) =>
        group(list).map(([x, n]) => [date, tr(k) + " / " + x, String(n)]),
      ),
    ]
      .map((row) =>
        row.map((s) => '"' + s.replaceAll('"', '""') + '"').join(","),
      )
      .join("\r\n");
    const link = document.createElement("a");
    link.href = URL.createObjectURL(
      new Blob(["\uFEFF", text], { type: "text/csv" }),
    );
    link.download = "clinic-summary-" + date + ".csv";
    link.click();
    setTimeout(() => URL.revokeObjectURL(link.href), 1000);
  }
  return (
    <section className="cl-box">
      <div className="cl-head">
        <h2>
          {tr("Clinic attendance")} · {date}
        </h2>
        <div className="cl-line">
          <button onClick={() => output("csv")}>{tr("Export CSV")}</button>
          <button onClick={() => output("attendance")}>
            {tr("Print / PDF")}
          </button>
        </div>
      </div>
      {error && <p role="alert">{tr(error)}</p>}
      <p>
        {attended.length} {tr("attended · Average wait")}{" "}
        {mean(
          rows
            .filter((x) => x.started_at && x.checked_in_at)
            .map((x) => elapsed(x.checked_in_at!, x.started_at)),
        )}{" "}
        · {tr("Average consultation")}{" "}
        {mean(
          rows
            .filter((x) => x.completed_at && x.started_at)
            .map((x) => elapsed(x.started_at, x.completed_at)),
        )}
      </p>
      <h3>
        {tr("Attendance · seven days ending")} {date}
      </h3>
      <div className="cl-week">
        {week.map(({ day, n, booked }) => (
          <div key={day}>
            <b>{day.slice(5)}</b>
            <progress value={n} max={Math.max(1, booked)} />
            <small>
              {n} / {booked}
            </small>
          </div>
        ))}
      </div>
      <div className="cl-split">
        {groups.map(([name, list]) => (
          <article key={name}>
            <h3>{tr(name)}</h3>
            {group(list).map(([x, n]) => (
              <div key={x}>
                <div className="cl-head">
                  <span>{x}</span>
                  <b>{n}</b>
                </div>
                <progress max={list.length} value={n} />
              </div>
            ))}
            {!list.length && <p>{tr("No matching records")}</p>}
          </article>
        ))}
      </div>
    </section>
  );
}
