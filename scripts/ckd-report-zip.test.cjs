const test=require("node:test"),assert=require("node:assert/strict");
const ts=require("typescript"),fs=require("node:fs"),path=require("node:path");
const {unzipSync,strFromU8}=require("fflate");
function load(file){
  const code=ts.transpileModule(fs.readFileSync(file+".ts","utf8"),{
    compilerOptions:{target:ts.ScriptTarget.ES2022,module:ts.ModuleKind.CommonJS},
  }).outputText;
  const exports={};
  new Function("exports","require",code)(exports,key=>key.startsWith(".")?load(path.resolve(path.dirname(file),key)):require(key));
  return exports;
}
const {ckdReportZip}=load(path.resolve(__dirname,"../src/components/ai/ckdReportZip"));
const fixture=require("../verification/ckd-pdf-layout/saved-synthetic-snapshot.json");
async function reports(renalTimeline){
  const data={...fixture,renalTimeline};
  const blob=await ckdReportZip({predictionId:"qa",createdAt:fixture.generatedAt,probability:null,confidence:null},
    data,new Blob(["%PDF-synthetic"]));
  assert.equal(blob.type,"application/zip");
  return unzipSync(new Uint8Array(await blob.arrayBuffer()));
}
test("absent history and model scores stay unavailable in the ZIP",async()=>{
  const entries=await reports(undefined);
  const text=strFromU8(entries["02-Clinical-summary.txt"]);
  assert.match(text,/Timeline unavailable/);
  assert.match(text,/Screening model score \(%\)  Unavailable/);
  assert.equal(strFromU8(entries["04-Measurements.csv"]).trim().split("\r\n").length,1);
});
test("measurement export excludes ineligible rows and escapes spreadsheet formulas",async()=>{
  const item={metric:"=2+2",source:"x\"y,z",value:0,unit:"test",included:true,sourceVerified:true,observedAt:fixture.generatedAt};
  const entries=await reports({sources:[item,{...item,sourceVerified:false},{...item,observedAt:null},{...item,included:false},{...item,value:null}]});
  const csv=strFromU8(entries["04-Measurements.csv"]);
  assert.equal(csv.trim().split("\r\n").length,2);
  assert.match(csv,/"'=2\+2",0,"test"/);
  assert.match(csv,/"x""y,z"/);
});
