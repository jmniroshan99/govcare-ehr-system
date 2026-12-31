// Exercise the real archive component against isolated, synthetic API replies only.
import assert from "node:assert/strict";
import {readFile} from "node:fs/promises";
import {createServer} from "vite";
import react from "@vitejs/plugin-react";
const {chromium}=await import(process.env.GOVCARE_PLAYWRIGHT_MODULE||"playwright");
const pdf=await readFile(new URL("../output/pdf/GovCare-CKD-Summary.pdf",import.meta.url));
const server=await createServer({
  configFile:false,envFile:false,plugins:[react()],server:{host:"127.0.0.1",port:0,watch:null,hmr:false},
  optimizeDeps:{entries:["src/components/ai/CkdGeneratedReports.tsx"]},
  define:{"import.meta.env.VITE_API_BASE_URL":JSON.stringify("")},logLevel:"error"
});
let browser;
try {
  await server.listen();
  const site="http://127.0.0.1:"+server.httpServer.address().port;
  browser=await chromium.launch({headless:true,channel:process.env.GOVCARE_CHROMIUM_CHANNEL||"chrome"});
  const page=await browser.newPage({acceptDownloads:true});
  page.setDefaultTimeout(10000);
  const errors=[],calls=[];
  page.on("pageerror",e=>errors.push(e.message));
  const legacy={id:"old",reportUuid:"historic",patientId:"synthetic",assessmentId:"test",
    version:1,generatedAt:"2026-01-01T00:00:00Z",assessmentDate:"2026-01-01T00:00:00Z",
    position:1,fileName:"original.pdf",documentStatus:"VERIFIED"};
  const latest={...legacy,id:"new",version:2,reportUuid:"demo",fileName:"govcare-ckd-summary-demo.pdf"};
  let generated=false,restricted=false,reviewed=false;
  await page.route("**/*",async route=>{
    const url=new URL(route.request().url());
    if(url.origin!==site)return route.abort();
    if(url.pathname==="/qa"){
      const body=await server.transformIndexHtml("/qa",`<div id="app"></div>
        <script type="module">
        import React from "react";
        import {createRoot} from "react-dom/client";
        import {CkdGeneratedReports} from "/src/components/ai/CkdGeneratedReports.tsx";
        createRoot(document.getElementById("app")).render(React.createElement(CkdGeneratedReports,{patientId:"synthetic"}));
        </script>`);
      return route.fulfill({contentType:"text/html",body});
    }
    if(!url.pathname.startsWith("/api/"))return route.continue();
    const path=url.pathname.split("/assessments/")[1];
    calls.push(path);
    if(path==="patients/synthetic/reports"){
      const items=generated?[latest,{...legacy,position:2}]:[legacy];
      return route.fulfill({json:{items,total:items.length,matched:items.length,patientId:"synthetic",
        canDoctorReview:!restricted,canRead:!restricted,canPrint:!restricted,canDownload:!restricted,canGenerate:!restricted}});
    }
    if(path==="test/doctor-review"){
      if(route.request().method()==="POST"){
        assert.deepEqual(route.request().postDataJSON(),{patientId:"synthetic",acknowledged:true});
        assert.ok(!reviewed);
        reviewed=true;
      } else assert.equal(url.searchParams.get("patientId"),"synthetic");
      return route.fulfill({json:{patientId:"synthetic",assessmentId:"test",assessedAt:legacy.assessmentDate,
        status:reviewed?"REVIEWED":"AWAITING_REVIEW",suggestedCode:"N18.31",
        ...(reviewed?{reviewedBy:"Dr Synthetic",reviewedAt:legacy.generatedAt}:{})}});
    }
    if(path==="test/report"){
      assert.equal(route.request().postDataJSON().baseReportId,"old");
      generated=true;
      return route.fulfill({json:latest});
    }
    if(path==="reports/old/preview")return route.fulfill({contentType:"application/pdf",body:pdf});
    if(/^reports\/new\/(preview|download|print)$/.test(path))return route.fulfill({contentType:"application/pdf",body:pdf});
    return route.fulfill({status:403});
  });
  const button=name=>page.getByRole("button",{name,exact:true});
  await page.goto(site+"/qa");
  await page.getByRole("button",{name:/Generated Reports/}).click();
  await button("Doctor review").click();
  await page.getByText("N18.31",{exact:true}).waitFor();
  assert.ok(await button("Mark as reviewed").isDisabled());
  await page.getByRole("checkbox",{name:/I have reviewed/}).check();
  await button("Mark as reviewed").click();
  await page.getByText(/Dr Synthetic/).waitFor();
  assert.ok(reviewed);
  assert.equal(await button("Mark as reviewed").count(),0);
  await button("Close").click();
  await button("Preview Report").click();
  await page.getByText(/keeps its original page count/).waitFor();
  await page.locator("dialog").getByText("Generate 2-Page PDF").click();
  await page.locator("dialog").getByText("Generate 2-Page PDF").click();
  await page.locator("dialog iframe[src^='blob:']").waitFor();
  assert.ok(calls.includes("reports/new/preview"));
  assert.ok(!calls.includes("reports/new/download"));
  const preview=await page.locator("dialog iframe").evaluate(async frame=>Array.from(new Uint8Array(await (await fetch(frame.src)).arrayBuffer())));
  assert.deepEqual(Buffer.from(preview),pdf);
  const downloading=page.waitForEvent("download");
  await page.locator("dialog").getByText("Download PDF").click();
  const file=await downloading;
  assert.deepEqual(await readFile(await file.path()),pdf);
  await button("Print").click();
  await page.getByText(/If the print dialog/).waitFor().catch(async e=>{console.log(calls,errors,await page.locator("dialog").innerText());throw e;});
  assert.ok(calls.includes("reports/new/print"));
  await button("Close report").click();
  await page.getByText("historic",{exact:true}).waitFor();
  assert.equal(await page.getByText("Two-Page Clinical Summary",{exact:true}).count(),1);
  const before=calls.length;
  await page.evaluate(()=>window.dispatchEvent(new CustomEvent("govcare:ckd-report-preview",
    {detail:{id:"new",patientId:"another",assessmentId:"test"}})));
  restricted=true;
  await button("Refresh").click();
  await button("Preview Report").first().waitFor({state:"detached"});
  for(const name of ["Doctor review","View doctor review","Generate 2-Page PDF","Download PDF","Print PDF"])assert.equal(await button(name).count(),0);
  assert.deepEqual(calls.slice(before),["patients/synthetic/reports"]);
  assert.deepEqual(errors,[]);
  console.log("PASS - doctor review, explicit confirmation, new version, exact preview bytes, download, print request, legacy history, patient isolation, restricted actions");
} finally {
  await browser?.close();
  await server.close();
}
