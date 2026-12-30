const test=require("node:test"),assert=require("node:assert/strict");
const ts=require("typescript"),fs=require("node:fs"),path=require("node:path");
function source(name){
  const src=fs.readFileSync(path.resolve(__dirname,"../src/lib/"+name+".ts"),"utf8");
  const values={};
  new Function("exports",ts.transpileModule(src,{compilerOptions:{target:ts.ScriptTarget.ES2022,module:ts.ModuleKind.CommonJS}}).outputText)(values);
  return values;
}
const {measurement,clinicalText,ckdDate,reviewFindings,promptPriority}=source("ckdDisplay");
const {formatResearchScorePercent}=source("researchScorePresentation");
test("normalized CKD model scores stay on one presentation scale",()=>{
  for(const [n,label] of [[.9999,"99.99%"],[.9997,"99.97%"],[.8564,"85.64%"],[.4532,"45.32%"],[.125,"12.50%"],[99.99,"Unavailable"],[null,"Unavailable"]])
    assert.equal(formatResearchScorePercent(n),label);
});
test("measurements retain their units' precision and dated explanations use Sri Lankan time",()=>{
  assert.equal(measurement("potassium",2),"2.0");
  assert.equal(measurement("hemoglobin",10.5),"10.5");
  assert.equal(measurement("creatinine",1.5),"1.50");
  assert.equal(measurement("potassium",null),"Unavailable");
  assert.equal(clinicalText("2.17216604166667 days, 0.10000000000000009 and 7.1428571428571495%"),"2.17 days, 0.10 and 7.14%");
  assert.match(ckdDate("2026-10-22T07:17:55.146Z"),/22 Oct 2026 .*12:47 pm SLST/i);
  assert.equal(ckdDate("2026-10-22"),"22 Oct 2026");
  assert.equal(ckdDate(null),"Date unverified");
});
test("duplicate flags retain the highest assigned priority without changing the source",()=>{
  const flag={module:"hyperkalemia",finding:"Synthetic alert",sourceSnapshot:"qa",priority:"CLINICAL_REVIEW"};
  const urgent={...flag,priority:promptPriority};
  const separate={...flag,module:"anemia"};
  const patientReviewSummary=Object.freeze([separate,urgent,flag]);
  assert.deepEqual(reviewFindings({patientReviewSummary}),[urgent,separate]);
  assert.equal(patientReviewSummary.length,3);
});
