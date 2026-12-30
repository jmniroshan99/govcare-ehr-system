import { ckdDate, measurement, clinicalText, promptPriority, reviewFindings } from "../../lib/ckdDisplay";
import { useMemo, useRef } from "react";
import { Activity, BrainCircuit, Check, Circle, Clock3, Droplets, HeartPulse, Info, Stethoscope, TriangleAlert, Waves, Gauge, ChartNoAxesCombined, ShieldCheck, ScanLine, ClipboardList } from "lucide-react";
import { Button } from "../ui/button";
import type { RenalDataAction, RenalModuleKey, RenalPredictiveIntelligence, ClinicalMappedAssessment } from "../../services/renalIntelligenceService";
import "./ckd-related-clinical-dashboard.css";
import { ClinicalResultDetails } from "./ClinicalResultDetails";

type DashboardCardKey = "anemia" | "hyperkalemia" | "dialysisAdequacy" | "renalDeterioration" | "cardiovascular" | "progression" | "kidneyFailureStatus";
type EvidenceItem = { key: string; label: string; available: boolean; value?: string; detail?: string; state?: string };
type TrendPoint = { observedAt: string; value: number };
type DashboardCard = {
  key: DashboardCardKey; title: string; icon: typeof Droplets; status: string; tone: string; availableCount: number; totalCount: number;
  currentLabel: string; currentValue: string; message: string; explanation: string[]; evidence: EvidenceItem[]; missing: string[];
  assessment?: ClinicalMappedAssessment; trend?: TrendPoint[]; trendMessage?: string; formula?: string; moduleKey?: RenalModuleKey; actionLabel: string;
};

const format = (value: number | null | undefined, digits = 2) => typeof value === "number" && Number.isFinite(value)
  ? value.toLocaleString(undefined, { maximumFractionDigits: digits }) : "Not recorded";
const makeCards = (data: RenalPredictiveIntelligence): DashboardCard[] => {
  const definitions: Array<{key:DashboardCardKey;source:RenalModuleKey|"cardiovascularMonitoring";title:string;icon:typeof Droplets;tone:string;label:string;action:string}> = [
    {key:"anemia",source:"anemia",title:"Hemoglobin Assessment",icon:Droplets,tone:"anemia",label:"Recorded hemoglobin",action:"Review hemoglobin evidence"},
    {key:"hyperkalemia",source:"hyperkalemia",title:"Potassium Assessment",icon:Activity,tone:"hyperkalemia",label:"Recorded potassium",action:"Verify potassium evidence"},
    {key:"dialysisAdequacy",source:"dialysisAdequacy",title:"Dialysis Adequacy",icon:Waves,tone:"dialysis",label:"Measured URR",action:"Complete session evidence"},
    {key:"renalDeterioration",source:"renalTrajectory",title:"Creatinine change",icon:ChartNoAxesCombined,tone:"renal",label:"Recorded creatinine",action:"View dated renal timeline"},
    {key:"progression",source:"renalDeterioration",title:"Renal progression",icon:ScanLine,tone:"renal",label:"Dated creatinine change",action:"View dated renal timeline"},
    {key:"kidneyFailureStatus",source:"kidneyFailureStatus",title:"Kidney failure indicators",icon:ShieldCheck,tone:"renal",label:"Recorded status",action:"Review renal evidence"},
    {key:"cardiovascular",source:"cardiovascularMonitoring",title:"Cardiovascular Surveillance",icon:HeartPulse,tone:"cardiovascular",label:"Cardiovascular event risk",action:"Review cardiovascular factors"},
  ];
  return definitions.map(item=>{
    const module=item.source==="cardiovascularMonitoring"?undefined:data[item.source];
    const assessment=item.source==="cardiovascularMonitoring"?data.cardiovascularMonitoring:module?.clinicalAssessment;
    const coverage=assessment?.coverage;
    const evidence:EvidenceItem[]=(coverage?.requiredInputs??assessment?.requirements??[]).filter(r=>r.required).map(r=>({key:r.key,label:r.label,available:r.recorded??r.satisfied,detail:r.detail,state:r.state}));
    const signal=assessment?.clinicalSignal;
    const trend=assessment?.trend;
    const currentValue=item.key==="cardiovascular"?"Not estimated":item.key==="kidneyFailureStatus"?signal?.severity??"Not assessed":
      assessment?.currentValue!=null?measurement(item.key==="anemia"?"hemoglobin":item.key==="hyperkalemia"?"potassium":item.key==="renalDeterioration"?"creatinine":item.key,assessment.currentValue)+" "+(assessment.unit??""):
      item.key==="progression"&&trend?.ready&&trend.absoluteChange!=null?format(trend.absoluteChange)+" "+(trend.unit??""):"Not calculated";
    return {key:item.key,title:item.title,icon:item.icon,tone:item.tone,currentLabel:item.label,currentValue,
      status:signal?.label??assessment?.resultTitle??"Not assessed",availableCount:coverage?.recordedCount??evidence.filter(r=>r.available).length,totalCount:coverage?.requiredCount??evidence.length,
      message:assessment?.message??"Refresh the authorized assessment to review recorded evidence.",explanation:assessment?.explanation?.statements??assessment?.explanations??[],evidence,
      missing:evidence.filter(r=>!r.available).map(r=>r.label),trend:trend?.ready?trend.points?.filter(p=>p.available&&p.value!=null&&p.observedAt).map(p=>({observedAt:p.observedAt!,value:p.value!})):undefined,
      trendMessage:trend?.message??"No supported dated trend is available",formula:assessment?.formula,moduleKey:item.source==="cardiovascularMonitoring"?undefined:item.source,actionLabel:item.action,assessment};
  });
};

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

