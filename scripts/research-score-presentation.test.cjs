const test=require('node:test'),assert=require('node:assert/strict'),fs=require('node:fs'),path=require('node:path'),ts=require('typescript');
const source=fs.readFileSync(path.join(__dirname,'../src/lib/researchScorePresentation.ts'),'utf8');
const moduleValue={exports:{}};
new Function('exports','module',ts.transpileModule(source,{compilerOptions:{target:ts.ScriptTarget.ES2022,module:ts.ModuleKind.CommonJS}}).outputText)(moduleValue.exports,moduleValue);
const {researchScorePercent,formatResearchScorePercent}=moduleValue.exports;
test('research score percentage is a single scale conversion with a finite bounded input',()=>{
  assert.ok(Math.abs(researchScorePercent(.0691742990165768)-6.91742990165768)<1e-12);
  assert.equal(formatResearchScorePercent(.0691742990165768),'6.92%');
  for(const value of [null,undefined,'0.5',NaN,Infinity,-.1,1.1]){assert.equal(researchScorePercent(value),null);assert.equal(formatResearchScorePercent(value),'Unavailable');}
});
test('exact endpoints are retained while nonzero tiny scores are not displayed as zero',()=>{
  assert.equal(formatResearchScorePercent(0),'0.00%');assert.equal(formatResearchScorePercent(1),'100.00%');
  assert.equal(formatResearchScorePercent(.00001),'<0.01%');assert.equal(formatResearchScorePercent(.999999),'>99.99%');
});
