import type {ClinicalMappedAssessment, RenalDataAction, RenalPredictiveIntelligence} from "../services/renalIntelligenceService";
import {measurement, promptPriority} from "./ckdDisplay";
import {formatResearchScorePercent, researchScorePercent} from "./researchScorePresentation";

export type Filter = "All" | "Urgent" | "Abnormal" | "Normal" | "Missing data";
type Tone = "urgent" | "abnormal" | "normal" | "missing" | "monitor" | "unavailable";
export type RiskSummary = {
  tone: Tone; missing: boolean; badge: string; reason: string; date?: string|null; historical: boolean;
  action?: RenalDataAction; forecast?: string; alert?: string; pairCount?: number;
};

export function matchesFilter(item:RiskSummary,filter:Filter) {
  if(filter==="All")return true;
  if(filter==="Missing data")return item.missing;
  return item.tone===filter.toLowerCase();
}

const normalSignals = new Set(["NOT_BELOW_ADULT_HB_REFERENCE","NO_ADOPTED_POTASSIUM_BAND"]);
const historyAction=(focusKey:string):RenalDataAction=>({type:"ADD_CLINICAL_HISTORY",focusKey,label:"Add missing data"});

function forecastLabel(a:ClinicalMappedAssessment){
  const p=a.prediction;
  if(!p)return;
  if(p.status==="ERROR")return "Prediction service error";
  if(p.status==="OUTSIDE_ELIGIBLE_POPULATION")return "Outside model eligibility";
  if(p.status==="MODEL_UNAVAILABLE")return "No prediction model";
  if(p.validity==="CURRENT_VERIFIED_INPUTS"){
    if(researchScorePercent(p.researchScore)!=null)return "Research · Model Score (%) "+formatResearchScorePercent(p.researchScore);
    if(p.value!=null&&Number.isFinite(p.value))return "Research forecast · "+measurement("",p.value)+" "+(p.unit??"");
  }
  if(p.savedResearchScore!=null||p.savedValue!=null||/STALE|SUPERSEDED|EXPIRED/.test(p.status))return "Previous forecast only · verify inputs";
  if(p.status==="MISSING_REQUIRED_INFORMATION")return "Forecast needs more data";
  return "Forecast unavailable";
}