export function CkdRelatedClinicalDashboard({ onMissing, data, canWrite, busyModel, onAction, onRun, onShowTimeline, onGenerateReport }: {
  onMissing:()=>void; data: RenalPredictiveIntelligence; canWrite: boolean; busyModel: string | null;
  onAction: (action: RenalDataAction, module?: RenalModuleKey) => void; onRun: (moduleKey: RenalModuleKey) => void;
  onShowTimeline: () => void; onGenerateReport?: (clinicalSnapshotId?:string) => void;
}) {
  const cards = useMemo(()=>makeCards(data).sort((a,b)=>priority(a)-priority(b)),[data]), evidenceRefs = useRef<Array<HTMLDetailsElement | null>>([]);
  const actions: Record<DashboardCardKey, { type: RenalDataAction["type"]; focusKey: string | null }> = {
    anemia: { type: "ADD_CLINICAL_HISTORY", focusKey: "hemoglobin" }, hyperkalemia: { type: "ADD_LAB_RESULT", focusKey: "potassium_pre" },
    dialysisAdequacy: { type: "ADD_LAB_RESULT", focusKey: "urea_pre" }, renalDeterioration: { type: "VIEW_HISTORY", focusKey: null },
    progression: {type:"VIEW_HISTORY",focusKey:"creatinine"}, kidneyFailureStatus:{type:"OPEN_CLINICAL_RECORD",focusKey:null},
    cardiovascular: { type: "OPEN_CLINICAL_RECORD", focusKey: null },
  };
  const findings = reviewFindings(data);
  const recorded=cards.reduce((sum,c)=>sum+c.availableCount,0), required=cards.reduce((sum,c)=>sum+c.totalCount,0);
  const urgent=cards.filter(c=>priority(c)===0).length, abnormal=cards.filter(c=>c.assessment?.clinicalSignal?.abnormal).length;
  const complete=cards.filter(c=>c.assessment?.status==="CALCULATED").length;
  const needsData=cards.filter(c=>c.assessment?.status==="INSUFFICIENT_DATA"||c.assessment?.status==="PARTIALLY_CALCULATED").length;
  return <section className="ckd-related-dashboard" tabIndex={-1} aria-labelledby="ckd-related-title">
    <header className="ckd-related-header"><div><h3 id="ckd-related-title">CKD related clinical risks</h3>
      <p>Latest review snapshot · {ckdDate(data.generatedAt)}</p></div>
      <div className="ckd-related-header-actions">
        <Button variant="outline" onClick={onMissing}><ClipboardList size={16}/> Add missing data</Button>
        {onGenerateReport && <Button variant="outline" onClick={()=>onGenerateReport(data.snapshotId)}>Generate report</Button>}</div>
    </header>
    <div className="ckd-totals" aria-label="Clinical findings summary">
      <div><TriangleAlert/><b>{urgent}</b> Urgent</div><div><Activity/><b>{abnormal}</b> Abnormal</div>
      <div><Clock3/><b>{needsData}</b> Need data</div><div><Check/><b>{complete}</b> Calculated</div>
      <div title="Recorded inputs across assessments, including shared measurements"><b>{required?Math.round(100*recorded/required)+"%":"Unavailable"}</b> Input coverage
      {required>0&&<progress aria-label="Recorded inputs" value={recorded} max={required}/>}</div>
    </div>
    <div className="ckd-distribution" role="img" aria-label={complete+" calculated, "+needsData+" incomplete, "+(cards.length-complete-needsData)+" unavailable"}>
      <i style={{flex:complete}}/><i style={{flex:needsData}}/><i style={{flex:cards.length-complete-needsData}}/>
    </div>
    <p className="ckd-related-disclaimer">Urgent and abnormal findings may overlap. Coverage counts recorded inputs across assessments, including shared inputs.</p>
    <section className="ckd-review-priorities" aria-label="Patient review priorities"><h4>Priority findings</h4>
      {!findings.length&&<p>{data.patientReviewSummary?"No flagged findings returned for this snapshot.":"Priority summary unavailable. Check individual assessments."}</p>}
      <ul>{findings.map((finding,index)=>{
        const i=cards.findIndex(c=>(c.moduleKey??"cardiovascularMonitoring")===finding.module);
        const card=cards[i], a=card?.assessment;
        const prompt=finding.priority===promptPriority, Icon=prompt?TriangleAlert:Info;
        return <li key={index} data-urgent={prompt}>
          <Icon size={19}/><div><strong>{finding.finding}</strong>
          <p>{card?.currentValue} · {relevance(a)} · {ckdDate(a?.currentAt??a?.trend?.currentAt)}</p>
          <p>{finding.priority.replaceAll("_"," ").toLowerCase()} · {finding.evidenceQuality?.replaceAll("_"," ").toLowerCase()}</p>
          {card&&<details><summary>Reason and evidence</summary><p>{clinicalText(card.explanation[0]??card.message)}</p>
            <button type="button" onClick={()=>{const node=evidenceRefs.current[i];if(node){node.open=true;node.scrollIntoView();node.querySelector("summary")?.focus({preventScroll:true});}}}>View source evidence →</button></details>}</div>
        </li>;
      })}</ul></section>
    <div className="ckd-related-grid" tabIndex={-1}>{cards.map((card, index) => {
      const Icon = card.icon, percent = card.totalCount ? Math.round(card.availableCount * 100 / card.totalCount) : 0;
      const module = card.moduleKey ? data[card.moduleKey] : undefined;
      const research = module?.researchReadiness ?? module?.readiness;
      const canRun = Boolean(module?.modelKey && module.canRun && research?.ready && canWrite && !busyModel);
      const missingCount = card.missing.length;
      const primaryClick = () => {
        if (card.key === "renalDeterioration"||card.key==="progression") { onShowTimeline(); return; }
        if (card.key === "cardiovascular"||card.key==="kidneyFailureStatus") { const details = evidenceRefs.current[index]; if (details) { details.open = true; details.scrollIntoView({ behavior: "smooth", block: "center" }); details.querySelector("summary")?.focus(); } return; }
        const action = actions[card.key]; onAction({ ...action, label: card.actionLabel }, card.moduleKey);
      };
      const predictionStatus = card.assessment?.prediction?.reason ?? (module?.modelKey ? (research?.ready ? "Research model—validation incomplete" : research?.resultTitle ?? "Requirements pending")
        : card.key === "cardiovascular" ? "No reviewed prediction model installed" : "Clinical monitoring rules; no forecast model");
      const a=card.assessment, delta=a?.measuredChange, threshold=a?.clinicalSignal?.threshold;
      return <article key={card.key} className="ckd-risk-card" data-priority={priority(card)} data-disease={card.tone}>
        <header className="ckd-risk-card-header"><Icon size={21} aria-hidden="true"/><h4>{card.title}</h4></header>
        <span className="ckd-risk-status">{card.status}</span>
        <div className="ckd-risk-current"><span>{card.currentLabel}</span><strong>{card.currentValue}</strong>
          <small>{relevance(a)} · {ckdDate(a?.currentAt??a?.trend?.currentAt)}</small>
        </div>
        {threshold!=null&&threshold>0&&a?.currentValue!=null&&<div className="ckd-reference">
          Reference threshold {threshold} {a.unit}
          <div><i style={{left:Math.min(100,Math.max(0,50*a.currentValue/threshold))+"%"}} title={card.currentValue}/></div>
        </div>}
        {delta?.ready&&<p>{delta.historicalPair?"Historical pair · ":""}Previous {measurement(card.key==="hyperkalemia"?"potassium":card.key==="anemia"?"hemoglobin":card.key==="dialysisAdequacy"?"urr":"creatinine",delta.previousValue)} {delta.unit}
        {delta.absoluteChange!=null&&<> · Δ {delta.absoluteChange.toFixed(2)} {delta.unit==="%"?"pp":delta.unit}</>}
        {delta.percentChange!=null&&<> ({delta.percentChange.toFixed(2)}%)</>}</p>}
        {card.assessment?.clinicalSignal?.reviewPriority==="PROMPT_VERIFICATION_AND_REVIEW"&&<p className="ckd-risk-urgent" role="alert"><Info size={17}/>Prompt verification and clinical review required. This recorded abnormality remains relevant to source review even when prediction is withheld.</p>}
        <TrendChart points={card.trend} label={card.title} emptyMessage={card.trendMessage ?? "No dated trend is available yet."} />
        {card.totalCount>0&&<div className="ckd-risk-readiness"><div><span>Recorded-input coverage</span><strong>{card.availableCount} of {card.totalCount} <small>listed inputs recorded · {percent}% coverage</small></strong></div>
          <div className="ckd-risk-progress" role="progressbar" aria-label={`${card.title} recorded-input coverage`} aria-valuemin={0} aria-valuemax={100} aria-valuenow={percent}>
            <span style={{ width: `${percent}%` }} /></div>
        </div>}
        {canRun && <Button variant="outline" onClick={() => onRun(card.moduleKey!)}>Run research prediction</Button>}
        <p className="ckd-risk-message">{clinicalText(card.message)}</p>
        {card.key === "dialysisAdequacy" && <p className="ckd-risk-formula">{card.formula}</p>}
        <div className="ckd-risk-missing"><strong>{missingCount ? "Missing listed inputs" : "Listed inputs recorded"}</strong>
          <p>{missingCount ? card.missing.slice(0, 3).join(" · ") + (missingCount > 3 ? ` · +${missingCount - 3} more` : "") : "Review source quality and dates."}</p>
        </div>
        <Button className="ckd-risk-action" variant="outline" disabled={!canWrite && ["anemia", "hyperkalemia", "dialysisAdequacy"].includes(card.key)} onClick={primaryClick}>{card.actionLabel}</Button>
        <details className="ckd-risk-details" ref={node => { evidenceRefs.current[index] = node; }}>
          <summary>View clinical evidence</summary>
          <div className="ckd-risk-details-body">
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
          </div>
        </details>
      </article>;
    })}
    <MeasurementCard data={data} kind="egfr"/>
    <MeasurementCard data={data} kind="systolic"/>
    </div>
  </section>;
}

