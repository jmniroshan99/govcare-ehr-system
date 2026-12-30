import type { RenalPredictiveIntelligence } from "../services/renalIntelligenceService";

const zone = "Asia/Colombo";
const day = new Intl.DateTimeFormat("en-GB", {timeZone:zone,day:"2-digit",month:"short",year:"numeric"});
const time = new Intl.DateTimeFormat("en-GB", {timeZone:zone,hour:"2-digit",minute:"2-digit",hour12:true});

export function ckdDate(raw?:string|null, dateOnly=false) {
  if(!raw || !Number.isFinite(Date.parse(raw))) return "Date unverified";
  const date = new Date(raw);
  return dateOnly || raw.length===10 ? day.format(date) : day.format(date)+" · "+time.format(date)+" SLST";
}

export function measurement(key:string, value?:number|null) {
  if(value==null || !Number.isFinite(value)) return "Unavailable";
  if(/^(hemoglobin(Levels)?|potassium|SerumElectrolytesPotassium)$/i.test(key)) return value.toFixed(1);
  if(/^(Serum)?Creatinine$/i.test(key)) return value.toFixed(2);
  return value.toLocaleString("en",{maximumFractionDigits:2});
}

// Only apply this to generated explanations, never clinician notes or source identifiers.
export function clinicalText(value:string) {
  return value.replace(/\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d+)?(?:Z|[+-]\d\d:\d\d)/g, stamp=>ckdDate(stamp))
    .replace(/(?<![\w.])-?\d+\.\d{6,}(?![\w.])/g,raw=>Math.abs(Number(raw))<0.005 && Number(raw)!==0 ? raw : Number(raw).toFixed(2));
}

export const promptPriority="PROMPT_VERIFICATION_AND_REVIEW";
export function reviewFindings(data:RenalPredictiveIntelligence) {
  const rank=(priority:string)=>priority===promptPriority?0:priority==="CLINICAL_REVIEW"?1:priority==="SOURCE_VERIFICATION"?2:3;
  return [...new Map((data.patientReviewSummary??[]).slice().sort((a,b)=>rank(b.priority)-rank(a.priority))
    .map(f=>[JSON.stringify([f.module,f.finding,f.sourceSnapshot]),f])).values()].sort((a,b)=>rank(a.priority)-rank(b.priority));
}
export type ReviewSummary={patient:string;state?:string;count?:number};