// Presentation follows server classifications. A measurement alone never establishes normality.
export function clinicalSummary(key:string,a?:ClinicalMappedAssessment,urgentFinding?:string):RiskSummary {
  const signal=a?.clinicalSignal;
  const date=a?.currentAt??a?.trend?.currentAt;
  const required=(a?.coverage?.requiredInputs??a?.requirements??[]).filter(r=>r.required);
  const absent=required.filter(r=>!(r.recorded??r.satisfied));
  const unmet=required.filter(r=>!r.satisfied);
  const first=absent[0]??unmet[0];
  const historical=Boolean(signal?.currentRelevance==="HISTORICAL_CURRENT_RELEVANCE_UNVERIFIED"||a?.measuredChange?.historicalPair||
    a?.evidenceQuality?.evidence?.some(m=>m.state==="STALE"&&m.observedAt===date)||required.some(r=>r.state==="STALE"));
  const urgent=!!urgentFinding||signal?.reviewPriority===promptPriority;
  const incomplete=a?.status==="INSUFFICIENT_DATA"||a?.status==="PARTIALLY_CALCULATED";
  const missing=!!a&&(incomplete||!!first||(["anemia","hyperkalemia","dialysisAdequacy"].includes(key)&&!Number.isFinite(a.currentValue))||!!a.coverage&&a.coverage.recordedCount<a.coverage.requiredCount);
  const sourceReview=signal?.reviewPriority==="SOURCE_VERIFICATION"||a?.evidenceQuality?.status==="SOURCE_REVIEW_REQUIRED";
  const normal=!!signal&&normalSignals.has(signal.code)&&signal.reviewPriority==="ROUTINE_EVIDENCE_REVIEW"&&
    !missing&&!historical&&!sourceReview&&a?.status==="CALCULATED"&&Number.isFinite(a.currentValue)&&!!date&&Number.isFinite(Date.parse(date));
  const tone:Tone=urgent?"urgent":signal?.abnormal?"abnormal":missing?"missing":normal?"normal":!a||key==="cardiovascular"?"unavailable":"monitor";
  let badge=urgent?"Urgent review":tone==="abnormal"?"Abnormal":missing?"More data needed":
    normal?"Normal":historical?"Historical":sourceReview?"Verify source":tone==="unavailable"?"Unavailable":"Monitoring";
  let reason=urgentFinding||signal?.label||a?.resultTitle||"No assessment was returned.";
  let action=first?{type:first.action,focusKey:first.focusKey,label:"Add missing data"}:undefined;
  let pairCount:number|undefined;
  let alert:string|undefined;
  if(signal?.threshold!=null&&key==="anemia"&&(signal.code==="BELOW_ADULT_HB_REFERENCE"||signal.code==="NOT_BELOW_ADULT_HB_REFERENCE")){
    reason=(signal.code==="BELOW_ADULT_HB_REFERENCE"?"Below":"At or above")+" the recorded reference of "+signal.threshold+" "+(a?.unit??"")+".";
  }
  if(key==="cardiovascular"&&!missing)reason="Risk factors are available for review.";
  if(key==="progression"&&!missing&&!urgent&&!signal?.abnormal&&a?.trend?.ready)reason="Observed creatinine change only. AKI is not established.";
  if(missing){
    const trend=key==="progression"||key==="renalDeterioration";
    if(trend&&first?.focusKey==="creatinine"){
      const current=required.find(r=>r.key==="creatinine"), previous=required.find(r=>r.key==="previous_creatinine");
      if(current&&previous){
        const dated=(name:string)=>required.find(r=>r.key===name)?.satisfied===true;
        pairCount=Number(current.satisfied&&dated("current_creatinine_date"))+Number(previous.satisfied&&dated("previous_creatinine_date"));
      }
      alert=pairCount===1?"Add another comparable, dated creatinine result.":pairCount===0?"Two comparable, dated creatinine results are needed.":"Verify creatinine values and collection times.";
      action=historyAction("creatinine");
    }else if(key==="dialysisAdequacy"&&first?.action==="ADD_LAB_RESULT"){
      alert=absent.length>=6?"Add verified pre- and post-dialysis urea results from one session.":undefined;
    }
    if(!alert){
      const fields=(absent.length?absent:unmet).map(r=>r.label);
      alert=fields.length?(absent.length?"Missing · ":"Verify · ")+fields.join(", "):"Check the required source information.";
    }
    if(tone==="missing"){reason=alert;alert=undefined;}
  }
  if(key==="renalDeterioration"&&!missing&&!urgent&&!signal?.abnormal&&a?.measuredChange?.ready){
    const change=a.measuredChange;
    if(change.previousValue!=null&&change.unit)reason="Previous result · "+measurement("creatinine",change.previousValue)+" "+change.unit;
  }
  if(tone==="monitor"&&signal?.reviewPriority==="CLINICAL_REVIEW")badge="Review";
  const forecast=a?forecastLabel(a):undefined;
  const redundant=(missing&&forecast==="Forecast needs more data")||
    (forecast==="No prediction model"&&["renalDeterioration","progression","kidneyFailureStatus"].includes(key));
  return {tone,missing,badge,reason,action,alert,pairCount,date,historical,forecast:redundant?undefined:forecast};
}

export function measurementSummary(data:RenalPredictiveIntelligence,kind:"egfr"|"systolic"):RiskSummary{
  const bp=kind==="systolic",pair=data.cardiovascularMonitoring?.bloodPressurePair;
  const source=bp?pair?.systolic:data.clinicalFeatureData?.current.egfr;
  const available=bp?!!pair?.verified&&!!pair.value:!!source?.available&&Number.isFinite(source.value);
  const historical=source?.state==="STALE"||(bp&&pair?.diastolic?.state==="STALE");
  const missing=!available||!source?.observedAt;
  const focus=bp&&pair?.systolic?.available&&!pair?.diastolic?.available?"diastolic":kind;
  return {tone:missing?"missing":"monitor",missing,historical,date:available?source?.observedAt:null,
    badge:missing?"More data needed":bp?"Paired reading":data.currentRenalStatus?.stage||"Monitoring",
    reason:missing?(bp?"Verify systolic and diastolic readings from the same collection.":"Add a dated eGFR measurement."):
      bp?"Both readings share a verified collection time.":"A single eGFR result cannot confirm chronicity.",
    action:missing?historyAction(focus):undefined};
}
