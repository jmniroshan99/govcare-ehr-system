"""All tests use fictional observations."""
import json
from pathlib import Path
import tempfile
import unittest
import numpy as np
import pandas as pd
from sklearn.metrics import roc_auc_score,average_precision_score,brier_score_loss,confusion_matrix
from .cohort import ID,DATE,K,COMPACT,pairs
from .models import SEED,nested_plan,match_plan
from .statistics import metrics
from .explain import permutation_shap
from .fhir import prototype


def series(days,values):
    d=pd.DataFrame({ID:"fictional",DATE:pd.Timestamp("2020-01-01")+pd.to_timedelta(days,unit="D"),K:values})
    return d.assign(hb=10,albumin=35,sodium=138,calcium=2,creatinine_pre=710,creatinine_post=200)


class ResearchTests(unittest.TestCase):
    def test_window_boundaries_and_inclusive_threshold(self):
        obs,x,_=pairs(series([0,14,76,139],[4,5.5,5.49,6]),K)
        self.assertEqual(obs.outcome.tolist(),[1,0])
        self.assertTrue(pd.isna(x.previous_K[0]))
        self.assertEqual(list(x.columns),COMPACT)
        self.assertNotIn(ID,x)

    def test_never_skip_immediate_session(self):
        for d in [series([0,10,31],[4,5,6]),series([0,15,31],[4,np.nan,6]),
                  series([0,15,31],[4,8,6])]:
            self.assertNotIn(pd.Timestamp("2020-01-01"),pairs(d,K)[0][DATE].tolist())
        self.assertRaises(ValueError,pairs,series([0,0],[4,5]),K)

    def test_future_change_affects_outcome_only(self):
        d=series([0,31,62],[4,5,5.6])
        before,x,_=pairs(d,K)
        d.loc[2,[K,"hb"]]=[4,9]
        after,z,_=pairs(d,K)
        self.assertNotEqual(before.outcome.tolist(),after.outcome.tolist())
        pd.testing.assert_frame_equal(x,z)

    def test_group_separation_and_sensitivity_membership(self):
        ids=np.repeat(np.arange(20),4)
        y=np.tile([0,1,0,0],20)
        folds=nested_plan(y,ids,SEED)
        raw=np.append(ids,ids[0])
        matched=match_plan(folds,ids,raw)
        seen=[]
        for (tr,te,inner),(a,b,_) in zip(folds,matched,strict=True):
            self.assertFalse(set(ids[tr])&set(ids[te]))
            self.assertEqual(set(ids[te]),set(raw[b]))
            self.assertEqual(set(ids[tr]),set(raw[a]))
            seen.extend(te)
            for i,j in inner:
                self.assertFalse(set(ids[tr][i])&set(ids[tr][j]))
        self.assertEqual(sorted(seen),list(range(len(ids))))

    def test_weighted_metrics_with_ties(self):
        y=np.array([1,0,1,0,0,1,0,1])
        w=np.array([1,2,3,0,1,3,0,2])
        for p in [np.array([.5,.5,.2,.7,.9,.6,.3,.2]),np.repeat(.25,len(y))]:
            got=metrics(y,p,w)
            for key,fn in [("ROC_AUC",roc_auc_score),("AP",average_precision_score),("Brier",brier_score_loss)]:
                self.assertAlmostEqual(got[key],fn(y,p,sample_weight=w))
            self.assertEqual([got[k] for k in ["TN","FP","FN","TP"]],
                             confusion_matrix(y,p>=.5,sample_weight=w).ravel().tolist())
        self.assertTrue(np.isnan(got["precision"]))
        self.assertTrue(np.isnan(got["calibration_slope"]))

    def test_permutation_shap_linear(self):
        def prediction(x):
            return x.to_numpy()@np.array([.2,-.3])
        values,base,_=permutation_shap(prediction,pd.DataFrame([[0,1]]),pd.DataFrame([[1,3]]),SEED)
        np.testing.assert_allclose(values,[[.2,-.6]])
        np.testing.assert_allclose(base,[-.3])

    def test_synthetic_fhir_links_timing_and_research_score(self):
        values=pd.DataFrame(dict(feature=COMPACT,synthetic_value=[5.2,4.8,.4,31,10.6,38,2.2,138,700,300],
                                 SHAP=np.zeros(10)))
        with tempfile.TemporaryDirectory() as folder:
            bundle=prototype(values,dict(model_sha256="synthetic",score=.2,base=.2),Path(folder))
        resources=[e["resource"] for e in bundle["entry"]]
        refs={r["resourceType"]+"/"+r["id"] for r in resources}
        self.assertEqual(len(resources),len(refs))
        risk,provenance=resources[-2:]
        self.assertEqual(provenance["target"][0]["reference"],"RiskAssessment/"+risk["id"])
        self.assertTrue(all(r["reference"] in refs for r in risk["basis"]))
        self.assertNotIn("probabilityDecimal",json.dumps(bundle))
        t=pd.Timestamp(risk["occurrenceDateTime"])
        period=risk["prediction"][0]["whenPeriod"]
        self.assertEqual([(pd.Timestamp(period[k])-t).days for k in ("start","end")],[14,62])
        for r in resources[2:-2]:
            self.assertLessEqual(pd.Timestamp(r["effectiveDateTime"]),pd.Timestamp(r["issued"]))
            self.assertLessEqual(pd.Timestamp(r["issued"]),t)
            self.assertEqual(r["valueQuantity"]["system"],"http://unitsofmeasure.org")
