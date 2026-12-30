package lk.gov.health.govcare.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import lk.gov.health.govcare.ai.predictive.*;
import lk.gov.health.govcare.common.*;
import lk.gov.health.govcare.security.*;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PredictiveReportReadOnlyTest {
    private static final Instant CUTOFF=Instant.parse("2026-10-28T08:00:00Z");
    private final UUID patient=UUID.randomUUID(), hospital=UUID.randomUUID();
    private final GovCarePrincipal actor=new GovCarePrincipal(UUID.randomUUID(),UUID.randomUUID(),null,null,
            "synthetic-report@govcare.test","Synthetic report QA","super_admin",Set.of("*"),true,false,1);
    private final GovCarePrincipal scoped=new GovCarePrincipal(actor.id(),hospital,null,null,
            actor.email(),actor.fullName(),actor.role(),actor.permissions(),true,false,1);
    private final SqlSupport sql=mock(SqlSupport.class);
    private final LongitudinalClinicalFeatureService longitudinal=mock(LongitudinalClinicalFeatureService.class);
    private final CkdProgressionForecastService forecast=mock(CkdProgressionForecastService.class);
    private final KidneyFailureRiskCalculator kidney=mock(KidneyFailureRiskCalculator.class);
    private final HyperkalemiaRiskService potassium=mock(HyperkalemiaRiskService.class);
    private final AnemiaRiskService anemia=mock(AnemiaRiskService.class);
    private final CardiovascularRiskCalculator cardiovascular=mock(CardiovascularRiskCalculator.class);
    private final ObjectMapper mapper=new ObjectMapper().findAndRegisterModules();
    private final PredictiveIntelligenceService service=new PredictiveIntelligenceService(sql,mock(JsonSupport.class),mapper,
            mock(ClinicalPatientAccess.class),forecast,kidney,longitudinal,potassium,anemia,cardiovascular);

    private ClinicalIntelligenceEngine.Analysis context(List<ClinicalIntelligenceEngine.Finding> findings){
        var analysis=new ClinicalIntelligenceEngine.Analysis(CUTOFF,ClinicalIntelligenceEngine.RULE_VERSION,List.of(),
                new ClinicalIntelligenceEngine.Quality(0,0,0,7,null,"Synthetic QA",ClinicalDataQualityService.REQUIRED,List.of()),
                new ClinicalIntelligenceEngine.Classification(null,null,"NOT_ESTABLISHED","Synthetic QA"),
                new ClinicalIntelligenceEngine.Safety("INSUFFICIENT_DATA",true,List.of("No forecast calculation allowed"),"Synthetic QA"),findings);
        var medications=new LongitudinalClinicalFeatureService.MedicationContext(List.of(),List.of(),false,false,"Reconcile source medications");
        when(longitudinal.load(actor,patient,false)).thenReturn(new LongitudinalClinicalFeatureService.LoadedClinicalData(
                scoped,Map.of("id",patient,"patient_no","SYNTHETIC-REPORT"),analysis,false,medications,LocalDate.of(1970,1,1)));
        return analysis;
    }

    @Test void reportOverviewPreservesMeasuredAnalysisAndSavedReviewsWithoutRiskCalculators(){
        var finding=new ClinicalIntelligenceEngine.Finding("synthetic-finding","Recorded finding","Saved source reason","REVIEW",
                "MEASURED","Synthetic source","Review recorded evidence",List.of("observation-id"),"saved-fingerprint");
        var analysis=context(List.of(finding));
        when(sql.list(contains("from predictive_recommendations"),anyMap())).thenAnswer(call->{
            Map<String,Object> params=call.getArgument(1);
            UUID id=((List<UUID>)params.get("ids")).getFirst();
            return List.of(Map.of("id",id,"review_state","MODIFY","version",2,"reason","Reviewed saved source",
                    "reason_code","CLINICAL_JUDGMENT","clinical_note","Saved clinical note",
                    "modified_recommendation","Saved revised recommendation","reviewed_at",CUTOFF.minusSeconds(10)));
        });

        var overview=service.reportOverview(actor,patient);

        assertSame(analysis,overview.analysis());
        assertEquals("Saved revised recommendation",overview.recommendations().getFirst().modifiedRecommendation());
        assertEquals("Saved clinical note",overview.recommendations().getFirst().clinicalNote());
        assertTrue(overview.risks().isEmpty());
        assertFalse(overview.canReview());
        verifyNoInteractions(forecast,kidney,potassium,anemia,cardiovascular);
        verify(sql,never()).update(anyString(),anyMap());
    }

    @Test void reportForecastsReadSavedTenantScopedOutputsAtAssessmentCutoff()throws Exception{
        context(List.of());
        var stored=output(6,112.345);
        when(sql.list(contains("from predictive_prediction_snapshots s"),anyMap())).thenReturn(List.of(row(stored,6)));

        var result=service.reportForecasts(actor,patient,CUTOFF);

        assertEquals(stored,result.get(6));
        assertEquals(112.345,result.get(6).projectedEgfr());
        assertThrows(UnsupportedOperationException.class,()->result.clear());
        ArgumentCaptor<String> query=ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Map<String,Object>> params=ArgumentCaptor.forClass(Map.class);
        verify(sql).list(query.capture(),params.capture());
        assertTrue(query.getValue().contains("s.hospital_id=:h and s.patient_id=:p"));
        assertTrue(query.getValue().contains("s.created_at<=:cutoff"));
        assertTrue(query.getValue().contains("s.horizon_months in (3,6,12)"));
        assertEquals(hospital,params.getValue().get("h"));
        assertEquals(patient,params.getValue().get("p"));
        assertEquals(CUTOFF.atOffset(java.time.ZoneOffset.UTC),params.getValue().get("cutoff"),
                "The PostgreSQL JDBC parameter must use a supported timestamp type");
        assertEquals(CkdProgressionForecastService.MODEL_KEY,params.getValue().get("modelKey"));
        assertEquals(CkdProgressionForecastService.MODEL_VERSION,params.getValue().get("version"));
        verifyNoInteractions(forecast,kidney,potassium,anemia,cardiovascular);
        verify(sql,never()).update(anyString(),anyMap());
        verify(sql,never()).one(anyString(),anyMap());
    }

    @Test void malformedWrongModelWrongHorizonAndFutureSnapshotsStayUnavailable()throws Exception{
        context(List.of());
        var malformed=row(output(3,45),3);malformed.put("outputs_json","{broken");
        var empty=row(output(3,45),3);empty.put("outputs_json","[]");
        var wrongHorizon=row(output(12,45),3);
        var wrongModel=row(output(3,45),3);wrongModel.put("registry_model_key","hb");
        var wrongVersion=row(output(3,45),3);wrongVersion.put("model_version","other-model");
        var renalKey=row(output(3,45),3);renalKey.put("model_key","urr");
        var future=row(output(3,45),3);future.put("created_at",CUTOFF.plusSeconds(1));
        when(sql.list(anyString(),anyMap())).thenReturn(List.of(malformed,empty,wrongHorizon,wrongModel,wrongVersion,renalKey,future));

        assertTrue(service.reportForecasts(actor,patient,CUTOFF).isEmpty());

        verifyNoInteractions(forecast,kidney,potassium,anemia,cardiovascular);
        verify(sql,never()).update(anyString(),anyMap());
    }

    @Test void accessDenialPrecedesEverySavedPredictionRead(){
        when(longitudinal.load(actor,patient,false)).thenThrow(ApiException.forbidden("Synthetic access denied"));

        assertThrows(ApiException.class,()->service.reportOverview(actor,patient));
        assertThrows(ApiException.class,()->service.reportForecasts(actor,patient,CUTOFF));

        verifyNoInteractions(sql,forecast,kidney,potassium,anemia,cardiovascular);
    }

    private CkdProgressionForecastService.Forecast output(int horizon,double projected){
        return new CkdProgressionForecastService.Forecast("AVAILABLE",horizon,50d,projected,null,null,-3d,
                "DECLINING","DECLINING","LIMITED",3,120,CkdProgressionForecastService.METHOD,
                CkdProgressionForecastService.MODEL_VERSION,CkdProgressionForecastService.VALIDATION_STATUS,
                CkdProgressionForecastService.LOCAL_VALIDATION_STATUS,CUTOFF.minusSeconds(86400),
                CUTOFF.plusSeconds(horizon*30L*86400),"NOT_ESTIMATED","Immutable stored forecast QA");
    }
    private Map<String,Object> row(CkdProgressionForecastService.Forecast output,int horizon)throws Exception{
        Map<String,Object> row=new HashMap<>();
        row.put("horizon_months",horizon);row.put("outputs_json",mapper.writeValueAsString(output));
        row.put("created_at",CUTOFF.minusSeconds(10));row.put("model_key",null);
        row.put("registry_model_key",CkdProgressionForecastService.MODEL_KEY);
        row.put("model_version",CkdProgressionForecastService.MODEL_VERSION);
        return row;
    }
}