function priority(card:DashboardCard){
  const a=card.assessment, signal=a?.clinicalSignal;
  if(signal?.reviewPriority===promptPriority)return 0;
  if(signal?.abnormal)return 1;
  if(signal?.reviewPriority==="CLINICAL_REVIEW"||signal?.reviewPriority==="SOURCE_VERIFICATION")return 2;
  if(!a||a.status==="INSUFFICIENT_DATA")return 5;
  return signal?.reviewPriority==="ROUTINE_EVIDENCE_REVIEW"?4:3;
}

function relevance(a?:ClinicalMappedAssessment){
  const status=a?.clinicalSignal?.currentRelevance;
  if(a?.evidenceQuality?.evidence?.some(m=>m.state==="STALE"&&m.observedAt===a.currentAt)||status==="HISTORICAL_CURRENT_RELEVANCE_UNVERIFIED"||a?.measuredChange?.historicalPair)return "Historical · verify current status";
  return a?.currentAt||a?.trend?.currentAt?"Recorded":"Source";
}

function MeasurementCard({data,kind}:{data:RenalPredictiveIntelligence;kind:"egfr"|"systolic"}){
  const bp=kind==="systolic", pair=data.cardiovascularMonitoring?.bloodPressurePair;
  const Icon=bp?Gauge:Stethoscope;
  const source=bp?pair?.systolic:data.clinicalFeatureData?.current.egfr;
  const label=bp?"Blood pressure":"Kidney function · eGFR";
  const value=bp?(pair?.verified?pair.value:null):source?.available&&source.value!=null?measurement(kind,source.value)+" "+source.unit:null;
  const history=data.renalTimeline?.series[kind]??[];
  const records=bp&&!history.length?(data.clinicalFeatureData?.history[kind]??[]).filter(p=>p.available&&p.state!=="EXCLUDED"):history.filter(p=>p.included);
  const points=records.filter(p=>p.sourceVerified&&p.value!=null&&p.observedAt&&p.unit===source?.unit&&(p.sampleContext??"")===(source?.sampleContext??""))
    .map(p=>({value:p.value!,observedAt:p.observedAt!}));
  return <article className="ckd-risk-card" data-priority={value?3:5}>
    <header className="ckd-risk-card-header"><Icon/><h4>{label}</h4></header>
    <span className="ckd-risk-status">{bp?pair?.reason??"No paired reading":data.currentRenalStatus?.stage??"Stage unavailable"}</span>
    <div className="ckd-risk-current"><span>{bp?"Paired measurement":"Recorded eGFR"}</span><strong>{value??"Unavailable"}</strong>
      <small>{value?ckdDate(source?.observedAt):"Review source data"}</small></div>
    {points.length>1&&bp&&<small>Systolic pressure · mmHg</small>}
    <TrendChart points={points} label={bp?"Systolic pressure":label} emptyMessage="Two verified comparable dated results required."/>
    <p>{bp?"Separate systolic and diastolic records are not combined.":data.currentRenalStatus?.basis}</p>
    <details className="ckd-risk-details"><summary>View clinical evidence</summary>
      {(bp?[pair?.systolic,pair?.diastolic]:[source]).map(item=>item&&<p key={item.key}>{item.label} · {item.available?measurement(item.key,item.value)+" "+item.unit:"Unavailable"} · {ckdDate(item.observedAt)} · {item.source} / {item.sourceId}</p>)}
    </details>
  </article>;
}

export function ClinicalExplanation({data}:{data:RenalPredictiveIntelligence}){
  const cards=makeCards(data).sort((a,b)=>priority(a)-priority(b));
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
