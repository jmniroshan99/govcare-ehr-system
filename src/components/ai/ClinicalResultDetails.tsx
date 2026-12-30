import { formatResearchScorePercent } from "../../lib/researchScorePresentation";
import type { ClinicalMappedAssessment, ClinicalValueChange } from "../../services/renalIntelligenceService";

const number = (n: number | null | undefined, digits = 2) => typeof n === "number" && Number.isFinite(n)
  ? n.toLocaleString(undefined, { maximumFractionDigits: digits }) : "Unavailable";
const signed = (n: number | null | undefined) => typeof n === "number" && Number.isFinite(n) ? `${n > 0 ? "+" : ""}${number(n)}` : "Unavailable";
const date = (s?: string | null) => s && Number.isFinite(Date.parse(s)) ? new Date(s).toLocaleString() : "Collection time unverified";
const readable = (s?: string | null) => s?.replaceAll("_", " ").toLowerCase() ?? "Not recorded";

function Change({ value, label }: { value?: ClinicalValueChange; label: string }) {
  if (!value?.ready) return <div className="ckd-change-block"><strong>{label}</strong><p>{value?.reason ?? "Two comparable dated measurements are required."}</p></div>;
  const percentageUnit = value.unit === "%";
  return <div className="ckd-change-block" data-kind={label}>
    <strong>{label}</strong>
    <dl className="ckd-result-metrics">
      <div><dt>{percentageUnit ? "Change in percentage points" : "Absolute change"}</dt><dd>{signed(value.absoluteChange)} {percentageUnit ? "pp" : value.unit}</dd></div>
      <div><dt>Relative change</dt><dd>{value.percentChange == null ? "Unavailable (zero denominator)" : `${signed(value.percentChange)}%`}</dd></div>
    </dl>
    {value.previousAt && <p>{number(value.previousValue)} → {number(value.currentValue)} {value.unit}<br />{date(value.previousAt)} → {date(value.currentAt)} · {number(value.intervalDays)} days</p>}
    {value.historicalPair && <p>Historical dated pair; the undated snapshot is excluded.</p>}
    <small>{value.meaning}</small>
  </div>;
}

