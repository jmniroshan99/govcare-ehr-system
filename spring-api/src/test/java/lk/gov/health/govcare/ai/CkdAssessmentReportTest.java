package lk.gov.health.govcare.ai;

import lk.gov.health.govcare.common.ApiException;
import lk.gov.health.govcare.common.SqlSupport;
import lk.gov.health.govcare.ai.predictive.CkdProgressionForecastService;
import lk.gov.health.govcare.documents.DocumentStorageService;
import lk.gov.health.govcare.security.ClinicalPatientAccess;
import lk.gov.health.govcare.security.GovCarePrincipal;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CkdAssessmentReportTest {
    private static final UUID PATIENT = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID ASSESSMENT = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final String MODEL = "GOVCARE-CKD-LOGISTIC-1.0";

    private Map<String,Object> fixture(boolean withSnapshot) {
        Map<String,Object> m = new HashMap<>();
        m.put("patient_id", PATIENT.toString()); m.put("patient_no", "SYNTHETIC-QA-ONLY");
        m.put("full_name", "SYNTHETIC TEST FIXTURE - NOT A PATIENT RECORD");
        m.put("probability", .32145); m.put("confidence", .99); m.put("risk_category", "LOW");
        m.put("model_version", MODEL); m.put("created_at", "2026-10-06T12:00:00Z");
        if (withSnapshot) m.put("disease_probability_snapshot", DiseaseProbabilityChecks.stored(
                DiseaseProbabilitySnapshot.capture(.32145, MODEL, Instant.parse("2026-10-06T12:00:00Z"), List.of())));
        return m;
    }

    @Test void concisePdfSummarizesScoresAndRetainsCompleteAssessment() throws Exception {
        var rendered = CkdAssessmentReportService.pdf(fixture(true), List.of(), List.of(), List.of(), ASSESSMENT);
        byte[] bytes=rendered.bytes();
        try (var document = Loader.loadPDF(bytes)) {
            String text=CkdPdfTestSupport.concise(document);
            var source=rendered.source();
            assertEquals(.32145,source.path("assessment").path("probability").asDouble(),1e-12);
            assertEquals(.99,source.path("assessment").path("confidence").asDouble(),1e-12);
            assertTrue(text.contains("0.3215")||text.contains("32.15%"));
            assertTrue(text.contains("0.9900")||text.contains("99%")||text.contains("99.00%"));
            assertTrue(text.toLowerCase().contains("calibrat"),"The model score remains explicitly uncalibrated");
            assertEquals("2026-10-06T12:00:00Z",source.path("assessment").path("created_at").asText());
            assertTrue(text.contains("06 Oct 2026"),"Assessment date remains visible");
            assertFalse(text.contains("RELATED DISEASE PROBABILITIES"));
            assertTrue(source.path("clinicalSnapshot").isNull());

        }
    }

    @Test void oldAssessmentPdfDoesNotInventHistoricalAvailability() throws Exception {
        var rendered = CkdAssessmentReportService.pdf(fixture(false), List.of(), List.of(), List.of(), ASSESSMENT);
        byte[] bytes=rendered.bytes();
        try (var document = Loader.loadPDF(bytes)) {
            String text=CkdPdfTestSupport.concise(document);
            var source=rendered.source();
            assertTrue(source.path("clinicalSnapshot").isNull());
            assertTrue(source.path("forecasts").isEmpty());
            String lower=text.toLowerCase();
            assertTrue(lower.contains("not recorded")||lower.contains("unavailable")||lower.contains("no saved")||lower.contains("not saved"));
            assertFalse(text.contains("0.0%"),"Missing outcomes are not replaced by zero probabilities");

        }
    }

    @Test void concisePdfPreservesSavedForecastsAndMeasuredHistory() throws Exception {
        Instant now=Instant.parse("2026-10-01T00:00:00Z");
        var analysis=ClinicalIntelligenceEngine.analyze(List.of(
                observation("e1","egfr",52,"mL/min/1.73m2",now.minus(365,ChronoUnit.DAYS),"48642-3"),
                observation("e2","egfr",47,"mL/min/1.73m2",now.minus(180,ChronoUnit.DAYS),"48642-3"),
                observation("e3","egfr",43,"mL/min/1.73m2",now.minus(2,ChronoUnit.DAYS),"48642-3"),
                observation("c1","creatinine",1.2,"mg/dL",now.minus(2,ChronoUnit.DAYS),"2160-0")
        ),now,LocalDate.of(1970,1,1));
        var engine=new CkdProgressionForecastService();
        Map<Integer,CkdProgressionForecastService.Forecast> forecasts=new java.util.LinkedHashMap<>();
        for(int horizon:List.of(3,6,12)) forecasts.put(horizon,engine.calculate(analysis,horizon,false));
        var risk=new PredictiveIntelligenceService.RiskCapability("ckd_progression","CKD progression trajectory","AVAILABLE",
                "Patient-specific trend projection.",null,CkdProgressionForecastService.MODEL_VERSION,
                "Patient-specific eGFR trajectory; not a population disease probability.","TREND_PROJECTION",
                CkdProgressionForecastService.VALIDATION_STATUS,"3 / 6 / 12 months","DECLINING","MODERATE",
                "Patient-specific eGFR projection",CkdProgressionForecastService.LOCAL_VALIDATION_STATUS,"ACTIVE",
                List.of("dated_egfr_series"),List.of(),List.of("Adults"),"Ordinary least squares",now,null);
        var medications=new LongitudinalClinicalFeatureService.MedicationContext(List.of(),List.of(),false,false,
                "Medication context unavailable; reconcile with the patient.");
        var overview=new PredictiveIntelligenceService.Overview(Map.of("id",PATIENT),analysis,List.of(),List.of(risk),
                List.of(),true,false,medications.limitation(),medications);

        var rendered = CkdAssessmentReportService.pdf(fixture(true),List.of(),List.of(),List.of(),ASSESSMENT,overview,forecasts);
        byte[] bytes=rendered.bytes();

        try(var document=Loader.loadPDF(bytes)) {
            String text=CkdPdfTestSupport.concise(document);
            var source=rendered.source();
            assertEquals(3,source.path("forecasts").size());
            for(int horizon:List.of(3,6,12)){
                var saved=source.path("forecasts").path(String.valueOf(horizon));
                assertEquals(horizon,saved.path("horizonMonths").asInt());
                assertEquals(CkdProgressionForecastService.MODEL_VERSION,saved.path("modelVersion").asText());
                assertEquals(forecasts.get(horizon).explanation(),saved.path("explanation").asText());
            }
            assertEquals(medications.limitation(),source.path("predictive").path("medicationContext").asText());
            assertTrue(text.toLowerCase().contains("egfr"));

        }
    }

    private static ClinicalIntelligenceEngine.RawObservation observation(String id,String metric,double value,
                                                                          String unit,Instant at,String code) {
        return new ClinicalIntelligenceEngine.RawObservation(id,metric,value,unit,at.toString(),"TEST",id,null,null,code);
    }

    private GovCarePrincipal actor() {
        return new GovCarePrincipal(UUID.randomUUID(), UUID.randomUUID(), null, null, "qa@govcare.test", "Synthetic test clinician",
                "doctor", Set.of("PATIENT_VIEW_CLINICAL", "CONSULTATION_UPDATE"), true, false, 1);
    }

    @Test void newVersionBindsTheSameReportToPdfDocumentSnapshotAndAudit()throws Exception{
        SqlSupport sql=mock(SqlSupport.class);
        var storage=mock(DocumentStorageService.class);
        var access=mock(ClinicalPatientAccess.class);
        var predictions=mock(CkdPredictionService.class);
        var actor=actor();
        var previous=UUID.randomUUID();
        var request=UUID.randomUUID();
        when(predictions.assessmentScope(actor,ASSESSMENT,true)).thenReturn(actor);
        when(sql.required(contains("from ai_ckd_predictions"),anyMap(),anyString())).thenReturn(fixture(true));
        when(sql.required(contains("max(version)"),anyMap(),anyString())).thenReturn(Map.of("next",2,"latest",previous));
        var bytes=new java.util.concurrent.atomic.AtomicReference<byte[]>();
        when(storage.storeBytes(eq(actor.hospitalId()),eq(PATIENT),eq("OTHER_CLINICAL_DOCUMENT"),any(),anyString(),eq("application/pdf")))
            .thenAnswer(call->{
                byte[] data=call.getArgument(3);bytes.set(data);
                String filename=call.getArgument(4);
                return new DocumentStorageService.StoredFile("key",filename,filename,"application/pdf",data.length,"hash");
            });
        when(sql.required(contains("insert into generated_reports"),anyMap(),anyString())).thenAnswer(call->{
            Map<String,Object> fields=call.getArgument(1);
            assertEquals(2,fields.get("version"));
            assertEquals(request,fields.get("request"));
            var frozen=new com.fasterxml.jackson.databind.ObjectMapper().readTree(fields.get("snapshot").toString());
            assertEquals("CKD_TWO_PAGE_V1",frozen.path("format").asText());
            assertEquals(fields.get("publicId").toString(),frozen.at("/assessment/report_uuid").asText());
            assertEquals(previous.toString(),frozen.path("baseId").asText());
            assertEquals(.32145,frozen.at("/assessment/probability").asDouble());
            return Map.of("id",fields.get("id").toString(),"reportUuid",fields.get("publicId").toString(),"version",2);
        });
        var service=new CkdAssessmentReportService(sql,storage,access,predictions);
        var saved=service.generate(actor,ASSESSMENT,null,null,request,previous);
        String uuid=saved.get("reportUuid").toString();
        try(var doc=Loader.loadPDF(bytes.get())){
            String text=CkdPdfTestSupport.concise(doc);
            assertTrue(text.contains(uuid)&&text.contains("Version 2"));
            assertTrue(text.contains("DocumentReference/ckd-document-"+saved.get("id")));
        }
        verify(sql).update(contains("insert into patient_documents"),argThat(fields->
            "CKD Assessment Reports / Two-Page Clinical Summary".equals(fields.get("title"))));
        verify(sql).update(contains("insert into predictive_audit_events"),argThat(fields->
            fields.get("metadata").toString().contains(uuid)));
        verify(sql,never()).update(contains("update generated_reports"),anyMap());
        assertThrows(ApiException.class,()->service.generate(actor,ASSESSMENT,null,null,UUID.randomUUID(),UUID.randomUUID()));
        verify(storage,times(1)).storeBytes(any(),any(),any(),any(),any(),any());
    }

    @Test void suggestedIcdKeepsItsExactSavedSystemStageAndReviewBand()throws Exception{
        var m=fixture(false);
        m.put("suggested_icd_code","N18.31");
        m.put("suggested_icd_system","http://hl7.org/fhir/sid/icd-10-cm");
        m.put("suggested_icd_display","Chronic kidney disease, stage 3a");
        m.put("suggested_ckd_g_category","G3a");
        m.put("suggested_ckd_stage","Stage 3a");
        m.put("risk_category","URGENT_REVIEW");
        m.put("coding_status","AI_ASSISTED_SUGGESTION");
        m.put("review_status","AWAITING_REVIEW");
        try(var doc=Loader.loadPDF(CkdAssessmentReportService.pdf(m,List.of(),List.of(),List.of(),ASSESSMENT).bytes())){
            CkdPdfTestSupport.concise(doc);
            var stripper=new PDFTextStripper();
            stripper.setEndPage(1);
            String page=stripper.getText(doc).replaceAll("\\s+"," ");
            for(String part:List.of("Suggested ICD-10-CM N18.31","Chronic kidney disease, stage 3a","Stage 3a / G3a",
                    "urgent review","clinician confirmation required","awaiting review"))assertTrue(page.contains(part),part);
        }
        m.remove("suggested_icd_code");
        try(var doc=Loader.loadPDF(CkdAssessmentReportService.pdf(m,List.of(),List.of(),List.of(),ASSESSMENT).bytes())){
            String text=CkdPdfTestSupport.concise(doc);
            assertTrue(text.contains("ICD code unavailable"));
            assertFalse(text.contains("N18.31"));
        }
    }

    @Test void doctorReviewRequiresAssignedDoctorAndIsAuditedOnlyOnce(){
        var sql=mock(SqlSupport.class);
        var access=mock(ClinicalPatientAccess.class);
        var predictions=mock(CkdPredictionService.class);
        var service=new CkdAssessmentReportService(sql,mock(DocumentStorageService.class),access,predictions);
        var doctor=actor();
        for(String role:List.of("nurse","super_admin","patient","hospital_admin")){
            var other=new GovCarePrincipal(UUID.randomUUID(),doctor.hospitalId(),null,null,"x@example.org","Test",role,Set.of("*"),true,false,1);
            assertThrows(ApiException.class,()->service.markReviewed(other,ASSESSMENT,PATIENT));
        }
        verifyNoInteractions(sql,predictions);
        when(predictions.assessmentScope(doctor,ASSESSMENT,true)).thenReturn(doctor);
        var wrongPatient=UUID.randomUUID();
        doThrow(ApiException.forbidden("Not assigned")).when(access).requireClinicalWrite(doctor,wrongPatient);
        assertThrows(ApiException.class,()->service.markReviewed(doctor,ASSESSMENT,wrongPatient));
        verifyNoInteractions(sql);
        when(sql.update(contains("update ai_assessments"),anyMap())).thenReturn(1,0);
        when(sql.required(contains("review_status"),anyMap(),anyString())).thenReturn(Map.of("status","REVIEWED"));
        assertEquals("REVIEWED",service.markReviewed(doctor,ASSESSMENT,PATIENT).get("status"));
        assertThrows(ApiException.class,()->service.markReviewed(doctor,ASSESSMENT,PATIENT));
        verify(sql).update(contains("insert into audit_logs"),argThat(p->doctor.id().equals(p.get("actor"))
            && "CKD_ASSESSMENT_REVIEWED".equals(p.get("action")) && PATIENT.equals(p.get("patient"))));
    }

    @Test void reviewedAssessmentKeepsDoctorDateAndRelatedFindings()throws Exception{
        var m=fixture(false);
        m.put("review_status","REVIEWED");
        m.put("assessment_reviewer","Dr Synthetic");
        m.put("reviewed_at",Instant.parse("2026-10-07T10:00:00Z"));
        var saved=new com.fasterxml.jackson.databind.ObjectMapper().readTree("""
            {"hyperkalemia":{"moduleReviewState":"DEFER","clinicalAssessment":{"clinicalSignal":{"label":"Stored signal"}}},
             "cardiovascularMonitoring":{"clinicalSignal":{"label":"Surveillance recommended"}}}
            """);
        var rendered=CkdAssessmentReportService.pdf(m,List.of(),List.of(),List.of(),ASSESSMENT,null,Map.of(),List.of(),null,saved);
        try(var doc=Loader.loadPDF(rendered.bytes())){
            String text=CkdPdfTestSupport.concise(doc);
            for(String part:List.of("Related risks","CKD progression","Acute kidney injury","Stored signal","defer","Surveillance recommended","Dr Synthetic",
                "Reviewed 07 Oct 2026","unsigned summary"))assertTrue(text.contains(part),part);
        }
    }

    @Test void deniedAssessmentCannotReadDataOrGenerateAFile() {
        SqlSupport sql = mock(SqlSupport.class); DocumentStorageService storage = mock(DocumentStorageService.class);
        ClinicalPatientAccess access = mock(ClinicalPatientAccess.class); CkdPredictionService predictions = mock(CkdPredictionService.class);
        var actor = actor(); when(predictions.assessmentScope(actor, ASSESSMENT, true)).thenThrow(ApiException.forbidden("Not assigned"));
        var service = new CkdAssessmentReportService(sql, storage, access, predictions);
        assertThrows(ApiException.class, () -> service.generate(actor, ASSESSMENT)); verifyNoInteractions(sql, storage);
    }

    @Test void reportGenerationRequiresClinicalWrite() {
        SqlSupport sql = mock(SqlSupport.class); DocumentStorageService storage = mock(DocumentStorageService.class);
        ClinicalPatientAccess access = mock(ClinicalPatientAccess.class); CkdPredictionService predictions = mock(CkdPredictionService.class);
        var actor = actor(); when(predictions.assessmentScope(actor, ASSESSMENT, true)).thenReturn(actor);
        when(sql.required(anyString(), anyMap(), anyString())).thenReturn(fixture(true));
        doThrow(ApiException.forbidden("Write required")).when(access).requireClinicalWrite(actor, PATIENT);
        var service = new CkdAssessmentReportService(sql, storage, access, predictions);
        assertThrows(ApiException.class, () -> service.generate(actor, ASSESSMENT));
        verify(sql, never()).list(anyString(), anyMap()); verifyNoInteractions(storage);
    }

    @Test void reportDownloadChecksPatientScopeBeforeStorageAccess() {
        SqlSupport sql = mock(SqlSupport.class); DocumentStorageService storage = mock(DocumentStorageService.class);
        ClinicalPatientAccess access = mock(ClinicalPatientAccess.class); CkdPredictionService predictions = mock(CkdPredictionService.class);
        var actor = actor(); when(sql.required(anyString(), anyMap(), anyString())).thenReturn(Map.of("patient_id", PATIENT));
        when(access.clinicalScope(actor, PATIENT, false)).thenThrow(ApiException.forbidden("Different hospital"));
        var service = new CkdAssessmentReportService(sql, storage, access, predictions);
        assertThrows(ApiException.class, () -> service.content(actor, UUID.randomUUID())); verifyNoInteractions(storage);
    }
}
