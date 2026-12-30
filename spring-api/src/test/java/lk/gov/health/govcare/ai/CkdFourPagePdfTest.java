package lk.gov.health.govcare.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Production export regressions for the four-page clinical summary and its lossless source attachment. */
class CkdFourPagePdfTest {
    private static final ObjectMapper JSON=new ObjectMapper().findAndRegisterModules()
            .enable(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_INTEGER_FOR_INTS);
    private static final UUID ASSESSMENT=UUID.fromString("a618f2f2-a428-4a46-bffd-c40170d7e714");
    private static final String LONG_IDENTIFIER="LONG_RAW_IDENTIFIER_BEGIN_"+"abcdef0123456789".repeat(48)+"_LONG_RAW_IDENTIFIER_END";
    private static final String LONG_NOTE="LONG_NOTE_BEGIN "+"Synthetic saved clinical review context must be retained in its original source. ".repeat(300)+" LONG_NOTE_END";

    @Test void missingDataUsesFourIntentionalReadablePagesWithoutInventingResults()throws Exception{
        byte[] bytes=export(identity(),List.of(),List.of(),List.of(),null,null);
        temporaryArtifact("missing-source.pdf",bytes);
        try(var pdf=Loader.loadPDF(bytes)){
            inspectPages(pdf);
            String text=text(pdf).toLowerCase(java.util.Locale.ROOT);
            assertTrue(text.contains("not recorded")||text.contains("not available")||text.contains("unavailable"));
            assertFalse(text.contains("recorded hemoglobin: 0"));
            assertFalse(text.contains("recorded potassium: 0"));
            JsonNode source=attachment(pdf);
            assertEquals(ASSESSMENT.toString(),source.path("assessmentId").asText());
            CkdPdfTestSupport.assertSourceEquals(JSON.valueToTree(identity()),source.path("assessment"));
            assertTrue(source.path("inputs").isArray());
            assertTrue(source.path("inputs").isEmpty());
        }
    }

    @Test void realSavedContractIsSummarizedWithoutChangingOrDroppingItsSource()throws Exception{
        ObjectNode clinical=savedSnapshot();
        JsonNode original=clinical.deepCopy();
        var exactValue=new java.math.BigDecimal("10.12345678901234567890123456789");
        var exactSequence=new java.math.BigInteger("9007199254740993");
        var inputs=List.<Map<String,Object>>of(Map.of("feature_key","HemoglobinLevels","value_numeric",exactValue,
                "unit","g/dL","source_type","EHR","source_report",LONG_IDENTIFIER,"numeric_source_sequence",exactSequence));
        var factors=List.<Map<String,Object>>of(Map.of("feature_key","HemoglobinLevels","contribution_value",.125,
                "explanation","DETAILED_FACTOR_SOURCE_SENTINEL"));
        var recommendations=List.<Map<String,Object>>of(Map.of("sequence_no",1,"recommendation_text","Review the verified source and saved clinical decisions."));
        ObjectNode outlook=JSON.createObjectNode().put("id","SYNTHETIC-OUTLOOK-SOURCE").put("status","UNAVAILABLE")
                .put("interpretation","No new outlook is calculated during export.");
        byte[] bytes=export(identity(),inputs,factors,recommendations,clinical,outlook);
        try(var pdf=Loader.loadPDF(bytes)){
            inspectPages(pdf);
            String printed=text(pdf);
            assertTrue(printed.contains("27.10%") && printed.contains("81.00%"));
            assertFalse(printed.contains("0.2710"));
            assertTrue(printed.contains("SLST"));
            assertFalse(printed.contains("Collected (UTC)"));
            assertTrue(printed.toLowerCase(java.util.Locale.ROOT).contains("potassium"));
            assertTrue(printed.contains("2 mmol/L")||printed.contains("2.0 mmol/L")||printed.contains("2.00 mmol/L")||printed.contains("Severe low potassium"));
            assertFalse(printed.contains(LONG_IDENTIFIER));
            assertFalse(printed.contains("DETAILED_FACTOR_SOURCE_SENTINEL"));
            JsonNode source=attachment(pdf);
            CkdPdfTestSupport.assertSourceEquals(original,source.path("clinicalSnapshot"));
            CkdPdfTestSupport.assertSourceEquals(JSON.valueToTree(inputs),source.path("inputs"));
            CkdPdfTestSupport.assertSourceEquals(JSON.valueToTree(factors),source.path("factors"));
            CkdPdfTestSupport.assertSourceEquals(JSON.valueToTree(recommendations),source.path("recommendations"));
            CkdPdfTestSupport.assertSourceEquals(outlook,source.path("outlookSnapshot"));
            assertEquals(LONG_IDENTIFIER,source.path("inputs").get(0).path("source_report").asText());
            assertEquals(exactValue,source.path("inputs").get(0).path("value_numeric").decimalValue(),"Preserve every decimal digit");
            assertEquals(exactSequence,source.path("inputs").get(0).path("numeric_source_sequence").bigIntegerValue(),"Preserve integers beyond floating-point precision");
        }
        assertEquals(original,clinical,"Rendering must leave the complete saved snapshot unchanged");
    }

