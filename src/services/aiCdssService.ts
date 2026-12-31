import type { DiseaseProbabilitySnapshot } from "../types/diseaseProbability";
import{apiRequest}from"./apiClient";export type RiskLevel="LOW"|"MEDIUM"|"HIGH"|"CRITICAL";export type RiskFactor={code:string;label:string;points:number;value:string;explanation:string};export type RiskAssessment={id:string;patientId:string;patientNumber:string;patientName:string;score:number;riskLevel:RiskLevel;confidence:number;factors:RiskFactor[];recommendation:string;status:"OPEN"|"REVIEWED";createdAt:string};export type RiskInput={patientId:string;respiratoryRate:number;oxygenSaturation:number;systolicBloodPressure:number;pulse:number;temperature:number;wbc?:number;haemoglobin?:number;platelets?:number;supplementalOxygen:boolean;alteredMentalState:boolean};export const getAiDashboard=()=>apiRequest<{summary:{total:number;alerts:number;reviewed:number};items:RiskAssessment[];modelVersion:string}>("/api/ai-cdss/dashboard");export const getAiPatients=async()=>(await apiRequest<{items:Array<{id:string;patientNumber:string;patientName:string}>}>("/api/ai-cdss/patients")).items;export const createRiskAssessment=async(i:RiskInput)=>(await apiRequest<{assessment:RiskAssessment}>("/api/ai-cdss/assessments",{method:"POST",body:JSON.stringify(i)})).assessment;export const reviewRiskAssessment=(id:string)=>apiRequest(`/api/ai-cdss/assessments/${encodeURIComponent(id)}/review`,{method:"PATCH",body:JSON.stringify({note:"Reviewed in AI-CDSS dashboard"})});
export type CkdPrediction={diseaseProbabilities?:DiseaseProbabilitySnapshot|null;predictionId:string;patientId:string;modelVersion:string;predictedClass:string;probability:number;riskCategory:"LOW"|"MODERATE"|"HIGH"|"URGENT_REVIEW";confidence:number;importantFactors:Array<{feature:string;value:number;direction:string;contribution:number;explanation:string}>;recommendedActions:string[];ckdStage?:string|null;ckdGCategory?:string|null;suggestedIcdCode?:string|null;suggestedIcdSystem?:string|null;suggestedIcdDisplay?:string|null;codingBasis?:string|null;codingStatus?:string|null;confirmationStatus?:string|null;createdAt:string;disclaimer:string};
export const predictCkd=(patientId:string,features:Record<string,number>,sources?:Record<string,unknown>,signal?:AbortSignal,clinicAppointment?:string|null)=>apiRequest<CkdPrediction>("/api/ai-cdss/ckd/predict"+(clinicAppointment?"?clinicAppointment="+encodeURIComponent(clinicAppointment):""),{method:"POST",signal,body:JSON.stringify({patientId,requestId:crypto.randomUUID(),features,sources:sources??{}})});
export type CkdReadiness={patientId:string;requiredCount:number;readyCount:number;missing:string[];invalid:Record<string,string>;requiresReview:string[];ready:boolean;modelVersion:string};
export const validateCkd=(patientId:string,features:Record<string,number>,sources:Record<string,unknown>,signal?:AbortSignal)=>apiRequest<CkdReadiness>("/api/ai-cdss/ckd/validate",{method:"POST",signal,body:JSON.stringify({patientId,features,sources})});
export const getCkdHistory=(patientId:string,signal?:AbortSignal)=>apiRequest<{items:(CkdPrediction & {reviewStatus?:string})[]}>(`/api/ai-cdss/ckd/patients/${encodeURIComponent(patientId)}/predictions`,{signal});

