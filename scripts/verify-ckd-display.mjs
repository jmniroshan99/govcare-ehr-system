// Exercise the real CKD result components with a saved software test snapshot, offline.
import {spawn} from "node:child_process";
import {createServer} from "vite";
import assert from "node:assert/strict";
import {readFile, writeFile, mkdir} from "node:fs/promises";
import {fileURLToPath} from "node:url";

const {chromium}=await import(process.env.GOVCARE_PLAYWRIGHT_MODULE || "playwright");
const output=fileURLToPath(new URL("../verification/ckd-display-v61/",import.meta.url));
await mkdir(output,{recursive:true});
const before=process.argv.includes("--before");
const snapshot=JSON.parse(await readFile("verification/ckd-pdf-layout/saved-synthetic-snapshot.json","utf8"));
// The archived PDF source pre-dates the live review envelope.
if(before) for(const key of snapshot.moduleOrder) snapshot[key].moduleReviewState ??= snapshot[key].clinicalAssessment.review.status;
const html=`<!doctype html><html lang="en"><head><meta charset="UTF-8"/><meta name="viewport" content="width=device-width,initial-scale=1"></head>
<body style="margin:0;background:var(--bg-primary)"><main id="root" style="margin:auto;max-width:1540px;padding:clamp(8px,2vw,28px)"></main>
<script type="module">
import React from "react";
import {createRoot} from "react-dom/client";
import {MemoryRouter} from "react-router-dom";
import {CKDRiskResultDashboard} from "/src/components/ai/CKDRiskResultDashboard.tsx";
import "/src/index.css";
const d=await fetch('/snapshot').then(r=>r.json());
const patient={id:d.patientId,hospital_id:d.hospitalId,full_name:'Synthetic CKD assessment',patient_no:'QA-CKD-061',date_of_birth:'1980-01-01'};
const result={patientId:d.patientId,predictionId:d.clinicalFeatureData.latestAssessmentId,createdAt:d.generatedAt,
 probability:.9999,confidence:.9997,modelVersion:"GOVCARE-CKD-LOGISTIC-1.0",predictedClass:"CKD",riskCategory:"URGENT_REVIEW",
 importantFactors:[],recommendedActions:[],confirmationStatus:"AWAITING_REVIEW"};
const root=createRoot(document.getElementById("root"));
window.draw=(patch={})=>root.render(React.createElement(MemoryRouter,null,React.createElement(CKDRiskResultDashboard,
 {patient,result:{...result,...patch},values:{SerumCreatinine:1.5},sources:{}})));
window.draw();
</script></body></html>`;
const server=await createServer({define:{"import.meta.env.VITE_API_BASE_URL":JSON.stringify("http://127.0.0.1:18561")},server:{host:"127.0.0.1",port:18561,strictPort:true},plugins:[{
 name:"synthetic-ckd-screen",configureServer(vite){vite.middlewares.use(async(req,res,next)=>{
   if(req.url==="/snapshot"||req.url.endsWith("/predictive-intelligence")){
     res.setHeader("Content-Type","application/json");res.end(JSON.stringify(snapshot));return;
   }
   if(req.url.startsWith("/api/")){res.statusCode=404;res.end();return;}
   if(req.url!=="/ckd-qa") return next();
   res.setHeader("Content-Type","text/html");res.end(await vite.transformIndexHtml("/ckd-qa",html));
 });}
}]});
await server.listen();
let browser;
try{
 if(process.env.GOVCARE_CKD_WEBVIEW_TEST){
   await new Promise((resolve,reject)=>{
     const app=spawn(process.env.GOVCARE_CKD_WEBVIEW_TEST,[output+"webview2.png"],{windowsHide:true,stdio:"inherit",timeout:45000});
     app.on("error",reject);app.on("exit",code=>code===0?resolve():reject(Error("WebView2 check failed: "+code)));
   });
 }
 browser=await chromium.launch({headless:true,executablePath:chromium.executablePath()});
 const page=await browser.newPage({reducedMotion:"reduce"});
 const errors=[];let requests=0,historyRequests=0;
 page.on("pageerror",e=>errors.push(e.message));
 await page.route("**/*",route=>{
  const url=new URL(route.request().url());
  if(url.pathname.endsWith("/predictions")){
    if(route.request().method()==="GET")historyRequests++;
    return route.fulfill({headers:{"Access-Control-Allow-Origin":"*","Access-Control-Allow-Headers":"*"},
      json:{items:[{predictionId:"qa",probability:.4532,confidence:.8564,reviewStatus:"REVIEWED",createdAt:snapshot.generatedAt}]}});
  }
  if(url.pathname==="/snapshot"||url.pathname.endsWith("/predictive-intelligence")){
   if(url.pathname!=="/snapshot"&&route.request().method()==="GET")requests++;
   return route.fulfill({status:200,headers:{"Access-Control-Allow-Origin":"*","Access-Control-Allow-Headers":"*"},json:snapshot});
  }
  if(url.port==="18561"&&!url.pathname.startsWith("/api/"))return route.continue();
  return route.abort();
 });
 await page.goto("http://127.0.0.1:18561/ckd-qa");
 await page.locator(".ckd-related-dashboard").waitFor({timeout:25000}).catch(async e=>{throw Error(errors+" "+(await page.locator("body").innerText()).slice(-450)+e)});
 const capture=async(name)=>page.screenshot({path:output+name+".png"});
 const checks=[];
 for(const theme of ["dark","light"]){
  await page.evaluate(t=>{document.documentElement.classList.toggle("dark",t==="dark");document.documentElement.dataset.theme=t;},theme);
  for(const [width,height] of [[1920,1080],[1366,768],[1280,720],[1024,768],[390,844]]){
   if(before&&![1366,390].includes(width))continue;
   await page.setViewportSize({width,height});
   await page.evaluate(()=>window.scrollTo(0,0));
   await page.waitForTimeout(260);
   const overflow=await page.evaluate(()=>document.documentElement.scrollWidth-innerWidth);
   const label=(before?"before":"after")+"-"+theme+"-"+width;
   if(!before)assert(overflow<=1,label+" overflow "+overflow);
   await capture(label);
   if(!before&&width===1366){
    const review=await page.evaluate(()=>{
      const luma=rgb=>rgb.map(n=>n/255).map(n=>n<=.04045?n/12.92:((n+.055)/1.055)**2.4).reduce((s,n,i)=>s+n*[.2126,.7152,.0722][i],0);
      const color=s=>s.match(/[.0-9]+/g)?.map(Number);
      const ratios=[];
      for(const el of document.querySelectorAll(".ckd-score-grid *, .ckd-limit, .ckd-totals *, .ckd-review-priorities *, .ckd-risk-card *, .ckd-related-header *")){
        if(el.closest("details:not([open]) > :not(summary)")||!el.checkVisibility()||!el.getClientRects().length||!Array.from(el.childNodes).some(n=>n.nodeType===3&&n.textContent.trim()))continue;
        const style=getComputedStyle(el);
        let bg, parent=el;
        while(parent){
          bg=color(getComputedStyle(parent).backgroundColor);
          if(bg?.length===3||bg?.[3]===1)break;
          parent=parent.parentElement;
        }
        if(!bg||bg.length!==3)continue;
        const fg=luma(color(style.color).slice(0,3)),back=luma(bg);
        const ratio=(Math.max(fg,back)+.05)/(Math.min(fg,back)+.05);
        ratios.push({ratio,text:el.textContent.slice(0,50),foreground:style.color,bg,tag:el.className});
      }
      return {count:ratios.length,worst:ratios.sort((a,b)=>a.ratio-b.ratio)[0]};
    });
    console.log("Contrast",theme,JSON.stringify(review));
    assert(review.count>45&&review.worst.ratio>=4.5);
   }
   if(width===1366){
    await page.locator(".ckd-related-dashboard").evaluate(el=>el.scrollIntoView({block:"start",behavior:"instant"}));
    await capture(label+"-risks");
   }
   checks.push({theme,width,height,overflow});
  }
 }
 if(!before){
  const text=()=>page.locator("body").innerText();
  assert.match(await text(),/99\.99%/);assert.match(await text(),/99\.97%/);
  assert.match(await text(),/Severe low potassium/i);
  await page.setViewportSize({width:1366,height:768});
  await page.locator(".ckd-risk-card").first().evaluate(el=>el.scrollIntoView({block:"start",behavior:"instant"}));
  await capture("after-assessments");
  await page.locator(".ckd-related-why>summary").click();
  await page.locator(".ckd-related-why").evaluate(el=>el.scrollIntoView({block:"start",behavior:"instant"}));
  await capture("after-why");
  await page.locator(".ckd-related-why>summary").click();
  assert.equal(historyRequests,0);
  await page.getByRole("button",{name:"History",exact:true}).click();
  await page.locator(".ckd-timeline").waitFor({timeout:5000});
  assert.match(await text(),/45.32%/);assert.match(await text(),/85.64%/);
  await page.locator(".ckd-history>summary").click();
  await page.pdf({path:output+"browser-print.pdf",format:"A4",printBackground:true,margin:{top:"10mm",bottom:"10mm",left:"10mm",right:"10mm"}});
  await page.getByRole("button",{name:"Trends",exact:true}).first().click();
  await page.locator('[aria-label="Renal trend measurement"]').waitFor();
  await page.locator('[aria-label="Renal trend measurement"]').selectOption('potassium');
  for(const range of ["7","30","3","6","12","all"])await page.locator('[aria-label="Renal trend time range"]').selectOption(range);
  await page.waitForTimeout(450);
  await page.locator(".renal-trends").evaluate(el=>el.scrollIntoView({block:"start",behavior:"instant"}));
  await capture("after-trends");
  const choose=key=>page.locator('[aria-label="Renal trend measurement"]').selectOption(key);
  for(const key of ["systolic","diastolic","creatinine","egfr","hemoglobin"])await choose(key);
  await page.locator(".recharts-line-dot").first().waitFor({timeout:4000});
  await page.locator(".renal-trends-plot").evaluate(el=>el.scrollIntoView({block:"start",behavior:"instant"}));
  await capture("after-chart");
  await page.setViewportSize({width:390,height:844});
  await page.waitForTimeout(400);
  await page.locator(".renal-trends-plot").evaluate(el=>el.scrollIntoView({block:"start",behavior:"instant"}));
  await capture("after-chart-mobile");
  assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth-innerWidth),0);
  for(const [score,expected] of [[0,"0.00%"],[.125,"12.50%"],[.4532,"45.32%"],[.8564,"85.64%"],[1,"100.00%"],[null,"Unavailable"],[45.32,"Unavailable"],[-1,"Unavailable"]]){
    await page.evaluate(s=>window.draw({probability:s,confidence:s}),score);
    await page.waitForFunction(label=>document.querySelector(".ckd-score-ring")?.textContent.includes(label),expected);
  }
  assert.equal(requests,1);assert.equal(historyRequests,1);assert.deepEqual(errors,[]);
  // Exercise verified, incompatible and unverified observations independently of the saved fixture.
  const pressure=structuredClone(snapshot);
  for(const k of ["systolic","diastolic"]){
    const source=pressure.clinicalFeatureData.current[k];
    pressure.clinicalFeatureData.history[k]=[0,1,2,3].map(i=>({...source,
      sourceVerified:i!==2,unit:i===3?"different":"mmHg",value:source.value+i,
      sourceId:"qa-"+k+"-"+i,observedAt:"2026-10-2"+i+"T01:00:00Z"}));
  }
  pressure.clinicianReviewStatus={state:"REVIEWED",pendingModules:0};
  const other=await browser.newPage({viewport:{width:1280,height:720}});
  other.on("pageerror",e=>errors.push(e.message));
  await other.route("**/*",r=>{
    const url=new URL(r.request().url());
    if(url.pathname.endsWith("/predictive-intelligence"))return r.fulfill({json:pressure});
    return url.port==="18561"?r.continue():r.abort();
  });
  await other.goto("http://127.0.0.1:18561/ckd-qa");
  await other.getByRole("button",{name:"Trends",exact:true}).click();
  for(const key of ["systolic","diastolic"]){
    await other.locator('[aria-label="Renal trend measurement"]').selectOption(key);
    await other.waitForFunction(()=>document.querySelectorAll(".recharts-line-dot").length===2,null,{timeout:5000});
  }
  assert.match(await other.locator(".ckd-score-grid").innerText(),/REVIEWED/);
  assert.deepEqual(errors,[]);
  await other.close();
 }
 console.log(JSON.stringify({checks,requests,historyRequests,errors}));
} finally {await browser?.close();await server.close();}
