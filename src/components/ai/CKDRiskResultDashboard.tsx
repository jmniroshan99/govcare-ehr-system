import { useEffect, useRef, useState } from "react";
import { formatResearchScorePercent, researchScorePercent } from "../../lib/researchScorePresentation";
import { ckdDate, measurement, type ReviewSummary } from "../../lib/ckdDisplay";
import "./ckd-summary.css";
import { CkdDoctorReview } from "./CkdDoctorReview";
import { useAuthStore } from "../../stores/authStore";
import { SriLankanRenalPanel } from "./SriLankanRenalPanel";
import { Activity, AlertTriangle, ArrowDownRight, ArrowUpRight, BrainCircuit, CheckCircle2, ChevronDown, ClipboardList, Database, Download, FileText, Info, Printer, ShieldCheck } from "lucide-react";
import { PatientPhoto } from "../patient/PatientPhoto";
import type { AuthorizedPatient } from "../../services/patientService";
import type { CkdPrediction } from "../../services/aiCdssService";
import { calculateAgeYears } from "../../utils/age";
import type { RenalPredictiveIntelligence } from "../../services/renalIntelligenceService";
import { generateCkdReport, previewSavedCkdReport, fetchGeneratedCkdPdf, downloadCkdFile } from "../../services/aiCdssService";