export type ClinicalExtractionValue={conversionMethod?:string;sourcePage?:number;confidenceBasis?:string;sourceVerified?:boolean;requiresReview?:boolean;feature:string;value:number;unit:string;loinc?:string|null;display:string;confidence:number;source:"PDF";originalValue:number;originalUnit:string;originalText:string;clinicalDate?:string};
export type ClinicalPdfExtraction={fileAccepted?:boolean;syntheticPatient?:boolean;documentClassification?:"TEST_DOCUMENT"|"CLINICAL_DOCUMENT";workflowStatus?:string;identityReviewRequired?:boolean;measurementCandidates?:Record<string,ClinicalExtractionValue[]>;processingStages?:Array<{stage:string;status:string;message:string}>;ocrStatus?:string;success:boolean;patientId:string;clinicalReportId?:string;documentId?:string;fingerprint?:string;saved?:boolean;duplicate?:boolean;savedVersion?:number;identityStatus?:"MATCHED"|"UNVERIFIED"|"MISMATCH";verificationStatus?:string;message?:string;fileName?:string;source:"UPLOADED_PDF"|"EHR_REPORT";extractionMethod:string;status:"COMPLETED"|"PARTIAL"|"OCR_REQUIRED"|"NO_SUPPORTED_MEASUREMENTS"|"EXTRACTION_FAILED"|"PATIENT_MISMATCH";detectedCount:number;extractedValues:Record<string,ClinicalExtractionValue>;unrecognizedResults:Array<{text:string;reason:string}>;warnings:string[];report?:Record<string,unknown>;reportDates?:{reportDate?:string;specimenCollectionTime?:string}};
const CDSS_API_BASE=import.meta.env.VITE_API_BASE_URL??"http://127.0.0.1:4002";const CDSS_TOKEN="govcare-api-token";
async function parseExtractionResponse(response:Response):Promise<ClinicalPdfExtraction>{if(!response.ok){let message=`PDF extraction failed (${response.status})`;try{const p=await response.json() as {message?:string};if(p.message)message=p.message;}catch{}throw new Error(message);}return response.json() as Promise<ClinicalPdfExtraction>;}
export async function extractClinicalPdf(patientId:string,file:File,signal?:AbortSignal){const form=new FormData();form.append("file",file);form.append("patientId",patientId);const token=localStorage.getItem(CDSS_TOKEN);return parseExtractionResponse(await fetch(`${CDSS_API_BASE}/api/ai-cdss/pdf/extract`,{method:"POST",signal,headers:token?{Authorization:`Bearer ${token}`}:{},body:form}));}
export async function extractClinicalEhrReport(patientId:string,documentId:string,signal?:AbortSignal){const token=localStorage.getItem(CDSS_TOKEN);return parseExtractionResponse(await fetch(`${CDSS_API_BASE}/api/ai-cdss/pdf/patients/${encodeURIComponent(patientId)}/documents/${encodeURIComponent(documentId)}/extract`,{method:"POST",signal,headers:{...(token?{Authorization:`Bearer ${token}`}:{})}}));}

