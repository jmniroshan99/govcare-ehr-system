package lk.gov.health.govcare.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.pdfbox.Loader;
import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

/** Production two-page summary preserves the complete saved clinical source separately. */
class CkdSavedEvidencePdfLayoutTest {
    private static final ObjectMapper JSON=new ObjectMapper();
    private static final UUID ASSESSMENT=UUID.fromString("a618f2f2-a428-4a46-bffd-c40170d7e714");
    private static final String REVIEW_TIME="2026-10-28T09:30:00.123456789Z";

    @Test void jdbcAssessmentTimestampKeepsItsInstantAndPrecisionInSource()throws Exception{
        var at=java.time.Instant.parse("2026-10-28T10:09:14.123456789Z");
        var rendered = CkdAssessmentReportService.pdf(Map.of("patient_no","SYNTHETIC-TIMESTAMP-QA","created_at",java.sql.Timestamp.from(at)),List.of(),List.of(),List.of(),ASSESSMENT);
        byte[] bytes=rendered.bytes();
        try(var pdf=Loader.loadPDF(bytes)){
            String text=CkdPdfTestSupport.concise(pdf);
            assertEquals(at.toString(),rendered.source().path("assessment").path("created_at").asText());
            assertTrue(text.contains("28 Oct 2026")||text.contains("2026-10-28"));
        }
    }

    @Test void largeAssessmentTablesAreSummarizedWithoutDiscardingSourceRows()throws Exception{
        var inputs=new ArrayList<Map<String,Object>>();var factors=new ArrayList<Map<String,Object>>();
        for(int i=0;i<45;i++){
            inputs.add(Map.of("feature_key","SerumCreatinine","value_numeric",1.5+i/100.0,"unit","mg/dL",
                    "source_type","EHR","source_report","SYNTHETIC_SOURCE_REPORT_"+i+"_WITH_A_LONG_RECORD_REFERENCE.pdf"));
            factors.add(Map.of("feature_key","FamilyHistoryKidneyDisease","input_value",1,"unit","binary",
                    "contribution_direction","INCREASE","contribution_value",.125));
        }
        var rendered = CkdAssessmentReportService.pdf(Map.of("patient_no","SYNTHETIC-TABLE-ROWS"),inputs,factors,List.of(),ASSESSMENT);
        byte[] bytes=rendered.bytes();
        try(var pdf=Loader.loadPDF(bytes)){
            String text=CkdPdfTestSupport.concise(pdf);
            var source=rendered.source();
            assertEquals(45,source.path("inputs").size());
            assertEquals(45,source.path("factors").size());
            for(int i=0;i<45;i++){
                assertEquals(inputs.get(i).get("source_report"),source.path("inputs").get(i).path("source_report").asText());
                assertEquals("FamilyHistoryKidneyDisease",source.path("factors").get(i).path("feature_key").asText());
            }
            assertFalse(text.contains("SYNTHETIC_SOURCE_REPORT_0_WITH_A_LONG_RECORD_REFERENCE.pdf"),
                    "Long source identifiers remain available without cluttering printed pages");
        }
    }

    @Test void missingSnapshotProducesExplicitUnavailableSummaryWithoutInventingValues()throws Exception{
        var rendered=export(null);
        try(var pdf=Loader.loadPDF(rendered.bytes())){
            String text=CkdPdfTestSupport.concise(pdf);
            var source=rendered.source();
            assertTrue(source.path("clinicalSnapshot").isNull());
            assertTrue(source.path("inputs").isEmpty());
            String lower=text.toLowerCase();
            assertTrue(lower.contains("not recorded")||lower.contains("unavailable")||lower.contains("no saved")||lower.contains("not saved"));
            assertFalse(text.contains("Recorded hemoglobin: 0"));
            assertFalse(text.contains("Recorded potassium: 0"));
        }
    }

    @Test void savedReportPreservesCompleteReviewAndDistinctObservationProvenanceInAttachment()throws Exception{
        ObjectNode saved=savedSnapshot();
        var module=(ObjectNode)saved.path("anemia");
        var clinical=(ObjectNode)module.path("clinicalAssessment");
        savedReview(module,"Synthetic review reason must survive export","Synthetic saved clinical note","Synthetic revised interpretation must survive export");
        var row=JSON.createObjectNode().put("key","hemoglobin").put("label","SYNTHETIC EVIDENCE ROW")
                .put("value",10.5).put("unit","g/dL").put("observedAt","2026-10-23T01:16:03.706Z")
                .put("source","SYNTHETIC_PDF_TEST").put("sourceId","DEDUP_SOURCE_ORIGINAL");
        var differentSource=row.deepCopy().put("sourceId","DEDUP_SOURCE_DISTINCT");
        var differentTime=row.deepCopy().put("observedAt","2026-10-22T19:16:03.525Z");
        ((ObjectNode)clinical.path("explanation")).set("evidence",JSON.createArrayNode().add(row).add(row.deepCopy()).add(differentSource).add(differentTime));
        JsonNode original=saved.deepCopy();
        var rendered=export(saved);
        try(var pdf=Loader.loadPDF(rendered.bytes())){
            String text=CkdPdfTestSupport.concise(pdf);
            var source=rendered.source().path("clinicalSnapshot");
            CkdPdfTestSupport.assertSourceEquals(original,source);
            assertEquals(4,source.path("anemia").path("clinicalAssessment").path("explanation").path("evidence").size(),
                    "Source attachment retains every original row; presentation never rewrites the evidence");
            var review=source.path("anemia").path("clinicianReview");
            assertEquals(REVIEW_TIME,review.path("created_at").asText());
            assertEquals("synthetic-reviewing-clinician",review.path("actor_id").asText());
            assertEquals("Synthetic revised interpretation must survive export",review.path("modified_interpretation").asText());
            assertTrue(text.toLowerCase().contains("modify"),"Saved clinical decision remains visible");
            assertTrue(text.contains("Synthetic review reason"),"Saved review reason is summarized");
            assertTrue(text.contains("Synthetic revised interpretation"),"Saved revised interpretation is summarized");
            assertFalse(text.contains("| null |"));
        }
        assertEquals(original,saved,"Rendering does not mutate the immutable input contract");
        var review=(ObjectNode)module.path("clinicianReview");
        review.putNull("clinical_note").putNull("modified_interpretation").putNull("actor_id").putNull("created_at");
        var rendered=export(saved);
        try(var pdf=Loader.loadPDF(rendered.bytes())){
            String text=CkdPdfTestSupport.concise(pdf);
            assertTrue(text.contains("Synthetic review reason"));
            assertTrue(rendered.source().path("clinicalSnapshot").path("anemia").path("clinicianReview").path("clinical_note").isNull());
            for(String invalid:List.of("Clinical notes: null","Revised interpretation: null","Reviewed by: null"))assertFalse(text.contains(invalid),invalid);
        }
    }

