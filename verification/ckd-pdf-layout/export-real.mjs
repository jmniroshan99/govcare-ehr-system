// Actual authorized HTTP export of the existing synthetic assessment shown in the screenshot.
// Credentials remain in the pre-existing private QA session outside the repository.
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {createHash} from 'node:crypto';
import {query,sessionPath} from '../../scripts/pdf-reuse-qa-db.mjs';

const root=fileURLToPath(new URL('../../',import.meta.url));
const base=new URL(process.env.GOVCARE_PDF_LAYOUT_API||'http://127.0.0.1:14002');
assert.ok(['localhost','127.0.0.1','[::1]'].includes(base.hostname));
assert.ok(!base.username&&!base.password);
const assessment='a618f2f2-a428-4a46-bffd-c40170d7e714';
const patient='2c5edc6b-7fc8-4962-b694-6a686593a7ae';
const clinicalSnapshot='6372ad3b-23b7-446f-b5a0-a8ba06d0162c';
assert.equal(query(`select count(*) from ai_ckd_predictions a join patients p on p.id=a.patient_id join hospitals h on h.id=p.hospital_id where a.id='${assessment}' and p.id='${patient}' and p.patient_no like 'SYNTH-%' and p.full_name like 'SYNTHETIC SOFTWARE QA%' and h.code like 'QA-PDF-%'`),'1','The exact existing synthetic fixture must be present.');
assert.equal(query(`select count(*) from renal_clinical_module_snapshots where id='${clinicalSnapshot}' and patient_id='${patient}' and outputs #>> '{clinicalFeatureData,latestAssessmentId}'='${assessment}'`),'1');
const session=JSON.parse(await fs.readFile(sessionPath,'utf8'));
const stableState=()=>JSON.parse(query(`select json_build_object('ckdAssessments',(select count(*) from ai_ckd_predictions where patient_id='${patient}'),'predictions',(select count(*) from predictive_prediction_snapshots where patient_id='${patient}'),'observations',(select count(*) from clinical_observations where patient_id='${patient}'),'snapshots',(select count(*) from renal_clinical_module_snapshots where patient_id='${patient}'),'savedSnapshotDigest',(select md5(outputs::text) from renal_clinical_module_snapshots where id='${clinicalSnapshot}'));`));
const before=stableState();let token;
async function json(route,{method='GET',body,expected=200}={}) {
  const response=await fetch(new URL(route,base),{method,headers:{...(token?{Authorization:`Bearer ${token}`} : {}),...(body?{'Content-Type':'application/json'}:{})},body:body?JSON.stringify(body):undefined});
  const data=await response.json().catch(()=>({}));
  assert.equal(response.status,expected,`${method} ${route}: ${response.status} ${data.message||data.error||''}`);
  return data;
}
const anonymous=await fetch(new URL(`/api/ai-cdss/ckd/assessments/${assessment}`,base));
assert.ok([401,403].includes(anonymous.status),'Unauthenticated access must remain denied.');
const signed=await json('/api/auth/local-login',{method:'POST',body:{email:session.email,password:session.password}});
assert.ok(signed.token);token=signed.token;
const savedAssessment=await json(`/api/ai-cdss/ckd/assessments/${assessment}`);
assert.equal(savedAssessment.patientId,patient);
const report=await json(`/api/ai-cdss/ckd/assessments/${assessment}/report`,{method:'POST',body:{clinicalSnapshotId:clinicalSnapshot}});
assert.match(report.id,/^[0-9a-f-]{36}$/i);
const response=await fetch(new URL(`/api/ai-cdss/ckd/assessments/reports/${report.id}/download`,base),{headers:{Authorization:`Bearer ${token}`}});
assert.equal(response.status,200);assert.match(response.headers.get('content-type')||'',/^application\/pdf/i);
assert.match(response.headers.get('content-disposition')||'',/attachment/i);
assert.match(response.headers.get('cache-control')||'',/no-store/i);
const bytes=Buffer.from(await response.arrayBuffer());assert.equal(bytes.subarray(0,5).toString(),'%PDF-');assert.ok(bytes.length>5000);
assert.equal(Number(response.headers.get('content-length')),bytes.length);
const after=stableState();assert.deepEqual(after,before,'Export must preserve stored assessments, observations, predictions and clinical snapshots.');
const listed=await json(`/api/ai-cdss/ckd/assessments/${assessment}/reports`);assert.ok(listed.items.some(item=>item.id===report.id));
const out=path.join(root,'output/pdf/ckd-export-fixed');await fs.mkdir(out,{recursive:true});
const file=path.join(out,'govcare-ckd-corrected-synthetic.pdf');await fs.writeFile(file,bytes);
const evidence={status:'passed',scope:'Actual authorized Spring report generation and download; existing explicitly synthetic patient only',api:base.origin,patientId:patient,assessmentId:assessment,clinicalSnapshotId:clinicalSnapshot,reportId:report.id,pdfPath:file,pdfBytes:bytes.length,sha256:createHash('sha256').update(bytes).digest('hex'),checks:{anonymousDenied:anonymous.status,downloadStatus:response.status,pdfSignature:true,attachment:true,noStore:true,contentLengthMatches:true,reportListed:true,savedClinicalStateUnchanged:true},before,after};
await fs.writeFile(path.join(root,'verification/ckd-pdf-layout/live-export.json'),JSON.stringify(evidence,null,2)+'\n');
console.log(JSON.stringify({status:evidence.status,reportId:report.id,pdfPath:file,pdfBytes:bytes.length,savedClinicalStateUnchanged:true},null,2));