/** Model values come from the immutable snapshot; percentage display is a scale conversion, not calibration. */
export function ClinicalResultDetails({ assessment }: { assessment?: ClinicalMappedAssessment }) {
  const prediction = assessment?.prediction;
  if (!assessment || !prediction) return null;
  const hasForecast = prediction.value != null;
  const hasScore = prediction.researchScore != null;
  const historical = !hasForecast && !hasScore && (prediction.savedValue != null || prediction.savedResearchScore != null);
  const verification = prediction.verification;
  return <div className="ckd-result-details">
    {assessment.measuredChange && <Change value={assessment.measuredChange} label="Measured change" />}
    <section className="ckd-forecast-block" aria-label="Saved prediction result">
      <div className="ckd-result-heading"><strong>{hasScore ? "Next-observed potassium research score (%)" : hasForecast ? "Next-observed forecast" : "Prediction availability"}</strong>
        <span>{hasForecast || hasScore ? "Research · validation incomplete" : readable(prediction.status)}</span></div>
      {hasForecast && <p className="ckd-forecast-number">{number(prediction.value)} <small>{prediction.unit}</small></p>}
      {hasScore && <><p className="ckd-forecast-number">{formatResearchScorePercent(prediction.researchScore)} <small>research score</small></p><p>Uncalibrated research score shown as a percentage (raw score × 100); a patient event probability is not established.</p><small>Raw score: {number(prediction.researchScore, 4)} (0–1)</small></>}
      {hasForecast && <Change value={prediction.comparison} label="Forecast change from origin" />}
      <p>{prediction.outcome}</p>
      {prediction.model && <p>{prediction.horizon}. The +30-day date is a display anchor, not a fixed validated horizon.</p>}
      {prediction.originAt && <p>Prediction origin: {number(prediction.originValue)} {hasScore ? "mmol/L" : prediction.unit} · {date(prediction.originAt)}</p>}
      {!hasForecast && !hasScore && <p>{prediction.reason}</p>}
      {historical && <div className="ckd-historical-result"><strong>Saved historical output</strong><p>{prediction.savedResearchScore != null ? `Research score: ${formatResearchScorePercent(prediction.savedResearchScore)} (uncalibrated; not an event probability)` : `${number(prediction.savedValue)} ${prediction.unit}`}</p><p>Source validity: {readable(prediction.validity)}. This is not a current prediction.</p></div>}
      {prediction.baselineExplanation && <p className="ckd-baseline-note">{prediction.baselineExplanation}</p>}
      {hasForecast && prediction.uncertainty && <p>Internal research band: {number(prediction.uncertainty.low)}–{number(prediction.uncertainty.high)} {prediction.unit}. {readable(prediction.uncertainty.method)}; patient-level clinical coverage is not established.</p>}
      {(hasForecast || hasScore) && <small>{prediction.model?.method} · {prediction.model?.algorithm} · model {prediction.model?.modelVersion}<br />Evaluated {date(prediction.evaluatedAt)} · {readable(prediction.validity)}</small>}
      {(hasForecast || hasScore) && <details className="ckd-attribution"><summary>Factors associated with this model output</summary>
        <p>Contribution unit: {prediction.attribution?.contribution_unit ?? "Not applicable to this baseline"}. Association, not causation or a treatment effect.</p>
        {prediction.attribution?.top_factors?.length ? <ul>{prediction.attribution.top_factors.slice(0, 5).map(f => <li key={f.feature}><strong>{f.feature.replaceAll("_", " ")}</strong>: {number(f.value)}; contribution {f.contribution == null ? "not attributed (baseline)" : signed(f.contribution)} {prediction.attribution?.contribution_unit}{f.imputed ? "; imputed from training data" : ""}</li>)}</ul> : <p>No supported model attribution is available.</p>}
        <p>Imputed predictors: {prediction.dataQuality?.imputed_features?.join(", ") || "None recorded"}</p>
      </details>}
    </section>
    {verification && prediction.sourcePredictionId && <section className="ckd-verification-block" aria-label="Forecast versus observed result">
      <strong>Forecast versus next observed result</strong><p>{readable(verification.status)}</p>
      {verification.status === "COMPARED" && <><dl className="ckd-result-metrics">
        <div><dt>Actual result</dt><dd>{number(verification.actualValue)} {verification.unit}</dd></div>
        {verification.absoluteError != null && <div><dt>Absolute forecast error</dt><dd>{number(verification.absoluteError)} {verification.errorUnit}</dd></div>}
        {verification.predictedValue != null && <div><dt>Saved forecast</dt><dd>{number(verification.predictedValue)} {verification.unit}</dd></div>}
        {verification.observedEvent != null && <div><dt>Observed potassium ≥5.5</dt><dd>{verification.observedEvent ? "Yes" : "No"}</dd></div>}
      </dl><p>{date(verification.actualAt)} · {number(verification.elapsedDays)} days from origin · {readable(verification.comparisonMode)}</p></>}
      <p>{verification.reason}</p><small>{verification.meaning}</small>
    </section>}
    {(prediction.verificationHistory?.length ?? 0) > 1 && <details className="ckd-attribution"><summary>Saved forecast comparisons ({prediction.verificationHistory!.length}, latest 10)</summary><ul>{prediction.verificationHistory!.map(item => <li key={item.predictionId}><strong>Origin {date(item.originAt)}</strong><br />{readable(item.verification.status)} · {item.verification.actualValue != null ? `actual ${number(item.verification.actualValue)} ${item.verification.unit ?? ""}` : item.verification.reason}{item.verification.absoluteError != null && <span> · absolute error {number(item.verification.absoluteError)} {item.verification.errorUnit}</span>}<small>Prediction {item.predictionId} · evaluated {date(item.evaluatedAt)}</small></li>)}</ul></details>}
  </div>;
}
