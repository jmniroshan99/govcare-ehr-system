"""Standalone HTML and linked aggregate tables for the audited monthly export."""
from base64 import b64encode
import pandas as pd
from .figures import CAPTIONS
from .cohort import K
from .models import LOGIT,SINGLE,SELECT


def report(manifest,out):
    def read(file):
        return pd.read_csv(out/(file+".csv"))
    def table(df):
        html=df.rename(columns=lambda c:c.replace("_"," ")).to_html(index=False,na_rep="—",border=0,
            justify="left",float_format=lambda f:f"{f:.4f}")
        return '<div class="table">'+html+'</div>'
    def figures(*numbers):
        html='<div class="plots">'
        for n in numbers:
            title,caption=CAPTIONS[n-1]
            data=b64encode((out/f"figure-{n:02}.png").read_bytes()).decode("ascii")
            html+=f'<figure><img alt="{title}" src="data:image/png;base64,{data}"><figcaption><b>Figure {n} · {title}</b><br>{caption}</figcaption></figure>'
        return html+"</div>"
    a=manifest["audit"]
    f=manifest["flows"][K]
    synthetic=manifest["synthetic"]
    results=read("comparison")
    ci=read("cluster_intervals")
    def estimate(model,metric,reference="absolute"):
        row=ci[(ci.method==model)&(ci.metric==metric)&(ci["subtract"]==reference)].iloc[0]
        return f"{row.estimate:.4f} ({row.low:.4f} to {row.high:.4f})"
    names=[SINGLE,LOGIT,SELECT]
    summary=results[["method","ROC_AUC","AP","Brier"]].copy()
    for k in summary.columns[1:]:
        summary[k]=[estimate(model,k) for model in summary.method]
    changes=pd.DataFrame([{"method":m,"reference":r,"Δ Brier":estimate(m,"Brier",r),
        "Δ AUC":estimate(m,"ROC_AUC",r),"Δ AP":estimate(m,"AP",r)}
        for m in names for r in ["Prevalence",SINGLE] if m!=r])
    sensitivity=read("sensitivity")
    balanced=read("patient_balanced").assign(scenario="Equal patient weights")
    checks=pd.concat([sensitivity,balanced])
    folds=read("folds")
    selected=folds[(folds.scenario=="Primary") & folds.selected]
    # Narrative is specific to the frozen export and tested dependency versions.
    # Fail visibly if a rerun would invalidate key reported findings.
    monthly=read("descriptive")
    logistic=results.loc[results.method==LOGIT].iloc[0]
    if (a["checks"]!=108 or a["differences"] or f["events"]!=73 or f["included"]!=341
        or logistic.FN!=59 or results.loc[results.Brier.idxmin(),"method"]!=LOGIT
        or selected.method.value_counts().to_dict()!={SINGLE:4,LOGIT:1}):
        raise ValueError("Results differ from the reviewed snapshot. Check the tables before updating the interpretation.")
    gaps=", ".join(f"{day} days ({count})" for day,count in a["intervals"].items())
    page="""<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width">
<title>GovCare · Next-observation potassium research</title>
<style>
*{box-sizing:border-box}body{background:#f3f7f8;color:#183957;font:16px/1.57 system-ui;margin:0}
main{max-width:1160px;margin:24px auto;background:white;padding:4%;border-radius:16px}
header{background:#103b41;color:white;border-radius:15px;padding:4%}
h1{font: bold clamp(30px,4vw,48px)/1.13 Georgia;max-width:840px;margin:.4em 0}
h2{border-top:1px solid #bad3d7;padding-top:20px;margin-top:44px;color:#006960}
h3{margin-bottom:4px}p,li{max-width:90ch}small{color:#9de5d7;letter-spacing:.1em;font-weight:700}
aside{padding:18px;border-left:4px solid #c76930;background:#fff5ec;margin:22px 0}a{color:#006960}
.table{overflow:auto;margin:16px 0}table{font-size:13px;border-collapse:collapse;width:100%;font-variant-numeric:tabular-nums}
td,th{padding:9px;text-align:left;border-bottom:1px solid #dce9ea}th{background:#dbeeee}tr:nth-child(even){background:#f6fafa}
.plots{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(100%,420px),1fr));gap:18px;margin:20px 0}
figure{margin:0;border:1px solid #dce9ea;border-radius:10px;padding:12px;break-inside:avoid}
img{width:100%}figcaption{font-size:14px}nav{display:flex;gap:18px;flex-wrap:wrap;margin:20px 0}
@media print{main{margin:0;padding:0}body{font-size:11pt;background:white}header,small{color:black}
nav{display:none}.table{overflow:visible}table{font-size:8pt}td,th{padding:4px}tr,h2,h3{break-inside:avoid}
.plots{display:block}figure{max-width:155mm;margin:auto}h2,h3{break-after:avoid}}
</style><main>"""
    page+=f"""
<header><small>GOVCARE EHR &nbsp; / &nbsp; LOCAL RESEARCH &nbsp; / &nbsp; 2024 SERIES</small>
<h1>Predicting elevated potassium at the next recorded dialysis observation</h1>
<p>Internal model comparison for an explainable FHIR R4 research prototype in Sri Lanka</p>
<b>{a['patients']} patient keys &nbsp; · &nbsp; {a['records']} records &nbsp; · &nbsp; {f['included']} usable pairs &nbsp; · &nbsp; {f['events']} threshold events</b></header>
<nav><a href="#audit">Source audit</a><a href="#methods">Methods</a><a href="#results">Results</a><a href="#xai">Explanations</a>
<a href="#secondary">Forecasts</a><a href="#ehr">EHR integration</a><a href="#appendix">Appendix</a></nav>
<aside><b>Provisional internal benchmark only.</b> The compact logistic model had the lowest pooled Brier score. Its paired improvement over current potassium alone was uncertain. At a score cutoff of 0.5 it missed 59 of 73 threshold events. This evidence does not support a clinical alert or a patient-specific probability.</aside>
<h2 id="audit">01 &nbsp; Population and data quality</h2>
<p>The intended population comprises adults with CKD receiving maintenance haemodialysis. The supplied records contain neither dates of birth nor verified maintenance status. The number meeting both criteria is unknown. The researcher confirmed institutional and custodian permission for local analysis and comparison. No independent verification of permission or publication rights was attempted.</p>
<p>From {a['start']} through {a['end']}, the export contained {a['records']} rows for {a['patients']} distinct keys, with a median of 11 records per key (range 1–12). There were no invalid, repeated or conflicting patient-date keys. All {a['checks']} supplied statistics across 12 variables matched the recomputed values. The remaining field, historical source URR, was checked separately against curated URR.</p>
<p>All dates fall on the first of a month. These anchors may differ from session dates. The observed gaps were {gaps}. Of 386 rows, 42 had no successor and one had a 90-day gap. This left 343 pairs with 74 recorded events before review. The local source-review rule for K ≥8 mmol/L flagged one result of 12.3. Keeping its date and withholding its value excluded one index and one outcome, leaving {f['included']} pairs from {f['patients']} people. The threshold was reached in {f['events']/f['included']:.1%} of pairs from {f['event_patients']} people. These are repeated measurements, so this fraction cannot be read as patient incidence.</p>
{figures(1,2)}
<p>One haemoglobin and one post-dialysis creatinine were missing. Absolute urea and uric acid were excluded due to unit uncertainty. The pre-dialysis urea maximum of 129 requires reconciliation. Where pre- and post-dialysis urea use matched units, URR is 100 × (1 − post/pre). All {a['urr_comparable']} comparable values agreed with the source within 0.05 percentage points. Two negative source ratios had no curated value. Recalculation required positive pre-urea and post-urea between zero and pre-urea. No invalid ratio was replaced with zero.</p>
<p>Local mapping documents pre-dialysis K in mmol/L. Historical processing may have included two-sided interpolation. There were {a['mid_k']} exact nonconstant neighbour midpoints for K, which can also occur naturally. This diagnostic used adjacent values solely for auditing. No row was filtered or predictor calculated from this diagnostic. The absent original mask prevents certification that all inputs and labels were directly measured.</p>
{figures(3,4)}
<h2 id="methods">02 &nbsp; Outcome and model development</h2>
<p>The index is the point after the session results become available. Release times are missing, so same-row availability is an assumption in this benchmark. The label is 1 when the <b>immediate next</b> recorded pre-dialysis K is ≥5.5 mmol/L at 14–62 days inclusive. Missing or out-of-window outcomes were excluded without searching farther ahead. The estimand is conditional on a qualifying follow-up. Intervening events, the probability of follow-up and a fixed 30-day endpoint are outside its scope.</p>
<p>The existing development pipeline evaluated a larger 84-feature specification with a fixed patient partition. This analysis uses ten inputs and reuses previously examined records. It evaluates internal reproducibility only. The first index can contribute without a prior value. K change is current minus previous K, and gap is the elapsed days since the preceding observation. Current Hb, albumin, calcium, sodium and pre/post creatinine complete the inputs. The source row, calendar date and patient key never enter the estimator.</p>
{figures(5)}
<p>All algorithms shared five outer patient folds and three inner patient folds with both outcome classes. Training-only median imputation and standardisation were refitted within folds. The two baselines were training event frequency and unscaled current-K logistic regression (C=1). The candidate order was penalised logistic regression, decision tree, random forest, Extra Trees, gradient boosting, XGBoost and linear SVM. Models were not reweighted for class frequency.</p>
<p>Two settings per family limited search. Logistic C was 0.05 or 0.5, SVM C was 0.1 or 1 with training-only grouped sigmoid calibration. Tree and boosting depths were 1 or 2. Forest depths were 2 or 3 with 60 trees. Both boosters used a fixed 40 stages at learning rate 0.04 to avoid a further stopping split. The more complex setting required a mean inner Brier improvement exceeding 0.005. Across families, the first candidate within 0.005 of the minimum was selected, with baselines first. This tolerance is an analysis choice. The ‘Inner selection’ row evaluates this rule on each outer test fold.</p>
{table(selected[["outer","train_patients","test_patients","test_rows","test_events","event_patients","method","inner_brier"]])}
<p>We pooled held-out predictions and drew 1,000 paired patient-cluster bootstrap samples with replacement. Percentile 95% intervals condition on the fitted out-of-fold scores and exclude training variation. Undefined draws are counted in cluster_intervals.csv. Intervals with fewer than 800 valid draws are suppressed. A separate analysis weights each patient equally. Continuous outcomes were analysed after classification.</p>
<h2 id="results">03 &nbsp; Discrimination, error and calibration</h2>
<p>Each cell gives the estimate and its 95% interval. AP denotes average precision as the precision–recall summary. Lower Brier scores are preferable. The prevalence prediction changes across training folds, so its pooled AUC can differ from 0.5. Its calibration coefficients have little practical meaning.</p>
{table(summary)}
<h3>Paired differences</h3>
<p>Differences equal the first method minus the reference. All three intervals comparing compact logistic regression with K alone include zero. The simple comparator remains a reasonable benchmark. The selected approach used K alone in four folds and logistic regression in one.</p>
{table(changes)}
{figures(6,7,8,9)}
<h3>Classification at the evaluation cutoff of 0.5</h3>
<p>Recall equals sensitivity. Blank estimates (—) are undefined. Calibration intercept and slope were fitted jointly on the logit of held-out scores clipped to [0.000001, 0.999999]. These are descriptive diagnostics. The evaluation cutoff has no established clinical operating role.</p>
{table(results[["method","TN","FP","FN","TP","sensitivity","specificity","precision","F1","calibration_intercept","calibration_slope"]])}
<h3>Robustness and timing</h3>
<p>Repeating grouped splits with seed 1730 and changing patient weights tested sensitivity to partitioning and visit frequency. Restoring the flagged value, solely for sensitivity analysis, preserved outer and inner patient memberships. With this value restored, logistic Brier error increased from 0.135 to 0.145. The value can influence both predictors and outcomes.</p>
{table(checks[checks.method.isin(names)][["scenario","method","ROC_AUC","AP","Brier","sensitivity"]])}
<p>The exploratory time split used 1 October 2024. Each of the 199 training pairs had its full 62-day window end before the cutoff. Later indices were separated by any previous record in the source. The fixed logistic comparator used C=0.05. K alone had a smaller Brier score for returning patients. Only five people first appeared in the later period. The six pairs in that stratum offer little evidence about generalisation.</p>
{table(read("temporal")[["group","method","n","patients","events","ROC_AUC","AP","Brier"]])}
<h2 id="xai">04 &nbsp; What drove the scores?</h2>
<p>Interventional permutation SHAP used 32 empirical training rows per outer model with a random feature path and its reverse for each. Contributions sum to the returned score minus its background mean. For each selected model, 40 bootstrap refits sampled training patients, holding the selected specification, explanation background and evaluation cases fixed. Rank is computed among active terms. Sign agreement excludes originally zero effects. These checks assess refitting variation conditional on selection.</p>
{figures(10,11)}
{table(read("importance")[["feature","mean_absolute_SHAP","active_share","median_active_rank","mean_sign_agreement"]])}
<p>Current K ranked first with mean absolute SHAP of 0.129 score units. Its direction agreed with the original contribution in approximately 98.6% of comparisons averaged across refits. Other inputs contributed only in the fold selecting the multivariable model. Related K measurements and their difference share information. Permuting them independently can yield implausible combinations. Contributions describe model behaviour and cannot establish causality or recommend treatment.</p>
{figures(12)}
<p>For a fictional profile with K rising from 4.8 to 5.2 mmol/L over 31 days, current K raised the score while previous K lowered it relative to the background. A separate fixed logistic comparator fitted on all provisional pairs produced a score of {synthetic['score']:.4f} from a baseline of {synthetic['base']:.4f} using 512 paired forward/reverse paths. The maximum reconstruction error was {synthetic['max_error']:.2g}. This illustration is excluded from performance estimates.</p>
{table(read("synthetic_explanation"))}
<h2 id="secondary">05 &nbsp; Continuous secondary forecasts</h2>
<p>Each target used the same immediate follow-up rule with both measurements present. Five grouped folds compared persistence, ridge regression (α=10) and an 80-tree random forest of depth three. URR used the compact inputs plus current curated URR. MAE and RMSE use g/dL for Hb and percentage points for URR.</p>
{table(read("secondary"))}
{figures(13)}
<p>Point metrics used all training patients in each fold. For exploratory 90% intervals, one third of the training patients were reserved for calibration. The interval radius used the ordered maximum absolute residual per calibration patient at rank ⌈0.9(m+1)⌉ for m patients. Coverage requires every evaluated result for a patient to fall inside the interval. The small number of patients makes coverage imprecise. Ridge slightly reduced Hb error against persistence but achieved only about 80% simultaneous coverage. URR improved over persistence yet explained little held-out variation. Neither forecast is a clinical event probability.</p>
<h2 id="ehr">06 &nbsp; EHR translation and limitations</h2>
<p>The synthetic FHIR R4 collection links eight Observation resources to a preliminary RiskAssessment through basis references. Effective times and issue times precede the example prediction. The score is stored in a local extension. A Device records the model version and hash, and Provenance records the inputs and transformation. This local example requires profile and terminology review before interchange.</p>
<p>Existing GovCare scoring retains separate installed artifacts and stricter operational requirements, including verified history. The benchmark cannot be used to infer CKD onset, kidney failure, hospitalisation or mortality. It does not validate the installed model. Observation timing, informative loss to follow-up, repeated use of the cohort, restricted sample size, unknown eligibility and possible upstream interpolation all limit inference.</p>
<h3>Priorities for the next study</h3>
<ol><li>Obtain the original measured-value mask, sampling and release times, adult eligibility, dialysis history and laboratory unit confirmation. Reconcile flagged potassium and urea at source.</li>
<li>Rebuild pairs from verified measurements. Document who lacks follow-up and the reasons. Freeze eligibility, modelling and evaluation rules before new data arrive.</li>
<li>Validate on untouched patients from later periods and other hospitals. Assess calibration and clinical utility with renal clinicians before considering any alert threshold.</li></ol>
<h2 id="appendix">Appendix &nbsp; Source dictionary and statistics</h2>
{table(read("dictionary"))}
<p>Counts and summaries use the original monthly export. IQR flags are descriptive. Counts of exact midpoints exclude equal neighbouring values.</p>
{table(monthly[["variable","N","missing","Mean","SD","Minimum","Q1","Median","Q3","Maximum","IQR outliers","exact_midpoints"]])}
<h3>Source notes</h3>
<p>The supplied CKD proposal defines the endpoint. The supplied CSVs and GovCare source audit provide the data and field mapping. The <a href="https://cepdnaclk.github.io/e19-4yp-AI-Driven-Renal-Care-Management-for-Hospitals-in-Sri-Lanka/">University of Peradeniya project overview</a> supplies context but cannot verify individual eligibility. Implementation references include <a href="https://scikit-learn.org/stable/modules/calibration.html">scikit-learn calibration</a> and HL7 R4
<a href="https://hl7.org/fhir/R4/observation.html">Observation</a>, <a href="https://hl7.org/fhir/R4/riskassessment.html">RiskAssessment</a> and <a href="https://hl7.org/fhir/R4/provenance.html">Provenance</a>.</p>
<p>See the companion CSVs for unrounded estimates, the model folds and paired intervals. The manifest records source digests, software versions, analysis seed and cohort flow.</p></main></html>"""
    (out/"report.html").write_text(page,encoding="utf-8")
