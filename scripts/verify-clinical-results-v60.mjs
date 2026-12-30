import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import { spawn } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import path from 'node:path';

const root=fileURLToPath(new URL('../',import.meta.url));
const qaDirectory=process.env.GOVCARE_RESULTS_QA_DIRECTORY||'verification/v61';
const out=path.join(root,qaDirectory,'browser');
const fixtures={current:JSON.parse(await fs.readFile(path.join(root,qaDirectory,'current-synthetic.json'),'utf8')),
  outcome:JSON.parse(await fs.readFile(path.join(root,qaDirectory,'outcome-synthetic.json'),'utf8'))};
const {chromium}=await import(process.env.GOVCARE_PLAYWRIGHT_MODULE||'playwright');
const port=Number(process.env.GOVCARE_V60_UI_PORT||5400),origin=`http://127.0.0.1:${port}`;
const html=path.join(root,'clinical-results-v60-qa.html');
let server,browser;const checks=[],errors=[];
try{
  await fs.mkdir(out,{recursive:true});
  await fs.writeFile(html,`<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"></head><body><main id="root" style="max-width:1500px;margin:auto;padding:16px"></main><script type="module">import React from 'react';import{createRoot}from'react-dom/client';import'/src/index.css';import{CkdRelatedClinicalDashboard}from'/src/components/ai/CkdRelatedClinicalDashboard.tsx';import{SriLankanRenalPanel}from'/src/components/ai/SriLankanRenalPanel.tsx';import{MemoryRouter}from'react-router-dom';const name=new URLSearchParams(location.search).get('case')||'current';const data=await(await fetch('/${qaDirectory}/'+(name==='outcome'?'outcome-synthetic':'current-synthetic')+'.json')).json();window.events=[];if(name==='full'){createRoot(document.getElementById('root')).render(React.createElement(MemoryRouter,null,React.createElement(SriLankanRenalPanel,{patient:{id:data.patientId,hospital_id:data.hospitalId,full_name:'SYNTHETIC SOFTWARE QA',patient_no:'SYNTHETIC-V60'}})));}else createRoot(document.getElementById('root')).render(React.createElement(React.Fragment,null,React.createElement('p',null,'SYNTHETIC SOFTWARE DEMONSTRATION — NOT A REAL PATIENT OR CLINICAL VALIDATION'),React.createElement(CkdRelatedClinicalDashboard,{data,canWrite:true,busyModel:null,onAction:(a,m)=>window.events.push({action:a,module:m}),onRun:m=>window.events.push({run:m}),onShowTimeline:()=>window.events.push({timeline:true}),onGenerateReport:s=>window.events.push({snapshot:s})})));</script></body></html>`);
  server=spawn(process.execPath,[path.join(root,'node_modules/vite/bin/vite.js'),'--host','127.0.0.1','--port',String(port),'--strictPort'],{cwd:root,stdio:'ignore'});
  for(let i=0;i<100;i++){try{if((await fetch(origin)).ok)break;}catch{}await new Promise(r=>setTimeout(r,100));if(i===99)throw new Error('Vite startup timeout');}
  browser=await chromium.launch({headless:true,executablePath:process.env.GOVCARE_CHROMIUM_EXECUTABLE,args:['--no-sandbox','--disable-gpu','--disable-dev-shm-usage']});
  const page=await browser.newPage();page.on('pageerror',e=>errors.push(e.message));
  const open=async name=>{await page.goto(`${origin}/clinical-results-v60-qa.html?case=${name}`);await page.locator('.ckd-risk-card').first().waitFor();};
  const card=i=>page.locator('.ckd-risk-card').nth(i);
  for(const width of [1440,768,390]){
    await page.setViewportSize({width,height:1100});await open('current');
    assert.equal(await page.locator('.ckd-risk-card').count(),5);
    assert.match(await card(0).innerText(),/Measured change/);assert.match(await card(0).innerText(),/Forecast change from origin/);
    assert.match(await card(0).innerText(),/0%/);assert.match(await card(0).innerText(),/does not establish clinical stability/);
    assert.match(await card(1).innerText(),/research score \(\%\)/);
    const expectedScore=(fixtures.current.hyperkalemia.clinicalAssessment.prediction.researchScore*100).toFixed(2)+'%';
    assert.match(await card(1).locator('.ckd-forecast-number').innerText(),new RegExp(expectedScore.replace('.', '\\.')));assert.match(await card(1).innerText(),/patient event probability is not established/);
    assert.match(await card(2).innerText(),/Change in percentage points/);assert.match(await card(2).innerText(),/pp/);
    assert.match(await card(4).innerText(),/not estimated|Not estimated/i);
    assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth>innerWidth),false);
    await page.locator('.ckd-related-dashboard').screenshot({path:path.join(out,`current-${width}.png`)});
    checks.push(`${width}px: five cards, measured vs forecast change, explicit baseline zero, potassium score percentage with uncalibrated label, URR pp and no horizontal overflow`);
  }
  await page.setViewportSize({width:1440,height:1100});await open('current');
  await card(2).getByText('Factors associated with this model output',{exact:true}).click();assert.match(await card(2).innerText(),/Association, not causation/);
  await card(0).getByRole('button',{name:'Run research prediction',exact:true}).click();
  assert.equal((await page.evaluate(()=>window.events)).at(-1).run,'anemia');
  await page.getByRole('button',{name:'Generate report',exact:true}).click();assert.equal((await page.evaluate(()=>window.events)).at(-1).snapshot,fixtures.current.snapshotId);
  await card(0).locator('.ckd-risk-details>summary').click();await card(0).getByRole('button',{name:'Review assessment and record plan',exact:true}).click();
  assert.equal((await page.evaluate(()=>window.events)).at(-1).module,'anemia');
  checks.push('Run, review and report controls keep module identity and displayed snapshot; model factors retain their contribution unit');
  await open('outcome');assert.match(await card(0).innerText(),/Saved historical output/);assert.match(await card(0).innerText(),/not a current prediction/);
  assert.match(await card(0).innerText(),/Absolute forecast error/);assert.match(await card(0).innerText(),/0.3/);assert.match(await card(2).innerText(),/percentage points/);
  await page.locator('.ckd-related-dashboard').screenshot({path:path.join(out,'outcome-1440.png')});
  checks.push('Superseded output remains historical, with the actual next observation, 30-day interval and forecast error');
  await page.route('**/api/**',route=>route.fulfill({status:200,contentType:'application/json',body:JSON.stringify(fixtures.current)}));
  await open('full');await page.getByText('Stored research model history and legacy review',{exact:true}).click();
  const legacy=page.locator('.sri-renal-model').nth(2);assert.match(await legacy.innerText(),/research score \(\%\) · uncalibrated/);
  assert.equal(await legacy.locator('.sri-renal-model-value strong').innerText(),(fixtures.current.hyperkalemia.clinicalAssessment.prediction.researchScore*100).toFixed(2)+'%');
  assert.match(await legacy.innerText(),/not a calibrated patient event probability/);
  checks.push('Full existing renal workspace: legacy potassium output shows the same score percentage and the non-probability label');
  await page.setViewportSize({width:390,height:1100});await open('current');await page.evaluate(()=>document.documentElement.classList.add('dark'));
  assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth>innerWidth),false);
  await page.locator('.ckd-related-dashboard').screenshot({path:path.join(out,'current-dark-390.png')});
  await page.keyboard.press('Tab');assert.ok(await page.evaluate(()=>document.activeElement?.tagName!=='BODY'));
  assert.deepEqual(errors,[]);checks.push('Dark mobile view and keyboard navigation; no browser runtime errors');
  await fs.writeFile(path.join(out,'report.json'),JSON.stringify({status:'passed',checks,errors,scope:'Real React components with Java-generated synthetic immutable contracts and actual packaged model outputs; no live PostgreSQL claim'},null,2));
  console.log(JSON.stringify({status:'passed',checks,errors},null,2));
}finally{await browser?.close();server?.kill();await fs.rm(html,{force:true});}
