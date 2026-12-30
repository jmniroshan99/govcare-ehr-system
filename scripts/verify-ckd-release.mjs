// Production build QA, isolated profile. All API and other network traffic intercepted.
import {preview} from "vite";
import {readFile,mkdir} from "node:fs/promises";
import {unzipSync,strFromU8} from "fflate";
import assert from "node:assert/strict";
const {chromium}=await import(process.env.GOVCARE_PLAYWRIGHT_MODULE||"playwright");
const snapshot=JSON.parse(await readFile("verification/ckd-pdf-layout/saved-synthetic-snapshot.json","utf8"));
const {patientId,hospitalId}=snapshot;
const profile={uid:"synthetic-route-doctor",id:"synthetic-route-doctor",role:"doctor",hospitalId,status:"active",displayName:"Synthetic QA clinician",email:"synthetic@example.invalid",permissions:["PATIENT_VIEW_CLINICAL"],mfaEnabled:false};
const patient={id:patientId,hospital_id:hospitalId,full_name:"Synthetic CKD assessment",patient_no:"QA-CKD-061",date_of_birth:"1980-01-01"};
const draft={draftId:"synthetic-qa",patientId,status:"IN_PROGRESS",data:{Age:46,BMI:23,SystolicBP:138,DiastolicBP:86,FastingBloodSugar:110,HbA1c:6,SerumCreatinine:1.5,BUNLevels:27,GFR:42,ProteinInUrine:1,ACR:85,SerumElectrolytesPotassium:2,HemoglobinLevels:10.5,Edema:0,FamilyHistoryKidneyDisease:0,PreviousAcuteKidneyInjury:0,NSAIDsUse:0}};
const modelVersion="GOVCARE-CKD-LOGISTIC-1.0";
const windows=process.argv.includes("--windows");
const output="verification/ckd-zip-v61/"+(windows?"windows/":"web/");
await mkdir(output,{recursive:true});
const assessmentId=snapshot.clinicalFeatureData.latestAssessmentId;
let pdf,scenario="ok",generated=0,downloads=0;
const origin="http://127.0.0.1:18562";
const browser=await chromium.launch({headless:true,executablePath:chromium.executablePath()});
const server=await preview({build:{outDir:windows?"build/windows/web":"release/windows/ckd-zip-v61/web"},preview:{host:"127.0.0.1",port:18562,strictPort:true}});
const page=await browser.newPage({viewport:{width:1366,height:768},colorScheme:"dark",serviceWorkers:"block"});
try{
 page.setDefaultTimeout(16000);
 const errors=[];let predictions=0;
 page.on("pageerror",e=>errors.push(e.message));
 await page.addInitScript(profile=>{
  localStorage.setItem("govcare-auth-session",JSON.stringify({profile,sessionExpiresAt:Date.now()+1800000}));
  localStorage.setItem("govcare-local-auth-user",JSON.stringify({uid:profile.uid,email:profile.email,displayName:profile.displayName,intendedRole:profile.role}));
  localStorage.setItem("govcare-api-token","synthetic-browser-fixture-only");
 },profile);
 await page.route("**/*",async route=>{
  const request=route.request(),url=new URL(request.url()),path=url.pathname;
  if(!path.startsWith("/api/"))return url.origin===origin?route.continue():route.abort();
  const headers={"access-control-allow-origin":origin,"access-control-allow-headers":"*","access-control-allow-methods":"GET,POST,OPTIONS"};
  if(request.method()==="OPTIONS")return route.fulfill({status:204,headers});
  const reply=json=>route.fulfill({headers,json});
  if(path==="/api/auth/me")return reply(profile);
  if(path.endsWith("/patients/"+patientId))return reply({patient});
  if(path.endsWith("/patients"))return reply({items:[patient],total:1});
  if(path.endsWith("/workflow-drafts"))return reply({items:[draft]});
  if(path.endsWith("/workflow-drafts/"+draft.draftId))return reply(draft);
  if(path.endsWith("/ckd/validate"))return reply({patientId,requiredCount:17,readyCount:17,ready:true,missing:[],invalid:{},requiresReview:[],modelVersion});
  if(path.endsWith("/ckd/predict")){
    predictions++;
    assert.equal(request.postDataJSON().patientId,patientId);
    return reply({patientId,predictionId:assessmentId,createdAt:snapshot.generatedAt,probability:.9999,confidence:.9997,modelVersion,predictedClass:"CKD",riskCategory:"URGENT_REVIEW",importantFactors:[],recommendedActions:[]});
  }
  if(path.endsWith("/assessments/"+assessmentId+"/report")){
    generated++;
    assert.equal(request.method(),"POST");
    assert.equal(request.postDataJSON().clinicalSnapshotId,snapshot.snapshotId);
    return reply({id:"test-only",patientId:scenario==="wrong"?"different":patientId,assessmentId});
  }
  if(path.endsWith("/reports/test-only/download")){
    downloads++;
    assert.equal(request.headers().authorization,"Bearer synthetic-browser-fixture-only");
    return route.fulfill({headers,contentType:"application/pdf",body:scenario==="bad"?"Invalid PDF":pdf});
  }
  if(path.endsWith("/predictive-intelligence"))return reply(snapshot);
  if(path.endsWith("/documents"))return reply([]);
  return reply({items:[]});
 });
 await page.goto(origin+"/ai-cdss/ckd?patientId="+patientId);
 await page.getByRole("button",{name:"Restore draft"}).click();
 await page.locator(".pdf-stepper button").last().click();
 await page.getByRole("button",{name:"Run CKD Risk Assessment",exact:true}).click();
 await page.locator(".ckd-review-priorities").waitFor();
 await page.waitForTimeout(3000);
 const result=page.locator(".ckd-result-print");
 assert.match(await result.innerText(),/99\.99%/);
 assert.match(await result.innerText(),/99\.97%/);
 assert.match(await result.innerText(),/Severe low potassium/);
 const rect=await result.boundingBox();
 console.log("Result position after assessment",rect);
 assert(rect.y>=75&&rect.y<200,"Result must come into view below the header");
 await page.screenshot({path:output+"production-route.png"});
 await page.getByRole("button",{name:"Related risks",exact:true}).click();
 await page.waitForTimeout(400);
 await page.screenshot({path:output+"production-risks.png"});
 pdf=await page.pdf({format:"A4",printBackground:true,path:output+"production-print.pdf",margin:{top:"10mm",bottom:"10mm",left:"10mm",right:"10mm"}});
 // Use the synthetic print as the server PDF fixture, then verify byte-for-byte preservation.
 await page.locator('[data-filter="Urgent"]').click();
 const zip=page.getByRole("button",{name:"Download all results (ZIP)"});
 const files=[];
 page.on("download",item=>files.push(item));
 const [download]=await Promise.all([page.waitForEvent("download"),zip.click()]);
 assert.equal(download.suggestedFilename(),"GovCare-CKD-results.zip");
 const file=output+"Synthetic-CKD-results.zip";
 await download.saveAs(file);
 const entries=unzipSync(await readFile(file));
 assert.equal(Object.keys(entries).length,4);
 assert.ok(pdf.equals(entries["01-CKD-assessment.pdf"]));
 const summary=strFromU8(entries["02-Clinical-summary.txt"]);
 assert.match(summary,/99\.99%/);assert.match(summary,/99\.97%/);
 assert.match(summary,/Severe low potassium/);assert.match(summary,/Missing/);
 const cards=strFromU8(entries["03-Related-risks.csv"]);
 assert.equal(cards.trim().split("\r\n").length,10);
 assert.match(cards,/Cardiovascular/);assert.match(cards,/Kidney function/);
 const rows=strFromU8(entries["04-Measurements.csv"]);
 assert.equal(rows.trim().split("\r\n").length,9);
 await zip.evaluate(el=>el.scrollIntoView({block:"center"}));
 await page.waitForTimeout(500);
 await page.screenshot({path:output+"zip-control.png"});
 scenario="wrong";await zip.click();
 await page.getByText(/association could not be verified/).waitFor();
 assert.equal(downloads,1);
 scenario="bad";await zip.click();
 await page.getByText(/not a valid PDF/).waitFor();
 assert.equal(files.length,1);assert.equal(downloads,2);assert.equal(generated,3);
 console.log("ZIP passed: identical PDF, summary, 9 cards even under Urgent, 8 verified measurements, wrong patient and malformed PDF blocked.");
 assert.deepEqual(errors,[]);assert.equal(predictions,1);
 console.log("Production route passed. Synthetic draft, assessment, both percentages, priority alert and related risks.");
}catch(e){console.error((await page.locator("body").innerText()).slice(-550));throw e;}
finally{await browser.close();server.httpServer.closeAllConnections();server.httpServer.close();}
