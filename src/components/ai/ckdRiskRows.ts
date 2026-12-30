import { Activity, Droplets, HeartPulse, Waves, ChartNoAxesCombined, ShieldCheck, ScanLine } from "lucide-react";
import type { ClinicalMappedAssessment, RenalModuleKey, RenalPredictiveIntelligence } from "../../services/renalIntelligenceService";
import { measurement, promptPriority, reviewFindings } from "../../lib/ckdDisplay";
import { clinicalSummary, measurementSummary } from "../../lib/ckdRiskSummary";

type DashboardCardKey = "anemia" | "hyperkalemia" | "dialysisAdequacy" | "renalDeterioration" | "cardiovascular" | "progression" | "kidneyFailureStatus";
export type EvidenceItem = { key: string; label: string; available: boolean; value?: string; detail?: string; state?: string };
export type TrendPoint = { observedAt: string; value: number };
type DashboardCard = {
  key: DashboardCardKey; title: string; icon: typeof Droplets; status: string; availableCount: number; totalCount: number;
  currentLabel: string; currentValue: string; message: string; explanation: string[]; evidence: EvidenceItem[]; missing: string[];
  assessment?: ClinicalMappedAssessment; trend?: TrendPoint[]; trendMessage?: string; formula?: string; moduleKey?: RenalModuleKey;
};

export const makeCards = (data: RenalPredictiveIntelligence): DashboardCard[] => {
  const definitions: Array<{key:DashboardCardKey;source:RenalModuleKey|"cardiovascularMonitoring";title:string;icon:typeof Droplets;label:string}> = [
    {key:"anemia",source:"anemia",title:"Hemoglobin",icon:Droplets,label:"Recorded hemoglobin"},
    {key:"hyperkalemia",source:"hyperkalemia",title:"Potassium",icon:Activity,label:"Recorded potassium"},
    {key:"dialysisAdequacy",source:"dialysisAdequacy",title:"Dialysis adequacy",icon:Waves,label:"Measured URR"},
    {key:"renalDeterioration",source:"renalTrajectory",title:"Creatinine change",icon:ChartNoAxesCombined,label:"Recorded creatinine"},
    {key:"progression",source:"renalDeterioration",title:"Renal progression",icon:ScanLine,label:"Dated creatinine change"},
    {key:"kidneyFailureStatus",source:"kidneyFailureStatus",title:"Kidney failure",icon:ShieldCheck,label:"Recorded status"},
    {key:"cardiovascular",source:"cardiovascularMonitoring",title:"Cardiovascular",icon:HeartPulse,label:"Cardiovascular event risk"},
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
      item.key==="progression"&&trend?.ready&&trend.absoluteChange!=null?"Δ "+trend.absoluteChange.toFixed(2)+" "+(trend.unit??""):"Not calculated";
    return {key:item.key,title:item.title,icon:item.icon,currentLabel:item.label,currentValue,
      status:signal?.label??assessment?.resultTitle??"Not assessed",availableCount:coverage?.recordedCount??evidence.filter(r=>r.available).length,totalCount:coverage?.requiredCount??evidence.length,
      message:assessment?.message??"Refresh the authorized assessment to review recorded evidence.",explanation:assessment?.explanation?.statements??assessment?.explanations??[],evidence,
      missing:evidence.filter(r=>!r.available).map(r=>r.label),trend:trend?.ready?trend.points?.filter(p=>p.available&&p.value!=null&&p.observedAt).map(p=>({observedAt:p.observedAt!,value:p.value!})):undefined,
      trendMessage:trend?.message??"No supported dated trend is available",formula:assessment?.formula,moduleKey:item.source==="cardiovascularMonitoring"?undefined:item.source,assessment};
  });
};

export function riskRows(data:RenalPredictiveIntelligence, findings=reviewFindings(data)) {
    const clinical=makeCards(data).map(card=>{
      const urgent=findings.find(f=>f.module===(card.moduleKey??"cardiovascularMonitoring")&&f.priority===promptPriority);
      const noValue=card.currentValue==="Not calculated"||card.currentValue==="Not estimated";
      const value=noValue?(card.key==="cardiovascular"?"Prediction unavailable":card.key==="progression"?"Trend unavailable":
        card.key==="dialysisAdequacy"?"URR unavailable":"Unavailable"):card.currentValue;
      return {...card,value,summary:clinicalSummary(card.key,card.assessment,urgent?.finding)};
    });
    const measurements=(["egfr","systolic"] as const).map(kind=>{
      const bp=kind==="systolic", pair=data.cardiovascularMonitoring?.bloodPressurePair;
      const source=bp?pair?.systolic:data.clinicalFeatureData?.current.egfr;
      const label=bp?"Blood pressure":"Kidney function · eGFR";
      const value=bp?(pair?.verified?pair.value:null):source?.available&&source.value!=null?measurement(kind,source.value)+" "+source.unit:null;
      return {kind,title:label,value:value??"Unavailable",summary:measurementSummary(data,kind)};
    });
    const order={urgent:0,abnormal:1,missing:2,normal:3,monitor:4,unavailable:5};
    return [...clinical,...measurements].sort((a,b)=>order[a.summary.tone]-order[b.summary.tone]);
}
