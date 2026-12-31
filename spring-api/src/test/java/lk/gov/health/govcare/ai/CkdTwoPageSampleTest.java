package lk.gov.health.govcare.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.pdfbox.Loader;
import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class CkdTwoPageSampleTest {
    private static final ObjectMapper JSON=new ObjectMapper();
    private static final UUID ID=UUID.fromString("8ffcc462-725e-4c50-a172-698d4ea50004");
    private static final String DATE="2026-11-10T06:30:00Z";

    private ObjectNode scenario(){
        var data=JSON.createObjectNode();
        var current=data.putObject("clinicalFeatureData").putObject("current");
        var series=data.putObject("renalTimeline").putObject("series");
        String[] dates={"2025-11-10","2026-01-10","2026-03-10","2026-06-10","2026-08-10","2026-10-10","2026-11-10"};
        String[] keys={"egfr","creatinine","potassium","hemoglobin","albumin","sodium","calcium","urea","urr","systolic","diastolic","hba1c"};
        String[] units={"mL/min/1.73 m²","µmol/L","mmol/L","g/dL","g/L","mmol/L","mmol/L","mmol/L","%","mmHg","mmHg","%"};
        double[] values={8,650,5.6,10.4,38,137,2.2,18,69,134,78,6.1};
        for(int i=0;i<keys.length;i++){
            var points=series.putArray(keys[i]);
            for(int j=0;j<dates.length;j++){
                double v=switch(i){
                    case 0 -> new double[]{13,11,12,9,10,9,8}[j];
                    case 1 -> new double[]{445,497,472,579,560,606,650}[j];
                    case 2 -> new double[]{4.6,4.9,5.1,4.9,5.4,5.2,5.6}[j];
                    default -> values[i];
                };
                var point=points.addObject().put("value",v).put("unit",units[i]).put("included",true)
                    .put("sampleContext","PRE_HD").put("sourceVerified",true).put("observedAt",dates[j]+"T06:30:00Z");
                current.set(keys[i],point);
            }
        }
        var predictions=data.putArray("predictions");
        for(String key:List.of("hyperkalemia","anemia","dialysisAdequacy")){
            boolean k=key.equals("hyperkalemia"),hb=key.equals("anemia");
            var module=data.putObject(key).put("moduleReviewState",k?"MODIFY":"AWAITING_REVIEW");
            var assessment=module.putObject("clinicalAssessment");
            var p=assessment.putObject("prediction").put("sourcePredictionId","synthetic-"+key)
                .put("validity","CURRENT_VERIFIED_INPUTS").put("ready",true).put("originAt",DATE)
                .put("clinicalValidation","NOT_CLINICALLY_VALIDATED");
            p.putObject("model").put("modelVersion","1.0.0");
            if(!k){p.put("value",hb?10.3:68).put("unit",hb?"g/dL":"%");continue;}
            p.put("researchScore",.312);
            assessment.putObject("clinicalSignal").put("abnormal",true).put("label","Mild high potassium").put("reviewPriority","PROMPT_VERIFICATION_AND_REVIEW");
            module.putObject("clinicianReview").put("action","MODIFY").put("reviewer_name","Dr A. Example")
                .put("designation","Medical officer").put("next_review_date","20 Nov 2026")
                .put("clinical_note","Review the collection time and the recorded potassium trend at follow-up.");
            var explanation=predictions.addObject().put("id","synthetic-"+key).putObject("outputs")
                .putObject("explanation").put("method","SHAP").put("contribution_unit","log odds of the model research outcome");
            var factors=explanation.putArray("top_factors");
            int j=0;
            for(String feature:List.of("potassium_pre","potassium_pre_previous","hb","creatinine_pre","albumin")){
                factors.addObject().put("feature",feature).put("value",new double[]{5.6,5.2,10.4,650,38}[j])
                    .put("contribution",new double[]{.38,.21,-.16,.105,-.072}[j++]);
            }
        }
        return data;
    }

    private CkdConcisePdfReport.Rendered render(ObjectNode snapshot){
        Map<String,Object> m=new HashMap<>();
        m.put("full_name","SYNTHETIC PATIENT  /  DEMO ONLY");
        m.put("patient_no","DEMO-042");m.put("hospital_name","GovCare Teaching Hospital (demo)");
        m.put("department_name","Renal medicine");m.put("clinician_name","Dr A. Example");
        m.put("date_of_birth","1971-06-05");m.put("gender","Female");m.put("created_at",DATE);
        m.put("report_uuid","1d92ba25-bf44-446c-9df3-96455a126d8e");m.put("version",2);
        m.put("generated_at","2026-11-10T08:30:00Z");
        m.put("fhir_document","DocumentReference/ckd-document-505f89f4-580a-420c-af77-00ff2536a9b2");
        m.put("model_version","CKD-1.0");m.put("review_status","REVIEWED");
        m.put("suggested_ckd_g_category","G5");m.put("probability",.83);m.put("confidence",.83);
        var outlook=JSON.createObjectNode();
        var actions=outlook.putObject("review").putArray("milestones");
        actions.addObject().put("priority","Priority").put("title","Review the verified laboratory report").put("owner","Dr A. Example").put("dueDate","10 Nov 2026");
        actions.addObject().put("title","Confirm the renal clinic appointment").put("owner","Clinic team").put("dueDate","20 Nov 2026");
        return CkdAssessmentReportService.pdf(m,List.of(),List.of(),List.of(),ID,null,Map.of(),List.of(),null,snapshot,outlook);
    }
    @Test void relatedRisksCoverEveryCardAndRequireAnExplicitBloodPressurePair()throws Exception{
        var data=scenario();
        var pair=data.putObject("cardiovascularMonitoring").putObject("bloodPressurePair")
            .put("verified",false).put("value","134/78 mmHg");
        pair.set("systolic",data.at("/clinicalFeatureData/current/systolic"));
        pair.set("diastolic",data.at("/clinicalFeatureData/current/diastolic"));
        for(boolean verified:List.of(false,true)){
            pair.put("verified",verified);
            try(var doc=Loader.loadPDF(render(data).bytes())){
                CkdFourPagePdfTest.inspectPages(doc);
                var text=CkdPdfTestSupport.concise(doc);
                String risks=text.substring(text.indexOf("Related risks"),text.indexOf("Potassium score / SHAP"));
                for(String label:List.of("Anaemia","Potassium","Dialysis adequacy","Creatinine change",
                    "CKD progression","Acute kidney injury","Kidney failure","Cardiovascular","Kidney function",
                    "eGFR / 8","Blood pressure"))assertTrue(risks.contains(label),label);
                assertEquals(verified,risks.contains("134/78 mmHg"));
                assertEquals(!verified,risks.contains("Paired reading unavailable"));
            }
        }
    }
    @Test void twoPageSample()throws Exception{
        var export=render(scenario());
        try(var doc=Loader.loadPDF(export.bytes())){
            var text=CkdPdfTestSupport.concise(doc);
            CkdFourPagePdfTest.inspectPages(doc);
            assertTrue(text.contains("Sodium 137")&&text.contains("Calcium 2.2")&&!text.contains("Glucose 137"));
            assertTrue(text.contains("31.20%")&&text.contains("+0.3800")&&text.contains("-0.1600"));
            assertTrue(text.contains("DEMO-042")&&text.contains("1d92ba25-bf44-446c-9df3-96455a126d8e"));
            assertFalse(text.contains("1971-06-05"));
        }
        var folder=System.getProperty("govcare.summary.qa.output");
        if(folder!=null)Files.write(Path.of(folder,"GovCare-CKD-Summary.pdf"),export.bytes());
    }
    @Test void wrappedCriticalAlertsTakePrecedenceAndOverflowFailsClosed()throws Exception{
        var data=scenario();
        var alerts=data.putArray("alerts");
        for(int i=0;i<9;i++)alerts.addObject().put("severity","LOW").put("message","Reminder "+i);
        for(int i=0;i<3;i++)alerts.addObject().put("priority","CRITICAL").put("message",
            "Check the saved source and collection context for the following synthetic critical observation number "+i);
        try(var doc=Loader.loadPDF(render(data).bytes())){
            String text=CkdPdfTestSupport.concise(doc);
            CkdFourPagePdfTest.inspectPages(doc);
            for(int i=0;i<3;i++)assertTrue(text.contains("number "+i),text);
            assertTrue(text.contains("more in EHR"));
        }
        for(int i=0;i<40;i++)alerts.addObject().put("severity","CRITICAL").put("message","Critical synthetic case requiring review "+i);
        assertThrows(lk.gov.health.govcare.common.ApiException.class,()->render(data));
    }
    @Test void outsidePopulationAndSingleObservationDoNotYieldPredictionsOrTrends()throws Exception{
        var data=scenario();
        data.remove("renalTimeline");
        for(var module:List.of("anemia","hyperkalemia","dialysisAdequacy"))
            ((ObjectNode)data.at("/"+module+"/clinicalAssessment/prediction")).put("status","OUTSIDE_ELIGIBLE_POPULATION");
        try(var doc=Loader.loadPDF(render(data).bytes())){
            var text=CkdPdfTestSupport.concise(doc);
            assertFalse(text.contains("31.20%")||text.contains("10.3 g/dL")||text.contains("68 %"));
            assertEquals(2,text.split("Trend not established",-1).length-1);
            assertTrue(text.contains("Withheld")&&text.contains("SHAP unavailable"));
        }
    }
    @Test void differentContextsAndUnverifiedEvidenceCannotProduceTrendsOrShap()throws Exception{
        var data=scenario();
        for(String key:List.of("potassium","creatinine","egfr","hemoglobin")){
            var points=data.path("renalTimeline").path("series").path(key);
            for(int i=0;i<6;i++)((ObjectNode)points.get(i)).put("sampleContext","POST_HD");
        }
        ((ObjectNode)data.at("/hyperkalemia/clinicalAssessment/prediction")).put("validity","STALE");
        try(var doc=Loader.loadPDF(render(data).bytes())){
            var text=CkdPdfTestSupport.concise(doc);
            assertEquals(2,text.split("Trend not established",-1).length-1);
            assertTrue(text.contains("SHAP unavailable"));
            assertFalse(text.contains("31.20%")||text.contains("+0.3800"));
        }
    }
}
