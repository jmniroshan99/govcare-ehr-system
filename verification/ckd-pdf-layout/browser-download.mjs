// Real Chromium sign-in plus the production frontend report/download functions.
// This does not navigate the patient workspace or create new clinical evidence.
import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {createRequire} from 'node:module';
import {createHash} from 'node:crypto';
import {query,sessionPath} from '../../scripts/pdf-reuse-qa-db.mjs';

const root=fileURLToPath(new URL('../../',import.meta.url));
const origin=new URL(process.env.GOVCARE_PDF_LAYOUT_FRONTEND||'http://127.0.0.1:5300');
assert.ok(['localhost','127.0.0.1','[::1]'].includes(origin.hostname));
assert.ok(!origin.username&&!origin.password);
const assessment='a618f2f2-a428-4a46-bffd-c40170d7e714';
const patient='2c5edc6b-7fc8-4962-b694-6a686593a7ae';
const clinicalSnapshot='6372ad3b-23b7-446f-b5a0-a8ba06d0162c';
assert.equal(query(`select count(*) from ai_ckd_predictions a join patients p on p.id=a.patient_id join hospitals h on h.id=p.hospital_id where a.id='${assessment}' and p.id='${patient}' and p.patient_no like 'SYNTH-%' and p.full_name like 'SYNTHETIC SOFTWARE QA%' and h.code like 'QA-PDF-%'`),'1','Only the exact existing synthetic fixture is permitted.');
assert.equal(query(`select count(*) from renal_clinical_module_snapshots where id='${clinicalSnapshot}' and patient_id='${patient}' and outputs #>> '{clinicalFeatureData,latestAssessmentId}'='${assessment}'`),'1');
const state=()=>JSON.parse(query(`select json_build_object('ckdAssessments',(select count(*) from ai_ckd_predictions where patient_id='${patient}'),'predictions',(select count(*) from predictive_prediction_snapshots where patient_id='${patient}'),'observations',(select count(*) from clinical_observations where patient_id='${patient}'),'snapshots',(select count(*) from renal_clinical_module_snapshots where patient_id='${patient}'),'savedSnapshotDigest',(select md5(outputs::text) from renal_clinical_module_snapshots where id='${clinicalSnapshot}'));`));
const before=state();
const credentials=JSON.parse(await fs.readFile(sessionPath,'utf8'));
const require=createRequire(import.meta.url);
const playwright=require(process.env.GOVCARE_PLAYWRIGHT_MODULE||'C:/Users/JM PC/AppData/Local/npm-cache/_npx/e41f203b7505f1fb/node_modules/playwright');
const executablePath=process.env.GOVCARE_CHROMIUM_EXECUTABLE||'C:/Users/JM PC/AppData/Local/ms-playwright/chromium_headless_shell-1234/chrome-headless-shell-win64/chrome-headless-shell.exe';
const browser=await playwright.chromium.launch({headless:true,executablePath});
const errors=[],requests=[];let evidence;
try {
  const context=await browser.newContext({acceptDownloads:true});
  const page=await context.newPage();
  page.on('pageerror',error=>errors.push(error.message));
  page.on('request',request=>{
    const url=new URL(request.url());
    if(url.pathname.startsWith('/api/'))requests.push({method:request.method(),path:url.pathname});
  });
  await page.goto(new URL('/login',origin).href,{waitUntil:'networkidle'});
  await page.locator('input[type=email]').fill(credentials.email);
  await page.locator('input[type=password]').fill(credentials.password);
  await page.locator('form').getByRole('button',{name:'Login',exact:true}).click();
  await page.waitForFunction(()=>Boolean(localStorage.getItem('govcare-api-token')),null,{timeout:30000});
  // Wait for the normal post-login navigation before importing the production module.
  await page.waitForURL(url=>!url.pathname.endsWith('/login'),{timeout:30000});
  const downloadPromise=page.waitForEvent('download',{timeout:60000});
  const [download,generated]=await Promise.all([downloadPromise,page.evaluate(async({assessment,patient,clinicalSnapshot})=>{
    const service=await import('/src/services/aiCdssService.ts');
    const report=await service.generateCkdReport(assessment,undefined,{clinicalSnapshotId:clinicalSnapshot});
    if(report.patientId!==patient||report.assessmentId!==assessment)throw new Error('The report association is incorrect.');
    await service.downloadGeneratedCkdReport(report);
    return {id:report.id,fileName:report.fileName,assessmentId:report.assessmentId,patientId:report.patientId};
  },{assessment,patient,clinicalSnapshot})]);
  assert.equal(await download.failure(),null);
  assert.equal(download.suggestedFilename(),generated.fileName);
  assert.ok(generated.fileName.includes(assessment));
  const file=path.join(root,'verification/ckd-pdf-layout/browser-download.pdf');
  await download.saveAs(file);
  const bytes=await fs.readFile(file);
  assert.equal(bytes.subarray(0,5).toString(),'%PDF-');assert.ok(bytes.length>5000);
  const after=state();assert.deepEqual(after,before,'Browser export must leave all saved clinical evidence unchanged.');
  assert.equal(requests.filter(r=>r.method==='POST'&&r.path.endsWith('/report')).length,1);
  assert.equal(requests.filter(r=>r.path.endsWith('/predict')).length,0,'Export must not request model inference.');
  assert.ok(requests.some(r=>r.path===`/api/ai-cdss/ckd/assessments/reports/${generated.id}/download`));
  assert.deepEqual(errors,[]);
  evidence={status:'passed',scope:'Real Chromium UI sign-in followed by the production generateCkdReport and downloadGeneratedCkdReport frontend functions; patient workspace button navigation is outside this check',frontend:origin.origin,patientId:patient,assessmentId:assessment,clinicalSnapshotId:clinicalSnapshot,reportId:generated.id,suggestedFilename:download.suggestedFilename(),downloadPath:file,pdfBytes:bytes.length,sha256:createHash('sha256').update(bytes).digest('hex'),browserRuntimeErrors:errors,checks:{uiSignIn:true,frontendServiceGeneration:true,actualBrowserDownload:true,pdfSignature:true,downloadFilenameMatches:true,noInferenceRequest:true,savedClinicalStateUnchanged:true},before,after};
} finally {
  await browser.close();
}
await fs.writeFile(path.join(root,'verification/ckd-pdf-layout/browser-download.json'),JSON.stringify(evidence,null,2)+'\n');
console.log(JSON.stringify({status:evidence.status,scope:evidence.scope,pdfBytes:evidence.pdfBytes,suggestedFilename:evidence.suggestedFilename,checks:evidence.checks},null,2));