export type MultiClinicalConflict={feature:string;candidates:Array<ClinicalExtractionValue&{sourceReport:string;reportId:string;sourceType:string}>;message:string};
export type MultiClinicalExtraction={success:boolean;patientId:string;reports:Array<ClinicalPdfExtraction&{fileName:string;reportId:string;clinicalReportId?:string;category:string}>;mergedClinicalData:Record<string,ClinicalExtractionValue&{sourceReport:string;reportId:string;sourceType:string}>;conflicts:MultiClinicalConflict[];warnings:string[]};
export async function extractMultipleClinicalPdfs(patientId:string,files:File[],signal?:AbortSignal):Promise<MultiClinicalExtraction>{const form=new FormData();files.forEach(file=>form.append("files",file));form.append("patientId",patientId);const token=localStorage.getItem(CDSS_TOKEN);const response=await fetch(`${CDSS_API_BASE}/api/ai-cdss/pdf/extract-multiple`,{method:"POST",signal,headers:token?{Authorization:`Bearer ${token}`}:{},body:form});if(!response.ok){let message=`Multi-PDF extraction failed (${response.status})`;try{const p=await response.json() as {message?:string};if(p.message)message=p.message;}catch{}throw new Error(message);}return response.json() as Promise<MultiClinicalExtraction>;}
export type SavedClinicalPdf={patientId:string;saved:boolean;duplicate:boolean;clinicalReportId:string;documentId:string;version:number};
export async function previewClinicalPdf(patientId:string,documentId:string,signal?:AbortSignal){
 const file=await apiRequest<{patientId:string;documentId:string;contentType:string;fileName:string;contentBase64:string}>(`/api/ai-cdss/pdf/patients/${encodeURIComponent(patientId)}/documents/${encodeURIComponent(documentId)}/preview`,{signal});
 if(file.patientId!==patientId||file.documentId!==documentId||file.contentType!=="application/pdf")throw new Error("The saved PDF association could not be verified.");
 const decoded=atob(file.contentBase64);if(decoded.slice(0,5)!=="%PDF-")throw new Error("The saved source is not a valid PDF.");
 const bytes=new Uint8Array(decoded.length);for(let i=0;i<decoded.length;i++)bytes[i]=decoded.charCodeAt(i);
 return {blob:new Blob([bytes],{type:"application/pdf"}),filename:file.fileName};
}
export async function saveClinicalPdf(patientId:string,input:{file?:File;documentId?:string;identityConfirmed:boolean;replacesReportId?:string;revisionReason?:string},signal?:AbortSignal):Promise<SavedClinicalPdf>{
 if(input.documentId)return apiRequest<SavedClinicalPdf>(`/api/ai-cdss/pdf/patients/${encodeURIComponent(patientId)}/documents/${encodeURIComponent(input.documentId)}/save`,{method:"POST",signal,body:JSON.stringify(input)});
 if(!input.file)throw new Error("Select a PDF source first.");
 const form=new FormData();form.append("patientId",patientId);form.append("file",input.file);form.append("identityConfirmed",String(input.identityConfirmed));if(input.replacesReportId)form.append("replacesReportId",input.replacesReportId);if(input.revisionReason)form.append("revisionReason",input.revisionReason);
 const token=localStorage.getItem(CDSS_TOKEN);const response=await fetch(`${CDSS_API_BASE}/api/ai-cdss/pdf/save`,{method:"POST",signal,headers:token?{Authorization:`Bearer ${token}`}:{},body:form});if(!response.ok){const body=await response.json().catch(()=>({}));throw new Error(body.message||`Clinical source save failed (${response.status}).`);}return response.json();
}
export type GeneratedCkdReport = {
  id:string;reportUuid:string;patientId:string;assessmentId:string;documentId:string;
  fileName:string;generatedAt:string;version:number;
};
export type CkdArchiveRow = GeneratedCkdReport & {
  assessmentDate:string;generatedBy:string;hospital:string;reportType:string;documentStatus:string;
  fileSize:number;position:number;status:string;
};
export type CkdArchivePage = {
  patientId:string;total:number;matched:number;items:CkdArchiveRow[];
  canRead:boolean;canGenerate:boolean;canDoctorReview?:boolean;canAssess:boolean;canPrint:boolean;canDownload:boolean;
};
export type CkdReportSelection = {clinicalSnapshotId?:string;outlookSnapshotId?:string;baseReportId?:string;requestId?:string};
const reportBase = "/api/ai-cdss/ckd/assessments";

export async function getCkdReports(patientId:string, filters:Record<string,string>, signal:AbortSignal) {
  const page = await apiRequest<CkdArchivePage>(reportBase+"/patients/"+encodeURIComponent(patientId)+"/reports?"+new URLSearchParams(filters),
    { signal,cache:"no-store" });
  if (page.patientId!==patientId || page.items.some(row=>row.patientId!==patientId))
    throw new Error("Unable to verify the report patient.");
  return page;
}

export type CkdDoctorReviewState = {
  assessmentId:string;patientId:string;status:string;assessedAt:string;riskBand?:string;
  reviewedBy?:string;reviewedAt?:string;stage?:string;suggestedCode?:string;
};

export async function ckdDoctorReview(patientId:string,assessmentId:string,save:boolean,signal:AbortSignal) {
  const path=reportBase+"/"+encodeURIComponent(assessmentId)+"/doctor-review";
  const state=await apiRequest<CkdDoctorReviewState>(save?path:path+"?"+new URLSearchParams({patientId}),{
    signal,cache:"no-store",...(save?{method:"POST",body:JSON.stringify({patientId,acknowledged:true})}:{})
  });
  if(state.patientId!==patientId || state.assessmentId!==assessmentId)
    throw new Error("The review does not match the selected assessment.");
  return state;
}

export async function getReportAssessment(row:CkdArchiveRow, signal:AbortSignal) {
  const result = await apiRequest<CkdPrediction & {reviewStatus:string}>(reportBase+"/"+encodeURIComponent(row.assessmentId),
    {signal,cache:"no-store"});
  if (result.patientId!==row.patientId || result.predictionId!==row.assessmentId)
    throw new Error("Unable to verify the related assessment.");
  return result;
}

export async function generateCkdReport(assessmentId:string,signal?:AbortSignal,selection:CkdReportSelection={}) {
  const path = reportBase+"/"+encodeURIComponent(assessmentId)+"/report";
  const body = JSON.stringify({...selection,requestId:selection.requestId ?? crypto.randomUUID()});
  const save = () => apiRequest<GeneratedCkdReport>(path,{method:"POST",signal,body});
  try { return await save(); }
  catch (error) {
    // The server may already have committed when the connection dropped.
    if (signal?.aborted || (error as {status?:number})?.status!==0) throw error;
    return save();
  }
}