type SourceInfo={source:string;sourceReport?:string;loinc?:string|null;confidence?:number};
type Props={result:CkdPrediction;patient:AuthorizedPatient|null;values:Record<string,number>;sources:Record<string,SourceInfo>};
const LABELS:Record<string,string>={Age:"Age",BMI:"BMI",SystolicBP:"Systolic blood pressure",DiastolicBP:"Diastolic blood pressure",FastingBloodSugar:"Fasting blood sugar",HbA1c:"HbA1c",SerumCreatinine:"Serum creatinine",BUNLevels:"Blood urea nitrogen (BUN)",GFR:"eGFR",ProteinInUrine:"Urine protein",ACR:"Urine albumin/creatinine ratio (ACR)",SerumElectrolytesPotassium:"Serum potassium",HemoglobinLevels:"Hemoglobin",Edema:"Edema",FamilyHistoryKidneyDisease:"Family history of kidney disease",PreviousAcuteKidneyInjury:"Previous acute kidney injury",NSAIDsUse:"NSAID use"};
const UNITS:Record<string,string>={BMI:"kg/m²",SystolicBP:"mmHg",DiastolicBP:"mmHg",FastingBloodSugar:"mg/dL",HbA1c:"%",SerumCreatinine:"mg/dL",BUNLevels:"mg/dL",GFR:"mL/min/1.73m²",ProteinInUrine:"mg/dL",ACR:"mg/g",SerumElectrolytesPotassium:"mmol/L",HemoglobinLevels:"g/dL"};
const THEMES={LOW:{label:"Low model band",text:"text-success",border:"border-success-border",bg:"bg-success-surface",stroke:"var(--tone-success-text)"},MODERATE:{label:"Moderate model band",text:"text-warning",border:"border-warning-border",bg:"bg-warning-surface",stroke:"var(--tone-warning-text)"},HIGH:{label:"High model band",text:"text-orange",border:"border-orange-border",bg:"bg-orange-surface",stroke:"var(--tone-orange-text)"},URGENT_REVIEW:{label:"Urgent review",text:"text-danger",border:"border-danger-border",bg:"bg-danger-surface",stroke:"var(--tone-danger-text)"}} as const;
const up=(d:string)=>d.toUpperCase().includes("INCREASE");
const down=(d:string)=>d.toUpperCase().includes("REDUCE")||d.toUpperCase().includes("DECREASE");
const displayValue=(k:string,v:number)=>["Edema","FamilyHistoryKidneyDisease","PreviousAcuteKidneyInjury","NSAIDsUse"].includes(k)?(v===1?"Yes":"No"):`${measurement(k,v)}${UNITS[k]?` ${UNITS[k]}`:""}`;
function Gauge({value,stroke}:{value:number;stroke:string}){
 const pct=researchScorePercent(value), label=formatResearchScorePercent(value);
 return <div className="ckd-score-ring" data-available={pct!=null} role="img" aria-label={"CKD screening model score "+label} title={label}>
  <svg viewBox="0 0 128 128" aria-hidden="true" fill="none" strokeWidth="9">
   <circle cx="64" cy="64" r="56" stroke="var(--border-color)"/>
   {pct!=null&&<circle key={pct} cx="64" cy="64" r="56" stroke={stroke} pathLength="100" strokeDasharray="100" strokeDashoffset={100-pct} transform="rotate(-90 64 64)"/>}
  </svg>
  <b>{label}</b>
 </div>
}
function Factor({f}:{f:CkdPrediction["importantFactors"][number]}){const inc=up(f.direction),dec=down(f.direction);return <div className={`rounded-xl border p-3 ${inc?"border-danger-border bg-danger-surface":dec?"border-success-border bg-success-surface":"border-info-border bg-info-surface"}`}><div className="flex gap-3"><div className={`h-fit rounded-lg p-2 ${inc?"bg-danger-surface text-danger":dec?"bg-success-surface text-success":"bg-info-surface text-info"}`}>{inc?<ArrowUpRight className="h-4 w-4"/>:dec?<ArrowDownRight className="h-4 w-4"/>:<Activity className="h-4 w-4"/>}</div><div><p className="font-semibold text-foreground">{LABELS[f.feature]??f.feature}</p><p className="mt-1 text-lg font-bold text-foreground">{displayValue(f.feature,f.value)}</p><p className={`mt-1 text-xs font-bold uppercase ${inc?"text-danger":dec?"text-success":"text-info"}`}>{inc?"Increases model prediction":dec?"Decreases model prediction":"Model contribution"}</p>{f.explanation&&<p className="mt-2 text-xs leading-5 text-muted-foreground">{f.explanation}</p>}</div></div></div>}
export function CKDRiskResultDashboard({result,patient,values,sources}:Props){
const profile=useAuthStore(state=>state.profile);
const doctorCanReview=profile?.role==="doctor" && profile.permissions?.some(p=>["*","CONSULTATION_UPDATE","CONSULTATION_CREATE"].includes(p));
const [exporting,setExporting]=useState(false),[exportError,setExportError]=useState("");
const exportOperation=useRef<AbortController|null>(null);
useEffect(()=>{
 setExporting(false);setExportError("");
 return ()=>{exportOperation.current?.abort();exportOperation.current=null;};
},[result.patientId,result.predictionId,patient?.id,patient?.hospital_id]);
const exportReport=async(clinicalSnapshotId?:string, snapshot?:RenalPredictiveIntelligence)=>{
 if(exportOperation.current)return;
 const operation=new AbortController();exportOperation.current=operation;setExporting(true);setExportError("");
 try{
 if(snapshot && (!patient || patient.id!==result.patientId || snapshot.patientId!==patient.id ||
    (patient.hospital_id && snapshot.hospitalId!==patient.hospital_id) || !snapshot.canReview ||
    !clinicalSnapshotId || snapshot.snapshotId!==clinicalSnapshotId ||
    (snapshot.clinicalFeatureData?.latestAssessmentId && snapshot.clinicalFeatureData.latestAssessmentId!==result.predictionId))){
   throw new Error("These clinical results do not match this assessment. Refresh and open the matching assessment.");
 }
 const saved=await generateCkdReport(result.predictionId,operation.signal,clinicalSnapshotId?{clinicalSnapshotId}:undefined);if(operation.signal.aborted)return;
 if(saved.patientId!==result.patientId||saved.assessmentId!==result.predictionId)throw new Error("Report patient and assessment association could not be verified.");
 if(snapshot){
   const {ckdReportZip}=await import("./ckdReportZip");
   const pdf=await fetchGeneratedCkdPdf(saved,operation.signal);
   const archive=await ckdReportZip(result,snapshot,pdf);
   operation.signal.throwIfAborted();
   downloadCkdFile(archive,"GovCare-CKD-results.zip");
 }else previewSavedCkdReport(saved);
 }
 catch(e){if(!operation.signal.aborted)setExportError(e instanceof Error?e.message:"Unable to generate the saved CKD PDF report.");}
 finally{if(exportOperation.current===operation){exportOperation.current=null;setExporting(false);}}
};
const [review,setReview]=useState<ReviewSummary>();
const t=THEMES[result.riskCategory]??{label:"Band unavailable",text:"text-muted-foreground",stroke:"var(--text-secondary)"};
const conf=researchScorePercent(result.confidence),StatusIcon=result.riskCategory==="URGENT_REVIEW"?AlertTriangle:ClipboardList;
const inc=result.importantFactors.filter(f=>up(f.direction)),dec=result.importantFactors.filter(f=>down(f.direction)),other=result.importantFactors.filter(f=>!up(f.direction)&&!down(f.direction)),created=ckdDate(result.createdAt);
return <section tabIndex={-1} className="ckd-result-print rounded-2xl border border-info-border bg-surface" aria-label="CKD AI risk assessment result">
<div className="border-b border-info-border bg-gradient-to-r from-info-surface via-accent-surface to-transparent p-5"><div className="flex flex-wrap items-center justify-between gap-4"><div className="flex items-center gap-4"><img className="hidden print:block w-12" src="/ministry-health-logo.png" alt="Ministry of Health"/>{patient&&<PatientPhoto src={patient.profile_photo_url} name={patient.full_name??"Patient"} alt={`Profile photo of ${patient.full_name??"patient"}`} className="h-16 w-16 rounded-full border-2 border-info-border bg-info-surface" fallbackClassName="font-bold text-info"/>}<div><p className="flex items-center gap-2 text-xs font-bold uppercase tracking-[.15em] text-info"><BrainCircuit className="h-4 w-4"/>CKD AI Risk Assessment</p><h2 className="mt-1 text-xl font-bold text-foreground">{patient?.full_name??"Selected patient"}</h2><p className="text-sm text-muted-foreground">{patient?.patient_no??"No patient number"}{patient?.date_of_birth?` · DOB ${patient.date_of_birth} · Age ${calculateAgeYears(patient.date_of_birth)??"N/A"}`:""}</p></div></div><div className="text-right text-xs text-muted-foreground"><p>Assessment: {created}</p></div></div></div>
<div className="ckd-score-grid">
 <article>
  <h3><svg aria-hidden="true" width="24" height="24" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.7"><path d="M10 9C13 2 4 1 2 9s5 12 7 7c1-3-3-4 1-7ZM14 9C11 2 20 1 22 9s-5 12-7 7c-1-3 3-4-1-7ZM8 12q3 0 3 5v5M16 12q-3 0-3 5v5"/></svg> CKD screening score</h3>
  <div className="ckd-screening"><Gauge value={result.probability} stroke={t.stroke}/>
   <div><b className={t.text}>{t.label}</b><p>Model Score (%)</p></div>
  </div>
 </article>
 <article>
  <h3><BrainCircuit/> Selected-class model score</h3>
  <strong className="text-info">{formatResearchScorePercent(result.confidence)}</strong>
  {conf!=null&&<div className="ckd-segments" role="meter" aria-label="Selected-class model score" aria-valuenow={conf} aria-valuemin={0} aria-valuemax={100} title={formatResearchScorePercent(result.confidence)}><i style={{width:conf+"%"}}/></div>}
  <p>Model Score (%) for <b>{result.predictedClass??"unreported class"}</b></p>

 </article>
 <article>
  <h3><ClipboardList/> Clinical review priority</h3>
  <strong className={t.text}><StatusIcon size={32}/>{t.label}</strong>
  {doctorCanReview && patient?.id===result.patientId && <CkdDoctorReview key={profile.id+result.predictionId} patientId={result.patientId} assessmentId={result.predictionId} disabled={exporting}/>}
  <p>Renal module review</p>
  <small>{review?.patient===result.patientId ? (review.state?.replaceAll("_"," ")||"Status unavailable")+(review.count!=null?" · "+review.count+" flagged for review":""):"Review status unavailable"}</small>
 </article>
</div>
<p className="ckd-limit"><Info size={16}/>Uncalibrated model scores. No disease probability, diagnostic certainty or future risk horizon is established.</p>
<div className="ckd-disclaimer"><div className="flex gap-3 text-xs leading-5 text-muted-foreground"><Info className="mt-0.5 h-4 w-4 shrink-0 text-info"/><p>{result.disclaimer||"Clinical decision support only. This output does not replace professional medical judgement."}</p></div></div>
{patient && patient.id===result.patientId && <div className="ckd-panel"><SriLankanRenalPanel key={`${patient.id}:${result.predictionId}`} patient={patient} onGenerateReport={snapshotId=>void exportReport(snapshotId)} onExportZip={snapshot=>void exportReport(snapshot.snapshotId,snapshot)} reportBusy={exporting} onSummary={setReview}/></div>}
<details className="ckd-disclosure"><summary>Classification, contributing factors and recommendations</summary><div className="px-5 pb-5"><div className="rounded-2xl border border-info-border bg-info-surface p-5"><div className="flex flex-wrap items-start justify-between gap-4"><div><p className="text-xs font-bold uppercase tracking-[.15em] text-info">CKD classification & clinical coding</p><h3 className="mt-2 text-2xl font-extrabold text-foreground">{result.ckdStage??"Unable to classify"} {result.ckdGCategory?`(${result.ckdGCategory})`:""}</h3><p className="mt-1 text-sm text-foreground">{result.suggestedIcdCode?<><span className="font-bold text-info">{result.suggestedIcdCode}</span> — {result.suggestedIcdDisplay??"Coding description unavailable"}</>:"No ICD coding suggestion assigned"}</p></div><div className="rounded-xl border border-warning-border bg-warning-surface px-4 py-3 text-right"><p className="text-[10px] font-bold uppercase tracking-wider text-warning">Coding status</p><p className="mt-1 text-sm font-semibold text-warning">AI-assisted suggestion</p><p className="text-xs text-muted-foreground">Clinician confirmation required</p></div></div><div className="mt-5 grid grid-cols-6 overflow-hidden rounded-lg border border-border">{["G1","G2","G3a","G3b","G4","G5"].map(g=><div key={g} className={`p-2 text-center text-xs font-bold ${result.ckdGCategory===g?"bg-info-solid text-on-solid":"bg-surface text-muted-foreground"}`}>{result.ckdGCategory===g?"● ":"○ "}{g}</div>)}</div><p className="mt-4 text-xs leading-5 text-muted-foreground">{result.codingBasis??"Reviewed eGFR is used for G-category coding assistance when available."}</p><p className="mt-1 text-xs text-warning">A single eGFR result does not independently establish CKD chronicity or a confirmed diagnosis.</p></div></div>
<div className="px-5 pb-5"><div className="rounded-2xl border border-border bg-surface p-5"><h3 className="flex items-center gap-2 font-bold text-foreground"><Activity className="h-5 w-5 text-info"/>Important contributing factors</h3><p className="mt-1 text-xs text-muted-foreground">Model contribution direction does not indicate whether a clinical value is normal, healthy or safe.</p>{result.importantFactors.length===0?<p className="mt-4 text-sm text-muted-foreground">Detailed contributing-factor information was not returned by the prediction service.</p>:<div className="mt-4 grid gap-5 xl:grid-cols-2"><div><p className="mb-3 flex items-center gap-2 text-xs font-bold uppercase text-danger"><ArrowUpRight className="h-4 w-4"/>Increases model prediction</p><div className="grid gap-2">{inc.length?inc.map(f=><Factor key={`${f.feature}-${f.value}`} f={f}/>):<p className="text-sm text-muted-foreground">No increasing factors returned.</p>}</div></div><div><p className="mb-3 flex items-center gap-2 text-xs font-bold uppercase text-success"><ArrowDownRight className="h-4 w-4"/>Decreases model prediction</p><div className="grid gap-2">{dec.length?dec.map(f=><Factor key={`${f.feature}-${f.value}`} f={f}/>):<p className="text-sm text-muted-foreground">No decreasing factors returned.</p>}{other.map(f=><Factor key={`${f.feature}-${f.value}`} f={f}/>)}</div></div></div>}</div></div>
<div className="grid gap-4 px-5 pb-5 lg:grid-cols-2"><div className="rounded-2xl border border-warning-border bg-warning-surface p-5"><h3 className="flex items-center gap-2 font-bold text-foreground"><ShieldCheck className="h-5 w-5 text-warning"/>Recommended clinical actions</h3><div className="mt-4 space-y-2">{result.recommendedActions.length?result.recommendedActions.map((a,i)=><div key={i} className="flex gap-3 rounded-lg border border-border bg-muted p-3 text-sm text-foreground"><CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0 text-warning"/>{a}</div>):<p className="text-sm text-muted-foreground">No recommendation was returned by the prediction service.</p>}</div></div><div className="rounded-2xl border border-info-border bg-info-surface p-5"><h3 className="flex items-center gap-2 font-bold text-foreground"><Database className="h-5 w-5 text-info"/>Assessment traceability</h3><dl className="mt-4 grid grid-cols-[auto_1fr] gap-x-4 gap-y-3 text-sm"><dt className="text-muted-foreground">Prediction ID</dt><dd className="break-all text-foreground">{result.predictionId}</dd><dt className="text-muted-foreground">Model</dt><dd className="text-foreground">{result.modelVersion}</dd><dt className="text-muted-foreground">Created</dt><dd className="text-foreground">{created}</dd></dl></div></div></details>
<div className="px-5 pb-5"><details className="group rounded-xl border border-border bg-muted"><summary className="flex cursor-pointer list-none items-center justify-between p-4 font-semibold text-foreground"><span className="flex items-center gap-2"><FileText className="h-4 w-4 text-info"/>View clinical data used</span><ChevronDown className="h-4 w-4 transition-transform group-open:rotate-180"/></summary><div className="grid gap-2 border-t border-border p-4 md:grid-cols-2">{Object.entries(values).map(([k,v])=><div key={k} className="rounded-lg border border-border bg-surface p-3"><div className="flex justify-between gap-3"><div><p className="text-sm font-semibold text-foreground">{LABELS[k]??k}</p><p className="mt-1 text-lg font-bold text-foreground">{displayValue(k,v)}</p></div><span className="h-fit rounded-full border border-info-border bg-info-surface px-2 py-1 text-[10px] font-bold text-info">{sources[k]?.source??(k==="Age"?"CALCULATED":"MANUAL")}</span></div>{sources[k]?.sourceReport&&<p className="mt-2 text-xs text-muted-foreground">Source: {sources[k].sourceReport}</p>}{sources[k]?.loinc&&<p className="mt-1 text-xs text-muted-foreground">LOINC {sources[k].loinc}{sources[k].confidence?` · ${Math.round(sources[k].confidence!*100)}% extraction confidence`:""}</p>}</div>)}</div></details></div>
<div className="px-5 pb-4 print:hidden"><div className="mt-3 flex justify-end gap-2 print:hidden"><button type="button" onClick={()=>void exportReport()} disabled={exporting} aria-busy={exporting} className="inline-flex items-center gap-1 rounded-md border border-info-border bg-info-surface px-3 py-2 font-semibold text-info hover:bg-info-surface"><Download className="h-3.5 w-3.5"/>{exporting?"Preparing report…":"Generate 2-Page PDF"}</button><button type="button" onClick={()=>window.print()} className="inline-flex items-center gap-1 rounded-md border border-border bg-surface px-3 py-2 font-semibold text-foreground hover:bg-surface"><Printer className="h-3.5 w-3.5"/>Print workspace</button></div>{exportError&&<p role="alert" className="mt-2 max-w-sm text-left text-sm text-danger print:hidden">{exportError}</p>}</div></section>}
