const test=require("node:test"),assert=require("node:assert/strict");
const ts=require("typescript"),fs=require("node:fs"),path=require("node:path");
function source(name){
  const src=fs.readFileSync(path.resolve(__dirname,"../src/lib/"+name+".ts"),"utf8");
  const values={};
  new Function("exports","require",ts.transpileModule(src,{compilerOptions:{target:ts.ScriptTarget.ES2022,module:ts.ModuleKind.CommonJS}}).outputText)(values,name=>source(path.basename(name)));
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

const {clinicalSummary,matchesFilter,measurementSummary}=source("ckdRiskSummary");
test("only an explicit, complete, dated routine result can enter the Normal filter",()=>{
  const a={status:"CALCULATED",currentAt:"2026-12-01T00:00:00Z",currentValue:14,
    clinicalSignal:{code:"NOT_BELOW_ADULT_HB_REFERENCE",reviewPriority:"ROUTINE_EVIDENCE_REVIEW",abnormal:false}};
  const normal=patch=>matchesFilter(clinicalSummary("anemia",{...a,...patch}),"Normal");
  assert.equal(normal({}),true);
  for(const patch of [{currentValue:null},{currentAt:null},{status:"PARTIALLY_CALCULATED"},{clinicalSignal:undefined},
      {evidenceQuality:{status:"SOURCE_REVIEW_REQUIRED"}},{clinicalSignal:{...a.clinicalSignal,currentRelevance:"HISTORICAL_CURRENT_RELEVANCE_UNVERIFIED"}},
      {coverage:{recordedCount:1,requiredCount:2}},{clinicalSignal:{...a.clinicalSignal,code:"NOT_ASSESSED"}}]){
    assert.equal(normal(patch),false);
  }
});
test("missing clinical input and urgent flags remain independently filterable",()=>{
  const summary=clinicalSummary("hyperkalemia",{status:"INSUFFICIENT_DATA",
    clinicalSignal:{reviewPriority:promptPriority,label:"Urgent test result",abnormal:true},
    requirements:[{required:true,label:"Collection time",action:"ADD_CLINICAL_HISTORY",focusKey:"potassium",satisfied:false}]});
  assert.equal(summary.action.focusKey,"potassium");
  assert.ok(matchesFilter(summary,"Urgent")&&matchesFilter(summary,"Missing data"));
  assert.match(summary.alert,/Collection time/);
  assert.equal(summary.reason,"Urgent test result");
});
test("forecasts distinguish valid scores, service errors, saved history and unavailable models",()=>{
  const label=patch=>clinicalSummary("hyperkalemia",{status:"CALCULATED",currentValue:2,
    prediction:{validity:"CURRENT_VERIFIED_INPUTS",researchScore:.4521,...patch}}).forecast;
  assert.match(label({}),/45.21%/);
  assert.match(label({status:"ERROR"}),/service error/);
  assert.match(label({status:"MODEL_UNAVAILABLE"}),/No prediction model/);
  assert.match(label({validity:"STALE",savedResearchScore:.4521}),/Previous forecast/);
  assert.doesNotMatch(label({researchScore:45.21}),/%/);
  assert.equal(measurementSummary({},"egfr").action.focusKey,"egfr");
  assert.equal(measurementSummary({cardiovascularMonitoring:{bloodPressurePair:{verified:false,systolic:{available:true}}}},"systolic").action.focusKey,"diastolic");
});
