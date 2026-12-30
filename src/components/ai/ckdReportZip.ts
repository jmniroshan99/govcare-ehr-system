import { strToU8, zipSync } from "fflate";
import { ckdDate, reviewFindings } from "../../lib/ckdDisplay";
import { formatResearchScorePercent } from "../../lib/researchScorePresentation";
import type { CkdPrediction } from "../../services/aiCdssService";
import type { RenalPredictiveIntelligence } from "../../services/renalIntelligenceService";
import { riskRows } from "./ckdRiskRows";

type Cell = string | number | null | undefined;
function csv(rows:Cell[][]) {
  const quote=(value:Cell)=>{
    if(typeof value==="number")return Number.isFinite(value)?String(value):"";
    // Treat even quoted text as potentially executable in spreadsheet programs.
    const text=(value??"").replace(/[\x00-\x1f]/g," ").replace(/"/g,'""');
    return '"'+(/^\s*[=+\-@＝＋－＠]/u.test(text)?"'":"")+text+'"';
  };
  return strToU8("\uFEFF"+rows.map(row=>row.map(quote).join(",")).join("\r\n")+"\r\n");
}

// Use the same unfiltered rows as the dashboard. No new inference or history requests.
export async function ckdReportZip(result:CkdPrediction,data:RenalPredictiveIntelligence,pdf:Blob) {
  const rows=riskRows(data);
  const id=result.predictionId;
  const timeline=data.renalTimeline;
  const points=(timeline?.sources??[]).filter(p=>p.included && p.sourceVerified && Number.isFinite(p.value)
    && p.observedAt && Number.isFinite(Date.parse(p.observedAt)));
  const historyStatus=!timeline?"Timeline unavailable":!points.length?"No verified dated measurements available":
    timeline.historyTruncated?"Partial history (limited by source)":"Verified dated results in this snapshot";
  const summary=[
    "GOVCARE EHR    /    CKD RESULTS",
    "Confidential patient information. Check identity against the accompanying PDF.",
    "Assessment ID  "+id,
    "Assessed  "+ckdDate(result.createdAt),
    "Clinical snapshot  "+data.snapshotId+"  /  "+ckdDate(data.generatedAt),
    "",
    "Screening model score (%)  "+formatResearchScorePercent(result.probability),
    "Selected-class model score (%)  "+formatResearchScorePercent(result.confidence),
    "Model band  "+(result.riskCategory?.replaceAll("_"," ")||"Unavailable"),
    "Uncalibrated research scores. No disease probability or diagnosis is established.",
    "Clinical validation incomplete. Clinician review required.",
    "",
    "REVIEW FINDINGS",
    ...reviewFindings(data).map(f=>f.priority.replaceAll("_"," ")+"  /  "+f.finding),
    ...(data.patientReviewSummary?.length?[]:["No review findings returned."]),
    "",
    "RELATED CLINICAL RISKS",
    ...rows.flatMap(({title,value,summary:s})=>[
      "",title+"  /  "+s.badge,
      value+(s.date?"  /  "+ckdDate(s.date):""),
      ...(s.historical?["Historical result. Verify current status."]:[]),
      s.reason,
      ...(s.tone==="urgent"?["Verify source promptly and arrange clinical review."]:[]),
      ...(s.alert?[s.alert]:[]),...(s.forecast?[s.forecast]:[]),
    ]),
    "","MEASUREMENTS",historyStatus+" ("+points.length+")",
    "The CSV includes only verified, dated measurements included by the source.",
  ];
  const risks=csv([
    ["Assessment ID","Clinical snapshot","Assessment","Result","Status","Reason","Collected","Historical","Missing data","Alert","Forecast"],
    ...rows.map(({title,value,summary:s})=>[id,data.snapshotId,title,value,s.badge,s.reason,s.date,
      s.historical?"Yes":"",s.missing?"Yes":"",s.alert,s.forecast]),
  ]);
  const history=csv([
    ["Assessment ID","Clinical snapshot","Collected","Measurement","Value","Unit","Sample context","Source","Quality flags"],
    ...points.map(p=>[id,data.snapshotId,p.observedAt,p.metric,p.value,p.unit,p.sampleContext,p.source,p.qualityFlags?.join(" / ")]),
  ]);
  const bytes=zipSync({
    "01-CKD-assessment.pdf":[new Uint8Array(await pdf.arrayBuffer()),{level:0}],
    "02-Clinical-summary.txt":strToU8("\uFEFF"+summary.join("\r\n")),
    "03-Related-risks.csv":risks,
    "04-Measurements.csv":history,
  });
  return new Blob([new Uint8Array(bytes)],{type:"application/zip"});
}