    @Test void arbitrarilyLongHistoryAndNotesRemainWithinFourPagesAndRetainFullAttachedRecords()throws Exception{
        ObjectNode clinical=savedSnapshot();
        ObjectNode module=(ObjectNode)clinical.path("anemia");
        module.put("moduleReviewState","MODIFY").put("moduleReviewVersion",7);
        module.putObject("clinicianReview").put("action","MODIFY").put("review_version",7)
                .put("reason","Use verified source dates for follow-up")
                .put("clinical_note",LONG_NOTE)
                .put("modified_interpretation","Continue documented clinical follow-up")
                .put("actor_id",LONG_IDENTIFIER).put("created_at","2026-10-28T09:30:00.123456789Z");
        var evidence=JSON.createArrayNode();
        var inputs=new ArrayList<Map<String,Object>>();
        var factors=new ArrayList<Map<String,Object>>();
        var recommendations=new ArrayList<Map<String,Object>>();
        for(int i=0;i<1200;i++){
            evidence.addObject().put("key","hemoglobin").put("label","Historical hemoglobin "+i)
                    .put("value",10.5+i/1000.0).put("unit","g/dL").put("source","SYNTHETIC_EVIDENCE")
                    .put("observedAt","2026-10-23T01:16:03.706Z").put("sourceId",LONG_IDENTIFIER+"-"+i);
            inputs.add(Map.of("feature_key","HemoglobinLevels","value_numeric",10.5+i/1000.0,
                    "unit","g/dL","source_type","EHR","source_report",LONG_IDENTIFIER+"-"+i));
            if(i<250){
                factors.add(Map.of("feature_key","HemoglobinLevels","contribution_value",i/1000.0,"explanation","SYNTHETIC_FACTOR_"+i));
                recommendations.add(Map.of("sequence_no",i+1,"recommendation_text","SYNTHETIC_FOLLOW_UP_"+i+" "+"Retain the complete saved recommendation in the source. ".repeat(8)));
            }
        }
        ((ObjectNode)module.path("clinicalAssessment").path("explanation")).set("evidence",evidence);
        var patient=identity();
        patient.put("full_name","SYNTHETIC LONG PATIENT NAME "+"Extended patient name ".repeat(100));
        patient.put("patient_no",LONG_IDENTIFIER);
        patient.put("hospital_name","SYNTHETIC QA FACILITY "+"Hospital source text ".repeat(70));
        patient.put("department_name","SYNTHETIC DEPARTMENT "+"Department text ".repeat(60));
        ObjectNode outlook=JSON.createObjectNode().put("id","SYNTHETIC-LARGE-OUTLOOK")
                .put("status","AVAILABLE").put("interpretation","Saved outlook interpretation. ".repeat(150));
        var outlookReview=outlook.putObject("review").put("reason","Synthetic saved outlook plan")
                .put("clinical_note",LONG_NOTE).put("modified_interpretation","Use scheduled review milestones");
        var milestones=outlookReview.putArray("milestones");
        for(int i=0;i<100;i++)milestones.addObject().put("year",i%6)
                .put("title","SYNTHETIC_FOLLOW_UP_MILESTONE_"+i+" "+"Retain the complete stored follow-up plan. ".repeat(8));
        JsonNode original=clinical.deepCopy();
        JsonNode originalOutlook=outlook.deepCopy();
        byte[] bytes=export(patient,inputs,factors,recommendations,clinical,outlook);
        temporaryArtifact("large-source.pdf",bytes);
        try(var pdf=Loader.loadPDF(bytes)){
            inspectPages(pdf);
            String printed=text(pdf);
            assertTrue(printed.toLowerCase(java.util.Locale.ROOT).contains("modify"),"Keep the saved clinician decision visible");
            assertTrue(printed.contains("Continue documented clinical follow-up"),"Keep the concise revised interpretation visible");
            assertTrue(printed.contains("Use verified source dates for follow-up"),"Keep the concise review reason visible");
            assertTrue(printed.contains("Severe low potassium")||printed.toLowerCase(java.util.Locale.ROOT).contains("severe low potassium"),
                    "A significant recorded warning must remain in the clinical summary");
            assertFalse(printed.contains("LONG_NOTE_END"),"Long notes belong in the complete source attachment");
            assertFalse(printed.contains(LONG_IDENTIFIER),"Raw long identifiers must not consume printed pages");
            assertTrue(printed.toLowerCase(java.util.Locale.ROOT).contains("attach")||printed.toLowerCase(java.util.Locale.ROOT).contains("complete source"),
                    "Readers need a clear pointer to the complete evidence/notes");
            assertTrue(printed.length()<28000,"The four printed pages must remain concise");
            JsonNode source=attachment(pdf);
            CkdPdfTestSupport.assertSourceEquals(original,source.path("clinicalSnapshot"));
            CkdPdfTestSupport.assertSourceEquals(originalOutlook,source.path("outlookSnapshot"));
            assertEquals(100,source.path("outlookSnapshot").path("review").path("milestones").size());
            assertEquals(1200,source.path("inputs").size());
            assertEquals(250,source.path("factors").size());
            assertEquals(250,source.path("recommendations").size());
            assertEquals(LONG_NOTE,source.path("clinicalSnapshot").path("anemia").path("clinicianReview").path("clinical_note").asText());
            assertEquals(LONG_IDENTIFIER,source.path("assessment").path("patient_no").asText());
            assertEquals(LONG_IDENTIFIER+"-1199",source.path("inputs").get(1199).path("source_report").asText());
        }
        assertEquals(original,clinical,"Large-source rendering must not mutate clinical records");
        assertEquals(originalOutlook,outlook,"Summarizing follow-up milestones must not alter the stored plan");
    }