    @Test void longNotesIdentifiersUrlsAndHistoryRemainCompleteWithoutAddingPrintedPages()throws Exception{
        ObjectNode saved=savedSnapshot();
        var module=(ObjectNode)saved.path("anemia");
        var clinical=(ObjectNode)module.path("clinicalAssessment");
        String note="LONG_NOTE_BEGIN "+"Synthetic clinical review context retained verbatim across page boundaries. ".repeat(80)+" LONG_NOTE_END";
        savedReview(module,"Long synthetic review reason",note,"LONG_REVISED_INTERPRETATION_SENTINEL");
        String longId="LONG_IDENTIFIER_BEGIN"+"abcdef0123456789".repeat(28)+"LONG_IDENTIFIER_END";
        String longUrl="https://example.govcare.test/reference/"+"synthetic-reference-segment-".repeat(24)+"URL_END_SENTINEL";
        var rows=JSON.createArrayNode();
        for(int i=0;i<75;i++)rows.addObject().put("key","hemoglobin").put("label","Synthetic stress Hb "+i).put("value",10.5+i/100.0).put("unit","g/dL")
                .put("observedAt","2026-10-23T01:16:03.706Z").put("source","SYNTHETIC_PDF_TEST").put("sourceId",String.format(java.util.Locale.ROOT,"PDFSTRESSROW%03d",i));
        rows.addObject().put("label","Long source identifier").put("value",10.5).put("unit","g/dL").put("observedAt","2026-10-23T01:16:03.706Z").put("source","SYNTHETIC_PDF_TEST").put("sourceId",longId);
        ((ObjectNode)clinical.path("explanation")).set("evidence",rows);
        ((ObjectNode)clinical.path("rule")).putArray("sources").add(longUrl);
        JsonNode original=saved.deepCopy();
        var rendered=export(saved);
        try(var pdf=Loader.loadPDF(rendered.bytes())){
            String text=CkdPdfTestSupport.concise(pdf);
            var source=rendered.source().path("clinicalSnapshot");
            CkdPdfTestSupport.assertSourceEquals(original,source);
            assertEquals(note,source.path("anemia").path("clinicianReview").path("clinical_note").asText());
            var evidence=source.path("anemia").path("clinicalAssessment").path("explanation").path("evidence");
            assertEquals(76,evidence.size());
            assertEquals(longId,evidence.get(75).path("sourceId").asText());
            assertEquals(longUrl,source.path("anemia").path("clinicalAssessment").path("rule").path("sources").get(0).asText());
            assertFalse(text.contains("LONG_NOTE_END"),"Long notes are summarized rather than appended to printed pages");
            assertFalse(text.contains(longId));
            assertFalse(text.contains(longUrl));
            assertTrue(text.toLowerCase().contains("modify"),"The saved decision remains visible despite long note content");
        }
        assertEquals(original,saved);
    }

    private static ObjectNode savedSnapshot()throws IOException{
        Path directory=Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while(directory!=null){
            Path fixture=directory.resolve("verification/ckd-pdf-layout/saved-synthetic-snapshot.json");
            if(Files.isRegularFile(fixture))return (ObjectNode)JSON.readTree(fixture.toFile());
            directory=directory.getParent();
        }
        throw new IOException("Saved synthetic PDF fixture is missing");
    }

    private static void savedReview(ObjectNode module,String reason,String note,String interpretation){
        module.put("moduleReviewState","MODIFY").put("moduleReviewVersion",3);
        module.putObject("clinicianReview").put("action","MODIFY").put("review_version",3).put("reason",reason).put("clinical_note",note)
                .put("modified_interpretation",interpretation).put("actor_id","synthetic-reviewing-clinician").put("created_at",REVIEW_TIME);
    }

    private static CkdConcisePdfReport.Rendered export(JsonNode snapshot){
        var identity=new HashMap<String,Object>();
        identity.put("patient_id","2c5edc6b-7fc8-4962-b694-6a686593a7ae");identity.put("patient_no","SYNTHETIC-PDF-LAYOUT-QA");
        identity.put("full_name","SYNTHETIC SOFTWARE FIXTURE - NOT A REAL PATIENT");identity.put("model_version","Synthetic software verification only");
        identity.put("date_of_birth","1987-01-01");identity.put("gender","male");identity.put("created_at","2026-10-28T10:09:14.448692Z");
        identity.put("probability",.32);identity.put("confidence",.68);identity.put("risk_category","LOW");
        return CkdAssessmentReportService.pdf(identity,List.of(),List.of(),List.of(),ASSESSMENT,null,Map.of(),List.of(),null,snapshot,null);
    }
}
