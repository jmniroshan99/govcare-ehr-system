import { ckdDate, measurement, clinicalText, reviewFindings } from "../../lib/ckdDisplay";
import { matchesFilter, type Filter, type RiskSummary } from "../../lib/ckdRiskSummary";
import { useMemo, useState, type ReactNode } from "react";
import { CircleCheck, CircleMinus, Plus, ChevronDown, LayoutGrid, Activity, BrainCircuit, Check, Circle, Clock3, Droplets, Info, Stethoscope, TriangleAlert, Gauge, ClipboardList } from "lucide-react";
import { Button } from "../ui/button";
import type { RenalDataAction, RenalModuleKey, RenalPredictiveIntelligence } from "../../services/renalIntelligenceService";
import "./ckd-related-clinical-dashboard.css";
import { ClinicalResultDetails } from "./ClinicalResultDetails";

import { makeCards, riskRows, type EvidenceItem, type TrendPoint } from "./ckdRiskRows";

const format = (value: number | null | undefined, digits = 2) => typeof value === "number" && Number.isFinite(value)
  ? value.toLocaleString(undefined, { maximumFractionDigits: digits }) : "Not recorded";
function TrendChart({ points, label, emptyMessage }: { points?: TrendPoint[]; label: string; emptyMessage: string }) {
  const valid = (points ?? []).filter(point => Number.isFinite(point.value) && Number.isFinite(Date.parse(point.observedAt))).sort((a,b)=>Date.parse(a.observedAt)-Date.parse(b.observedAt)).slice(-8);
  if (valid.length < 2) return <div className="ckd-risk-trend-empty"><Clock3 size={14} />{emptyMessage}</div>;
  const values = valid.map(point => point.value), low = Math.min(...values), high = Math.max(...values), spread = Math.max(high - low, 1e-9);
  const firstAt=Date.parse(valid[0].observedAt), elapsed=Math.max(Date.parse(valid[valid.length-1].observedAt)-firstAt,1);
  const coords = valid.map(point => `${8 + (Date.parse(point.observedAt)-firstAt) * 204 / elapsed},${47 - ((point.value - low) / spread) * 38}`);
  return <svg className="ckd-risk-trend" viewBox="0 0 220 56" role="img" aria-label={`${label} measured trend, ${valid.length} dated results`}>
    <path d="M7 50 H213" className="ckd-risk-trend-axis"/><polyline points={coords.join(" ")} className="ckd-risk-trend-line" />
    {coords.map((point, index) => <circle key={index} cx={point.split(",")[0]} cy={point.split(",")[1]} r="2.8" className="ckd-risk-trend-point"><title>{ckdDate(valid[index].observedAt)} · {format(valid[index].value)}</title></circle>)}
  </svg>;
}

function EvidenceList({ items }: { items: EvidenceItem[] }) {
  return <ul className="ckd-risk-evidence">{items.map(item => <li key={item.key} data-available={item.available}>
    {item.available ? <Check size={14} aria-hidden="true" /> : <Circle size={14} aria-hidden="true" />}
    <span><strong>{item.label}</strong>{item.value && <b>{item.value}</b>}{item.detail && <small>{item.detail}</small>}
      {item.state === "STALE" && <small>Historical measurement; verify current status.</small>}</span>
  </li>)}</ul>;
}

const filters = [
  ["All",LayoutGrid],["Urgent",TriangleAlert],["Abnormal",Activity],["Normal",CircleCheck],["Missing data",Clock3]
] as const;
const statusIcons={urgent:TriangleAlert,abnormal:Activity,normal:CircleCheck,missing:Clock3,monitor:Info,unavailable:CircleMinus};