    @Test void savedForecastsRemainDistinctFromRecordedMeasurements()throws Exception{
        var rows=List.of(ClinicalResultCalculationsTest.row(31,10.2,8),ClinicalResultCalculationsTest.row(1,10.5,7));
        ObjectNode clinical=ClinicalResultCalculationsTest.mapped(rows,List.of(
                ClinicalResultCalculationsTest.prediction("hb",rows,11.25),
                ClinicalResultCalculationsTest.prediction("urr",rows,68)));
        assertEquals(11.25,clinical.path("anemia").path("clinicalAssessment").path("prediction").path("value").asDouble());
        assertEquals(68,clinical.path("dialysisAdequacy").path("clinicalAssessment").path("prediction").path("value").asDouble());
        byte[] bytes=export(identity(),List.of(),List.of(),List.of(),clinical,null);
        try(var pdf=Loader.loadPDF(bytes)){
            inspectPages(pdf);
            String measurements=pageText(pdf,2).toLowerCase(java.util.Locale.ROOT);
            String predictions=pageText(pdf,3).toLowerCase(java.util.Locale.ROOT);
            assertTrue(measurements.contains("10.5"));
            assertTrue(predictions.contains("11.25"),"The saved Hb output must be displayed without recomputation");
            assertTrue(predictions.contains("68"),"The saved URR output must be displayed without recomputation");
            assertTrue(predictions.contains("research")||predictions.contains("forecast"));
            CkdPdfTestSupport.assertSourceEquals(clinical,attachment(pdf).path("clinicalSnapshot"));
        }
    }