export const CKD_REPORT_PREVIEW = "govcare:ckd-report-preview";
export function previewSavedCkdReport({id,patientId,assessmentId}:GeneratedCkdReport) {
  window.dispatchEvent(new CustomEvent(CKD_REPORT_PREVIEW,{detail:{id,patientId,assessmentId}}));
}

export async function fetchGeneratedCkdPdf(report:GeneratedCkdReport,signal?:AbortSignal,purpose:"preview"|"print"|"download"="download"){
  const token=localStorage.getItem(CDSS_TOKEN);
  const response=await fetch(`${CDSS_API_BASE}/api/ai-cdss/ckd/assessments/reports/${encodeURIComponent(report.id)}/${purpose}`,{
    signal,mode:"cors",cache:"no-store",headers:{Accept:"application/pdf","Content-Type":"application/json","X-Request-ID":crypto.randomUUID(),"Cache-Control":"no-store",Pragma:"no-cache",...(token?{Authorization:`Bearer ${token}`}:{})},
  });
  if(!response.ok)throw new Error(`Unable to download saved CKD report (${response.status}).`);
  const blob=await response.blob();
  if(!response.headers.get("content-type")?.toLowerCase().includes("application/pdf")||await blob.slice(0,5).text()!=="%PDF-")throw new Error("The saved report response is not a valid PDF.");
  if(signal?.aborted)throw new DOMException("Report download cancelled.","AbortError");
  return blob;
}
export async function downloadGeneratedCkdReport(report:GeneratedCkdReport,signal?:AbortSignal){
  const blob=await fetchGeneratedCkdPdf(report,signal);
  signal?.throwIfAborted();
  downloadCkdFile(blob,report.fileName||"govcare-ckd-report.pdf");
}
export function downloadCkdFile(blob:Blob,fileName:string){
  const url=URL.createObjectURL(blob),a=document.createElement("a");
  a.href=url;a.download=fileName;document.body.appendChild(a);a.click();a.remove();
  // Allow the browser to consume the object URL before releasing its backing data.
  window.setTimeout(()=>URL.revokeObjectURL(url),1000);
}

export type PdfMeasurementDefinition={input:string;key:string;label:string;unit:string;minimum:number;maximum:number;strictlyPositive:boolean};
export type PdfPatientContext={patientId:string;syntheticPatient:boolean;documentClassification:string;measurements:PdfMeasurementDefinition[]};
export type ConfirmedPdfValue={feature:string;value:number;unit:string;clinicalDate:string;observationId:string;reportId:string;documentId:string;sourceReport:string;sourceVerified:true;importReviewed:true;fingerprint:string;originalExtraction?:Partial<ClinicalExtractionValue>};
export type PdfVerificationRequest={requestId:string;confirmed:boolean;associationConfirmed:boolean;note:string;values:Array<{feature:string;value:number;unit:string;observedAt:string;extractedValue?:number;originalText?:string}>;dialysisSession?:{sessionId:string;maintenanceHemodialysisVerified:boolean;regimen:string}};
export const getPdfPatientContext=(patientId:string,signal?:AbortSignal)=>apiRequest<PdfPatientContext>(`/api/ai-cdss/pdf/patients/${encodeURIComponent(patientId)}/context`,{signal});
export async function uploadClinicalPdf(patientId:string,file:File,signal?:AbortSignal){const form=new FormData();form.append("file",file);const token=localStorage.getItem(CDSS_TOKEN);return parseExtractionResponse(await fetch(`${CDSS_API_BASE}/api/ai-cdss/pdf/patients/${encodeURIComponent(patientId)}/upload`,{method:"POST",signal,headers:token?{Authorization:`Bearer ${token}`}:{},body:form}));}
export const confirmClinicalPdfValues=(patientId:string,reportId:string,request:PdfVerificationRequest,signal?:AbortSignal)=>apiRequest<{patientId:string;clinicalReportId:string;workflowStatus:string;documentClassification:string;duplicate:boolean;observations:ConfirmedPdfValue[]}>(`/api/ai-cdss/pdf/patients/${encodeURIComponent(patientId)}/reports/${encodeURIComponent(reportId)}/verify`,{method:"POST",signal,body:JSON.stringify(request)});