function RiskCard({id,title,icon:Icon,value,summary,children,canWrite,onAdd,hidden}:{
  id:string; title:string; icon:typeof Droplets; value:string; summary:RiskSummary; children:ReactNode;
  canWrite:boolean; onAdd:()=>void; hidden:boolean;
}) {
  const Status=statusIcons[summary.tone];
  return <article className="ckd-risk-card" aria-label={title} hidden={hidden} data-disease={id} data-tone={summary.tone}>
    <header className="ckd-risk-card-header">
      <span className="ckd-glyph"><Icon size={19} aria-hidden/></span><h4>{title}</h4>
      <span className="ckd-risk-status"><Status size={14} aria-hidden/>{summary.badge}</span>
    </header>
    <div className="ckd-reading">
      <strong>{value}</strong>
      {summary.date&&<time dateTime={summary.date}>{ckdDate(summary.date)}</time>}
    </div>
    {summary.historical&&<b className="ckd-caution">Historical result · Verify current status</b>}
    {!summary.date&&!summary.historical&&["anemia","hyperkalemia","dialysisAdequacy","renalDeterioration","progression","egfr","systolic"].includes(id)&&!value.toLowerCase().includes("unavailable")&&<small>Collection date unverified</small>}
    <p className="ckd-reason">{summary.reason}</p>
    {summary.tone==="urgent"&&<b className="ckd-verify">Verify source promptly and arrange clinical review.</b>}
    {summary.alert&&<p className="ckd-caution">{summary.alert}</p>}
    {summary.pairCount!=null&&summary.pairCount<2&&<div className="ckd-pair">
      <span aria-hidden><i data-filled={summary.pairCount===1}/><i/></span>{summary.pairCount} of 2 dated results
    </div>}
    {summary.forecast&&<small className="ckd-forecast-label">{summary.forecast}</small>}
    <div className="ckd-card-tools">
      {summary.missing&&(canWrite?
        <button type="button" onClick={onAdd}><Plus size={15}/>Add missing data</button>:
        <small>Read-only</small>)}
      <details className="ckd-risk-details" onToggle={event=>{
        if(event.currentTarget.open)event.currentTarget.closest("article")?.scrollIntoView({block:"start"});
      }}>
        <summary>View details <ChevronDown size={15}/></summary>
        <div className="ckd-risk-details-body">{children}</div>
      </details>
    </div>
  </article>;
}