    private static byte[] export(Map<String,Object> assessment,List<Map<String,Object>> inputs,List<Map<String,Object>> factors,
                                 List<Map<String,Object>> recommendations,JsonNode clinical,JsonNode outlook){
        return CkdAssessmentReportService.pdf(assessment,inputs,factors,recommendations,ASSESSMENT,
                null,Map.of(),List.of(),null,clinical,outlook);
    }
    private static Map<String,Object> identity(){
        var identity=new HashMap<String,Object>();
        identity.put("patient_id","2c5edc6b-7fc8-4962-b694-6a686593a7ae");
        identity.put("patient_no","SYNTHETIC-FOUR-PAGE-QA");
        identity.put("full_name","SYNTHETIC SOFTWARE FIXTURE - NOT A REAL PATIENT");
        identity.put("date_of_birth","1981-01-01");identity.put("gender","male");
        identity.put("created_at","2026-10-28T10:09:14.123456789Z");
        identity.put("probability",.271);identity.put("confidence",.81);identity.put("risk_category","MODERATE");
        identity.put("suggested_ckd_stage","Stage 3a");identity.put("suggested_ckd_g_category","G3a");
        identity.put("model_version","SYNTHETIC-SOFTWARE-TEST");
        return identity;
    }
    private static ObjectNode savedSnapshot()throws IOException{
        Path directory=Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while(directory!=null){
            Path file=directory.resolve("verification/ckd-pdf-layout/saved-synthetic-snapshot.json");
            if(Files.isRegularFile(file))return (ObjectNode)JSON.readTree(file.toFile());
            directory=directory.getParent();
        }
        throw new IOException("Synthetic saved source fixture is missing");
    }
    private static JsonNode attachment(PDDocument pdf)throws IOException{
        var names=pdf.getDocumentCatalog().getNames();assertNotNull(names,"Retain the complete source as a PDF attachment");
        var embedded=names.getEmbeddedFiles();assertNotNull(embedded);
        var file=embedded.getNames().get("saved-clinical-snapshot.json");assertNotNull(file);
        JsonNode source=JSON.readTree(file.getEmbeddedFile().toByteArray());
        for(String key:List.of("assessment","assessmentId","inputs","factors","recommendations","clinicalSnapshot","outlookSnapshot","renalPredictions","forecasts","predictive","renalOverview"))
            assertTrue(source.has(key),"Source envelope field missing: "+key);
        return source;
    }
    private static void inspectPages(PDDocument pdf)throws IOException{
        assertEquals(4,pdf.getNumberOfPages(),"Every report uses the four planned clinical pages and can never exceed four");
        String[] concepts={"patient","measurement","prediction","review"};
        var geometry=new Geometry();geometry.getText(pdf);
        for(int page=1;page<=4;page++){
            String visible=pageText(pdf,page).toLowerCase(java.util.Locale.ROOT);
            assertTrue(visible.contains(concepts[page-1]),"Wrong content on planned page "+page);
            assertTrue(visible.length()>90,"Avoid blank or caption-only page "+page);
            final int number=page;
            List<Glyph> glyphs=geometry.glyphs.stream().filter(g->g.page==number).toList();
            for(Glyph glyph:glyphs){
                assertTrue(glyph.x>=34.5f&&glyph.x+glyph.width<=560.5f,"Text outside horizontal bounds: "+glyph);
                assertTrue(glyph.y>=20&&glyph.y<=823,"Text outside page bounds: "+glyph);
                if(glyph.y>=50&&glyph.y<=780)assertTrue(glyph.size>=9,"Printed body must remain at least 9 pt: "+glyph);
            }
            // Consecutive glyphs may kern slightly; distinct text must never paint over another cell/line.
            var sorted=new ArrayList<>(glyphs);sorted.sort(Comparator.comparingDouble((Glyph g)->Math.rint(g.y*4)/4).thenComparingDouble(g->g.x));
            for(int i=1;i<sorted.size();i++){
                Glyph left=sorted.get(i-1),right=sorted.get(i);
                if(Math.abs(left.y-right.y)<.2f&&left.width>0&&right.width>0)
                    assertTrue(left.x+left.width<=right.x+1.8f,"Overlapping printed glyphs: "+left+" / "+right);
            }
        }
        assertFalse(text(pdf).contains("\ufffd"),"Readable embedded fonts must not introduce replacement glyphs");
    }
    private static String text(PDDocument pdf)throws IOException{return new PDFTextStripper().getText(pdf).replaceAll("\\s+"," ");}
    private static void temporaryArtifact(String name,byte[] bytes)throws IOException{
        String folder=System.getProperty("govcare.fourpage.qa.output");
        if(folder!=null){Path directory=Path.of(folder);Files.createDirectories(directory);Files.write(directory.resolve(name),bytes);}
    }
    private static String pageText(PDDocument pdf,int page)throws IOException{
        var stripper=new PDFTextStripper();stripper.setStartPage(page);stripper.setEndPage(page);
        return stripper.getText(pdf).replaceAll("\\s+"," ");
    }
    private record Glyph(int page,String text,float x,float y,float width,float size){}
    private static final class Geometry extends PDFTextStripper{
        final List<Glyph> glyphs=new ArrayList<>();
        Geometry()throws IOException{}
        @Override protected void processTextPosition(TextPosition p){
            if(!p.getUnicode().isBlank())glyphs.add(new Glyph(getCurrentPageNo(),p.getUnicode(),p.getXDirAdj(),p.getYDirAdj(),p.getWidthDirAdj(),p.getFontSizeInPt()));
            super.processTextPosition(p);
        }
    }
}
