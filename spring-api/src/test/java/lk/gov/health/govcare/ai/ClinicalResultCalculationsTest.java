package lk.gov.health.govcare.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import static org.junit.jupiter.api.Assertions.*;

class ClinicalResultCalculationsTest {
    static final ObjectMapper JSON=new ObjectMapper();
    static final UUID PATIENT=CkdAssessmentFeatureBridgeTest.PATIENT,HOSPITAL=CkdAssessmentFeatureBridgeTest.HOSPITAL;
    static final Instant NOW=Instant.parse("2026-10-26T08:00:00Z");
    static SriLankanRenalIntelligenceService.ObservationView row(int days,double hb,double post){
        Instant at=NOW.minusSeconds(days*86400L);
        Map<String,Double> values=new TreeMap<>(Map.of("hb",hb,"albumin",38.0,"calcium",2.2,"sodium",138.0,"potassium_pre",4.7,"potassium_post",3.4,"creatinine_pre",700.0,"creatinine_post",300.0,"urea_pre",20.0,"urea_post",post));
        Map<String,String> units=new TreeMap<>(Map.of("hb","g/dL","albumin","g/L","calcium","mmol/L","sodium","mmol/L","potassium_pre","mmol/L","potassium_post","mmol/L","creatinine_pre","umol/L","creatinine_post","umol/L","urea_pre","mmol/L","urea_post","mmol/L"));
        values.put("urr",100*(20-post)/20);units.put("urr","%");
        return new SriLankanRenalIntelligenceService.ObservationView(UUID.nameUUIDFromBytes(("V60-SYNTHETIC-"+days).getBytes()),at,true,values,units,"SYNTHETIC SOFTWARE VERIFICATION - NOT A REAL PATIENT",List.of(),Map.of("patientId",PATIENT.toString(),"sessionId","SYNTHETIC-HD-"+days,"preCollectedAt",at.minusSeconds(14400).toString(),"postCollectedAt",at.toString(),"sourceVerified",true));
    }
    static SriLankanRenalIntelligenceService.PredictionView prediction(String key,List<SriLankanRenalIntelligenceService.ObservationView> rows,double value){
        var origin=rows.getLast();var out=JSON.createObjectNode().put("model_key",key).put("status","AVAILABLE").put("model","SYNTHETIC-TEST-MODEL").put("model_version","1.0.0")
                .put("method",key.equals("hb")?"PERSISTENCE_BASELINE":"RESEARCH_MODEL").put("unit",key.equals("urr")?"%":"g/dL").put("prediction",value)
                .put("forecast_origin_date",origin.observedAt().toString()).put("forecast_origin_value",origin.measurements().get(key))
                .put("input_fingerprint",RenalPredictionEvidence.fingerprint(key,rows)).put("horizon_definition","Next observed measurement within 14-62 days; +30 days is a display anchor");
        out.set("input_evidence",RenalPredictionEvidence.sources(rows));out.putObject("explanation").putArray("limitations");
        return new SriLankanRenalIntelligenceService.PredictionView(UUID.nameUUIDFromBytes(("V60-"+key).getBytes()),key,"AVAILABLE",out,origin.observedAt().plusSeconds(3600),"AWAITING_REVIEW",0);
    }
    static ObjectNode mapped(List<SriLankanRenalIntelligenceService.ObservationView> rows,List<SriLankanRenalIntelligenceService.PredictionView> predictions){
        var overview=new SriLankanRenalIntelligenceService.Overview(PATIENT,HOSPITAL,new SriLankanRenalIntelligenceService.RenalStatus("G5D","Verified maintenance HD","SYNTHETIC source"),rows,predictions,null,true,false);
        var registry=new RenalModelMetadata("").enrich(List.of(Map.of("model_key","hb","version","1.0.0","display_name","Hb","runtime_status","ACTIVE"),Map.of("model_key","urr","version","1.0.0","display_name","URR","runtime_status","ACTIVE"),Map.of("model_key","hyperkalemia","version","1.0.0","display_name","Potassium","runtime_status","ACTIVE")));
        return ClinicalFeatureMappingEngine.apply(RenalClinicalModules.assemble(overview,registry,NOW),new ClinicalPredictionFeatureService.FeatureData(PATIENT,HOSPITAL,List.of(),List.of(),false,ClinicalIntelligenceRulesTest.context()),NOW);
    }
    @Test void percentAndPercentagePointChangesHandleZeroMissingAndNegativeChanges(){
        var c=ClinicalResultCalculations.change(60.0,66.0,"%");assertEquals(6,c.path("percentagePointChange").asDouble());assertEquals(10,c.path("percentChange").asDouble());
        c=ClinicalResultCalculations.change(3.4,1.4,"mg/dL");assertEquals(-58.8235294,c.path("percentChange").asDouble(),1e-6);assertTrue(c.path("percentagePointChange").isNull());
        c=ClinicalResultCalculations.change(0.0,5.0,"%");assertTrue(c.path("ready").asBoolean());assertEquals(5,c.path("absoluteChange").asDouble());assertTrue(c.path("percentChange").isNull());
        assertFalse(ClinicalResultCalculations.change(null,5.0,"%").path("ready").asBoolean());assertFalse(ClinicalResultCalculations.change(Double.NaN,5.0,"%").path("ready").asBoolean());
    }
    @Test void inputIdentityDetectsCorrectionsAtTheSameDateAndIgnoresRetrievalOrder(){
        var first=row(31,10.2,8);var last=row(1,10.5,7);
        String hash=RenalPredictionEvidence.fingerprint("hb",List.of(first,last));
        assertEquals(hash,RenalPredictionEvidence.fingerprint("hb",List.of(last,first)));
        assertNotEquals(hash,RenalPredictionEvidence.fingerprint("hb",List.of(first,row(1,11.5,7))));
    }
    @Test void measuredAndForecastChangesAreSeparateAndBaselineZeroHasAnExplanation(){
        var rows=List.of(row(31,10.2,8),row(1,10.5,7));var result=mapped(rows,List.of(prediction("hb",rows,10.5),prediction("urr",rows,66)));
        var hb=result.path("anemia").path("clinicalAssessment");assertEquals(2.94117647,hb.path("measuredChange").path("percentChange").asDouble(),1e-6);
        assertEquals(0,hb.path("prediction").path("comparison").path("percentChange").asDouble());assertTrue(hb.path("prediction").path("baselineExplanation").asText().contains("does not establish clinical stability"));
        var urr=result.path("dialysisAdequacy").path("clinicalAssessment");assertEquals(5,urr.path("measuredChange").path("percentagePointChange").asDouble());
        assertEquals(1,urr.path("prediction").path("comparison").path("percentagePointChange").asDouble());assertTrue(urr.path("prediction").path("eventProbability").isNull());
        assertEquals(hb.path("measuredChange"),ClinicalIntelligenceRules.fhirContract(result).path("results").path("anemia").path("measuredChange"));
    }
    @Test void supersededForecastIsComparedWithActualNextResultWithoutBeingPresentedAsCurrent(){
        var origins=List.of(row(61,10.2,8),row(31,10.5,7));var saved=prediction("hb",origins,10.5);
        var result=mapped(List.of(origins.getFirst(),origins.getLast(),row(1,10.8,6.8)),List.of(saved));
        var p=result.path("anemia").path("clinicalAssessment").path("prediction");assertTrue(p.path("value").isNull());assertEquals(10.5,p.path("savedValue").asDouble());
        assertEquals("SUPERSEDED_BY_NEW_OBSERVATIONS",p.path("validity").asText());var v=p.path("verification");assertEquals("COMPARED",v.path("status").asText());assertEquals(30,v.path("elapsedDays").asDouble());assertEquals(.3,v.path("absoluteError").asDouble(),1e-8);
        assertEquals("POST_PREDICTION_COLLECTION",v.path("comparisonMode").asText());
        result=mapped(List.of(origins.getFirst(),row(31,11.5,7),row(1,10.8,6.8)),List.of(saved));
        assertEquals("SOURCE_CHANGED",result.path("anemia").path("clinicalAssessment").path("prediction").path("verification").path("status").asText());
    }
    @Test void sameTimestampPredictionsKeepTheirOwnValueOriginAndProvenanceTogether(){
        var rows=List.of(row(31,10.2,8),row(1,10.5,7));var first=prediction("hb",rows,10.5);var other=prediction("hb",rows,11.0);
        other=new SriLankanRenalIntelligenceService.PredictionView(UUID.randomUUID(),other.modelKey(),other.status(),other.outputs(),first.createdAt(),"AWAITING_REVIEW",0);
        var result=mapped(rows,List.of(first,other));var module=result.path("anemia");var p=module.path("clinicalAssessment").path("prediction");
        assertEquals(module.path("predictionId").asText(),p.path("sourcePredictionId").asText());assertEquals(p.path("value"),p.path("savedValue"));
    }
    @Test void aNewRunKeepsTheEarlierForecastOutcomeComparison(){
        var origins=List.of(row(61,10.2,8),row(31,10.5,7));var all=List.of(origins.getFirst(),origins.getLast(),row(1,10.8,6.8));
        var old=prediction("hb",origins,10.5);var fresh=prediction("hb",all,10.8);
        fresh=new SriLankanRenalIntelligenceService.PredictionView(UUID.randomUUID(),fresh.modelKey(),fresh.status(),fresh.outputs(),fresh.createdAt(),"AWAITING_REVIEW",0);
        var p=mapped(all,List.of(fresh,old)).path("anemia").path("clinicalAssessment").path("prediction");
        assertEquals("AWAITING_NEXT_RESULT",p.path("verification").path("status").asText());assertEquals(2,p.path("verificationHistory").size());
        assertEquals("COMPARED",p.path("verificationHistory").get(1).path("verification").path("status").asText());
    }
    @Test void invalidNextSessionIsNotSkippedForAMoreConvenientLaterResult(){
        var origins=List.of(row(61,10.2,8),row(31,10.5,7));var actual=row(1,10.8,6.8);
        actual=new SriLankanRenalIntelligenceService.ObservationView(actual.id(),actual.observedAt(),true,actual.measurements(),actual.units(),actual.sourceNote(),List.of(),Map.of());
        var result=mapped(List.of(origins.getFirst(),origins.getLast(),actual),List.of(prediction("urr",origins,66)));
        assertEquals("NOT_COMPARABLE",result.path("dialysisAdequacy").path("clinicalAssessment").path("prediction").path("verification").path("status").asText());
    }
    @Test void executeRealPackagedModelOutputsInClearlySyntheticUiAndPdfDemo()throws Exception{
        Path input=Path.of("../verification/v60/model-demo.json");if(!Files.exists(input))input=Path.of("verification/v60/model-demo.json");
        var demo=JSON.readTree(Files.readString(input));var rows=List.of(row(31,10.2,7),row(1,10.5,7));
        var predictions=new ArrayList<SriLankanRenalIntelligenceService.PredictionView>();
        for(String key:List.of("hb","urr","hyperkalemia")){
            var outputs=(ObjectNode)demo.path("outputs").path(key).deepCopy();assertEquals("AVAILABLE",outputs.path("status").asText());
            // Retain actual executed model numbers; bind them to identical synthetic measurements at the fixed test clock.
            outputs.put("forecast_origin_date",rows.getLast().observedAt().toString()).put("forecast_origin_value",rows.getLast().measurements().get(key.equals("hyperkalemia")?"potassium_pre":key));
            outputs.put("input_fingerprint",RenalPredictionEvidence.fingerprint(key,rows));outputs.set("input_evidence",RenalPredictionEvidence.sources(rows));
            predictions.add(new SriLankanRenalIntelligenceService.PredictionView(UUID.nameUUIDFromBytes(key.getBytes()),key,"AVAILABLE",outputs,NOW,"AWAITING_REVIEW",0));
        }
        var current=mapped(rows,predictions);current.put("classification","SYNTHETIC SOFTWARE DEMONSTRATION - NOT A REAL PATIENT OR CLINICAL VALIDATION");current.put("snapshotId","00000000-0000-4000-8000-000000000060");ClinicalIntelligenceRules.bindSnapshot(current,current.path("snapshotId").asText());
        for(String key:RenalClinicalModules.ORDER)((ObjectNode)current.path(key)).put("moduleReviewState","AWAITING_REVIEW").put("moduleReviewVersion",0);
        assertEquals("AWAITING_NEXT_RESULT",current.path("anemia").path("clinicalAssessment").path("prediction").path("verification").path("status").asText());
        assertEquals(demo.path("outputs").path("urr").path("prediction").asDouble(),current.path("dialysisAdequacy").path("clinicalAssessment").path("prediction").path("value").asDouble());
        assertTrue(current.path("hyperkalemia").path("clinicalAssessment").path("prediction").path("eventProbability").isNull());
        var potassium=current.path("hyperkalemia").path("clinicalAssessment").path("prediction");
        assertEquals(demo.path("outputs").path("hyperkalemia").path("research_score"),potassium.path("researchScore"));
        assertEquals(potassium.path("researchScore").asDouble()*100,potassium.path("researchScoreDisplay").path("percent").asDouble(),1e-12);
        assertEquals(potassium.path("researchScoreDisplay"),ClinicalIntelligenceRules.fhirContract(current).path("results").path("hyperkalemia").path("prediction").path("researchScoreDisplay"));
        var identity=new HashMap<String,Object>();identity.put("patient_no","SYNTHETIC-V60");identity.put("full_name","SYNTHETIC SOFTWARE DEMONSTRATION - NOT A REAL PATIENT");identity.put("created_at",NOW);
        var rendered = CkdAssessmentReportService.pdf(identity,List.of(),List.of(),List.of(),UUID.fromString(current.path("snapshotId").asText()),null,Map.of(),List.of(),null,current);
        byte[] bytes=rendered.bytes();
        try(var pdf=Loader.loadPDF(bytes)){
            String text=CkdPdfTestSupport.concise(pdf);
            var source=rendered.source().path("clinicalSnapshot");
            CkdPdfTestSupport.assertSourceEquals(current,source);
            assertTrue(text.contains("6.92%"),"Saved uncalibrated research score remains visible");
            assertTrue(text.toLowerCase().contains("research"));
            assertTrue(source.path("anemia").path("clinicalAssessment").path("prediction").path("baselineExplanation").asText().contains("does not establish clinical stability"));
            assertTrue(source.path("dialysisAdequacy").path("clinicalAssessment").path("prediction").path("comparison").path("percentagePointChange").isNumber());
        }
        String directory=System.getProperty("govcare.v60.output");if(directory!=null){
            Path target=Path.of(directory);Files.createDirectories(target);Files.writeString(target.resolve("current-synthetic.json"),current.toPrettyString());Files.write(target.resolve("clinical-results-synthetic.pdf"),bytes);Files.writeString(target.resolve("fhir-contract.json"),ClinicalIntelligenceRules.fhirContract(current).toPrettyString());
            var origins=List.of(row(61,10.2,7),row(31,10.5,7));var historical=new ArrayList<SriLankanRenalIntelligenceService.PredictionView>();
            for(var p:predictions){var saved=(ObjectNode)p.outputs().deepCopy();saved.put("forecast_origin_date",origins.getLast().observedAt().toString()).put("input_fingerprint",RenalPredictionEvidence.fingerprint(p.modelKey(),origins));saved.set("input_evidence",RenalPredictionEvidence.sources(origins));historical.add(new SriLankanRenalIntelligenceService.PredictionView(p.id(),p.modelKey(),"AVAILABLE",saved,origins.getLast().observedAt().plusSeconds(3600),"AWAITING_REVIEW",0));}
            var observed=mapped(List.of(origins.getFirst(),origins.getLast(),row(1,10.8,6.8)),historical);observed.put("snapshotId",current.path("snapshotId").asText()).put("classification","SYNTHETIC SOFTWARE DEMONSTRATION - NOT A REAL PATIENT OR CLINICAL VALIDATION");
            for(String key:RenalClinicalModules.ORDER)((ObjectNode)observed.path(key)).put("moduleReviewState","AWAITING_REVIEW").put("moduleReviewVersion",0);
            Files.writeString(target.resolve("outcome-synthetic.json"),observed.toPrettyString());
        }
    }
}