export function CkdRelatedClinicalDashboard({ onMissing, data, canWrite, busyModel, onAction, onRun, onShowTimeline, onGenerateReport }: {
  onMissing:()=>void; data: RenalPredictiveIntelligence; canWrite: boolean; busyModel: string | null;
  onAction: (action: RenalDataAction, module?: RenalModuleKey) => void; onRun: (moduleKey: RenalModuleKey) => void;
  onShowTimeline: () => void; onGenerateReport?: (clinicalSnapshotId?:string) => void;
}) {
  const [filter,setFilter]=useState<Filter>("All");
  const findings=useMemo(()=>reviewFindings(data),[data]);
  const cards=useMemo(()=>riskRows(data,findings),[data,findings]);
  const add=(summary:RiskSummary,moduleKey?:RenalModuleKey)=>{
    if(!canWrite)return;
    const action=summary.action;
    if(!action)return onMissing();
    if(action.focusKey==="diabetes_status"||action.focusKey?.startsWith("trend:")||
       ["ADD_CLINICAL_HISTORY","ADD_LAB_RESULT","VERIFY_DIALYSIS_STATUS","OPEN_CLINICAL_RECORD"].includes(action.type)){
      onAction(action,moduleKey);
    }else onMissing();
  };
  const hiddenUrgent=cards.filter(c=>c.summary.tone==="urgent"&&!matchesFilter(c.summary,filter));
  return <section className="ckd-related-dashboard" tabIndex={-1} aria-labelledby="ckd-related-title">
    <header className="ckd-related-header">
      <h3 id="ckd-related-title">Related clinical risks</h3>
      <div className="ckd-related-header-actions">
        <small>{ckdDate(data.generatedAt)}</small>
        <Button variant="outline" onClick={onMissing}><ClipboardList size={15}/>Review missing data</Button>
        {onGenerateReport&&<Button variant="outline" onClick={()=>onGenerateReport(data.snapshotId)}>Generate 2-Page PDF</Button>}
      </div>
    </header>
    <div className="ckd-review-priorities" aria-label="Filter clinical assessments" role="group">
      {filters.map(([name,Icon])=><button key={name} type="button" aria-pressed={filter===name}
        data-filter={name} onClick={()=>setFilter(name)}><Icon aria-hidden size={16}/>{name}
        <b>{cards.filter(c=>matchesFilter(c.summary,name)).length}</b></button>)}
    </div>
    {hiddenUrgent.length>0&&<button type="button" className="ckd-urgent-link" onClick={()=>setFilter("Urgent")}>
      <TriangleAlert size={18}/>Urgent review · {hiddenUrgent.map(c=>c.summary.reason).join(" · ")} · Show urgent
    </button>}
    {!cards.some(card=>matchesFilter(card.summary,filter))&&<p className="ckd-no-matches" role="status">
      No assessments match this filter. <button type="button" onClick={()=>setFilter("All")}>Show all</button>
    </p>}
    <div className="ckd-related-grid" tabIndex={-1}>{cards.map(card=>{
      const {summary}=card, hidden=!matchesFilter(summary,filter);
      if("kind" in card)return <MeasurementCard key={card.kind} data={data} label={card.title} value={card.value} kind={card.kind} summary={summary}
        hidden={hidden} canWrite={canWrite} onAdd={()=>add(summary)}/>;
      const percent=card.totalCount?Math.round(card.availableCount*100/card.totalCount):0;
      const module = card.moduleKey ? data[card.moduleKey] : undefined;
      const research = module?.researchReadiness ?? module?.readiness;
      const canRun = Boolean(module?.modelKey && module.canRun && research?.ready && canWrite && !busyModel);
      const a=card.assessment,delta=a?.measuredChange,threshold=a?.clinicalSignal?.threshold;
      const predictionStatus=a?.prediction?.reason??research?.resultTitle??"No supported forecast";
      return <RiskCard key={card.key} id={card.key} title={card.title} value={card.value} icon={card.icon}
        summary={summary} hidden={hidden} canWrite={canWrite} onAdd={()=>add(summary,card.moduleKey)}>
        <h5>{card.currentLabel} · {card.status}</h5>
        {findings.filter(f=>f.module===(card.moduleKey??"cardiovascularMonitoring")).map(f=>
          <p key={f.finding+f.sourceSnapshot}>{f.finding} · {f.priority.replaceAll("_"," ")} · {f.evidenceQuality?.replaceAll("_"," ")}</p>)}
        {threshold!=null&&threshold>0&&a?.currentValue!=null&&<div className="ckd-reference">
          Reference threshold {threshold} {a.unit}
          <div><i style={{left:Math.min(100,Math.max(0,50*a.currentValue/threshold))+"%"}} title={card.currentValue}/></div>
        </div>}
        {delta?.ready&&<p>{delta.historicalPair?"Historical pair · ":""}Previous {measurement(card.key==="hyperkalemia"?"potassium":card.key==="anemia"?"hemoglobin":card.key==="dialysisAdequacy"?"urr":"creatinine",delta.previousValue)} {delta.unit}
        {delta.absoluteChange!=null&&<> · Δ {delta.absoluteChange.toFixed(2)} {delta.unit==="%"?"pp":delta.unit}</>}
        {delta.percentChange!=null&&<> ({delta.percentChange.toFixed(2)}%)</>}</p>}
        <TrendChart points={card.trend} label={card.title} emptyMessage={card.trendMessage ?? "No dated trend is available yet."} />
        {card.totalCount>0&&<div className="ckd-risk-readiness"><div><span>Recorded-input coverage</span><strong>{card.availableCount} of {card.totalCount} <small>listed inputs recorded · {percent}% coverage</small></strong></div>
          <div className="ckd-risk-progress" role="progressbar" aria-label={`${card.title} recorded-input coverage`} aria-valuemin={0} aria-valuemax={100} aria-valuenow={percent}>
            <span style={{ width: `${percent}%` }} /></div>
        </div>}
        {canRun && <Button variant="outline" onClick={() => onRun(card.moduleKey!)}>Run research prediction</Button>}
        <p className="ckd-risk-message">{clinicalText(card.message)}</p>
        {card.key === "dialysisAdequacy" && <p className="ckd-risk-formula">{card.formula}</p>}
        {(card.key==="renalDeterioration"||card.key==="progression")&&<Button variant="outline" onClick={onShowTimeline}>View dated renal timeline</Button>}
        {canWrite&&["anemia","hyperkalemia","dialysisAdequacy"].includes(card.key)&&<Button variant="outline"
          onClick={()=>onAction(card.key==="dialysisAdequacy"?{type:"ADD_LAB_RESULT",focusKey:"urea_pre",label:"Add session"}:
            {type:"ADD_CLINICAL_HISTORY",focusKey:card.key==="anemia"?"hemoglobin":"potassium",label:"Add measurement"},card.moduleKey)}>Add verified result</Button>}
        <p className="ckd-risk-prediction-readiness"><BrainCircuit size={13} /><span>Prediction readiness: <b>{predictionStatus}</b></span></p>
        <div className="ckd-risk-quality"><strong>Evidence quality</strong><span>{card.assessment?.evidenceQuality?.status.replaceAll("_"," ").toLowerCase()??"Not assessed"}</span>{card.assessment?.evidenceQuality?.warnings.slice(0,2).map((warning,i)=><p key={i}>{clinicalText(warning)}</p>)}</div>
        <ClinicalResultDetails assessment={card.assessment} />
          <h5>Input parameters</h5><EvidenceList items={card.evidence} />
            {card.missing.length > 0 && <><h5>Missing parameters</h5><p>{card.missing.join(" · ")}</p></>}
            <h5>Why this result?</h5><p>{clinicalText(card.explanation[0] ?? card.message)}</p>
            {card.explanation.length > 1 && <ul>{card.explanation.slice(1).map((item, i) => <li key={`${i}-${item}`}>{clinicalText(item)}</li>)}</ul>}
            <h5>Source evidence and quality</h5><ul>{card.assessment?.explanation?.evidence.map((item,i)=><li key={`${item.sourceId}-${item.key}-${i}`}>{item.label}: {format(item.value)} {item.unit} · {item.observedAt?ckdDate(item.observedAt):"Measurement date unverified"}<small>Source {item.source} / {item.sourceId}</small></li>)}</ul>
            {card.assessment?.evidenceQuality?.warnings.map((warning,i)=><p className="ckd-risk-note" key={i}>{warning}</p>)}
            {card.assessment?.bloodPressurePair&&!card.assessment.bloodPressurePair.verified&&<p className="ckd-risk-note">{card.assessment.bloodPressurePair.reason}. No paired blood-pressure value is calculated.</p>}
            {card.assessment?.prognosticClassification&&<><h5>Separate GFR/albuminuria classification</h5><p>{card.assessment.prognosticClassification.category?`${card.assessment.prognosticClassification.gCategory} / ${card.assessment.prognosticClassification.aCategory}: ${card.assessment.prognosticClassification.category}`:"GFR/albuminuria classification unavailable"}</p><p>{card.assessment.prognosticClassification.limitation}</p></>}
            {card.key === "anemia" && <><h5>Supporting investigations (outside Hb coverage)</h5><ul>{card.assessment?.supportingInvestigations?.map(item=><li key={item.key}>{item.measurement?.label??item.key}: {item.available?`${format(item.measurement?.value)} ${item.measurement?.unit??""}`:"Not linked / required source review"}</li>)}</ul><p className="ckd-risk-note">Hemoglobin alone does not establish iron deficiency. Verify the population pathway, investigations and documented treatment context with the nephrologist.</p>
              <Button variant="outline" onClick={() => onAction({ type: "OPEN_CLINICAL_RECORD", label: "Review source clinical record", focusKey: null }, "anemia")}>Review source clinical record</Button></>}
            {module && <><h5>Model information</h5><p>{module.model ?? "Clinical monitoring rules"} · {module.modelVersion ?? data.ruleVersion} · {module.validationStatus?.replaceAll("_", " ")}</p>
              {module.modelKey && <p>Research forecast readiness: {research?.ready ? "Eligible" : "Not ready"}. Eligibility is separate from clinical data completeness.</p>}
              {module.clinicianReview?.clinical_note && <><h5>Clinician notes</h5><p>{module.clinicianReview.clinical_note}</p></>}
              <p>Review status: {(module.moduleReviewState??card.assessment?.review?.status??"Unavailable").replaceAll("_"," ").toLowerCase()}{module.moduleReviewVersion!=null?" · version "+module.moduleReviewVersion:""}</p>
              <Button variant="outline" disabled={!canWrite} onClick={()=>onAction({type:"REVIEW_MODULE",label:"Review assessment and record plan",focusKey:null},card.moduleKey)}>Review assessment and record plan</Button>
            </>}
            <h5>Rule identity and reference</h5><p>{card.assessment?.rule?.id??card.assessment?.method} · {card.assessment?.rule?.version??card.assessment?.ruleVersion}</p><p>{card.assessment?.rule?.thresholdPolicy}</p>{card.assessment?.rule?.sources.map(source=><a href={source} target="_blank" rel="noreferrer" key={source}>Clinical reference</a>)}<p>{card.assessment?.rule?.localApproval}</p>
            {card.assessment?.prediction&&<><h5>Future output and attribution</h5><p>{card.assessment.prediction.outcome} · {card.assessment.prediction.horizon}</p><p>{card.assessment.prediction.baselineExplanation}</p><p>Explanation: {card.assessment.prediction.explanationMethod}. Contribution units: {card.assessment.prediction.attribution?.contribution_unit??"Not applicable / not established"}.</p>{card.assessment.prediction.attribution?.top_factors?.length? <ul>{card.assessment.prediction.attribution.top_factors.map((factor,i)=><li key={`${factor.feature}-${i}`}>{factor.feature}: recorded value {format(factor.value)}; contribution {factor.contribution==null?"Not attributed (baseline)":format(factor.contribution,4)} {card.assessment?.prediction?.attribution?.contribution_unit??""}{factor.imputed?"; training-only imputation used":""}. Association, not causation.</li>)}</ul>:<p>No model attribution is available for this result.</p>}<p>Imputed predictors: {card.assessment.prediction.dataQuality?.imputed_features?.join(", ")||"None recorded"}</p><p>{card.assessment.prediction.uncertainty?`Internal research interval: ${format(card.assessment.prediction.uncertainty.low)} to ${format(card.assessment.prediction.uncertainty.high)} ${card.assessment.prediction.unit}; ${card.assessment.prediction.uncertainty.method}. Clinical coverage is not established.`:"A supported prediction interval is not available."}</p><p>Artifact revision: {card.assessment.prediction.artifactRevision??"Not recorded"}</p></>}
            {card.key === "cardiovascular" && <><h5>Model information</h5><p>No reviewed cardiovascular equation is installed. No cardiovascular probability or AI estimate is generated.</p><p>Required model context extends beyond these fields and includes sex, cholesterol, smoking status and treatment context.</p></>}
      </RiskCard>;
    })}</div>
  </section>;
}

function MeasurementCard({data,label,value,kind,summary,hidden,canWrite,onAdd}:{
  data:RenalPredictiveIntelligence;label:string;value:string;kind:"egfr"|"systolic";summary:RiskSummary;hidden:boolean;canWrite:boolean;onAdd:()=>void;
}){
  const bp=kind==="systolic", pair=data.cardiovascularMonitoring?.bloodPressurePair;
  const Icon=bp?Gauge:Stethoscope;
  const source=bp?pair?.systolic:data.clinicalFeatureData?.current.egfr;
  const history=data.renalTimeline?.series[kind]??[];
  const records=bp&&!history.length?(data.clinicalFeatureData?.history[kind]??[]).filter(p=>p.available&&p.state!=="EXCLUDED"):history.filter(p=>p.included);
  const points=records.filter(p=>p.sourceVerified&&p.value!=null&&p.observedAt&&p.unit===source?.unit&&(p.sampleContext??"")===(source?.sampleContext??""))
    .map(p=>({value:p.value!,observedAt:p.observedAt!}));
  return <RiskCard id={kind} title={label} icon={Icon} value={value??"Unavailable"} summary={summary}
    hidden={hidden} canWrite={canWrite} onAdd={onAdd}>
    <p>{bp?pair?.reason:data.currentRenalStatus?.stage}</p>
    {points.length>1&&bp&&<small>Systolic pressure · mmHg</small>}
    <TrendChart points={points} label={bp?"Systolic pressure":label} emptyMessage="Two verified comparable dated results required."/>
    <p>{bp?"Separate systolic and diastolic records are not combined.":data.currentRenalStatus?.basis}</p>
    <h5>Clinical evidence</h5>
      {(bp?[pair?.systolic,pair?.diastolic]:[source]).map(item=>item&&<p key={item.key}>{item.label} · {item.available?measurement(item.key,item.value)+" "+item.unit:"Unavailable"} · {ckdDate(item.observedAt)} · {item.source} / {item.sourceId}</p>)}
  </RiskCard>;
}

export function ClinicalExplanation({data}:{data:RenalPredictiveIntelligence}){
  const cards=makeCards(data);
  return <details className="sri-renal-sources ckd-related-why">
    <summary>Why this result?</summary>
    {cards.map(card=><section key={card.key}>
      <h4>{card.title} · {card.status}</h4>
      <p>{clinicalText(card.explanation[0]??card.message)}</p>
      {card.assessment?.measuredChange?.ready&&<p>Historical change · {format(card.assessment.measuredChange.previousValue)} → {format(card.assessment.measuredChange.currentValue)} {card.assessment.measuredChange.unit} · {clinicalText(card.assessment.measuredChange.meaning)}</p>}
      {!!card.missing.length&&<p>Missing information · {card.missing.join(", ")}</p>}
      <details><summary>Clinical evidence and technical details</summary>
        <EvidenceList items={card.evidence}/>
        <p>{card.assessment?.explanation?.ruleId??"Rule unavailable"} · {card.assessment?.explanation?.version??"Version unavailable"}</p>
      </details>
    </section>)}
    <p>Recorded severity, measured changes, forecasts and input coverage are separate. No combined disease probability is calculated.</p>
  </details>;
}
