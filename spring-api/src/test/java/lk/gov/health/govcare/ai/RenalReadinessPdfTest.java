package lk.gov.health.govcare.ai;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class RenalReadinessPdfTest {
    @Test void insufficientPdfNamesMissingRequirementsAndNeverPrintsZeroOfZeroAsStable() throws Exception {
        var context=RenalReadinessTest.data(List.of());var out=RenalClinicalModules.assemble(context,RenalReadinessTest.registry(),RenalReadinessTest.NOW);out.put("snapshotId",UUID.randomUUID().toString());
        var rendered = pdf(context,out);
        byte[] bytes=rendered.bytes();
        try(var document=Loader.loadPDF(bytes)){
            String text=CkdPdfTestSupport.concise(document);
            CkdPdfTestSupport.assertSourceEquals(out,rendered.source().path("clinicalSnapshot"));
            assertFalse(text.contains("0/0"));
            assertFalse(text.contains("Directional composite: 0%"));
            assertTrue(text.toLowerCase().contains("not")||text.toLowerCase().contains("unavailable"));
        }save("readiness-empty-v48.pdf",bytes);
    }
    @Test void pairedUreaPdfSeparatesMeasuredUrrFromNotReadyForecast() throws Exception {
        var context=RenalReadinessTest.data(List.of(RenalReadinessTest.row(1,true,RenalReadinessTest.labs())));var out=RenalClinicalModules.assemble(context,RenalReadinessTest.registry(),RenalReadinessTest.NOW);out.put("snapshotId",UUID.randomUUID().toString());
        var rendered = pdf(context,out);
        byte[] bytes=rendered.bytes();
        try(var document=Loader.loadPDF(bytes)){
            String text=CkdPdfTestSupport.concise(document);
            CkdPdfTestSupport.assertSourceEquals(out,rendered.source().path("clinicalSnapshot"));
            assertTrue(text.contains("65"),"Measured URR must not disappear when the forecast is unavailable");
            assertFalse(text.contains("Research Risk Score:"));
            assertFalse(text.contains("0/0"));
        }save("readiness-paired-v48.pdf",bytes);
    }
    private CkdConcisePdfReport.Rendered pdf(SriLankanRenalIntelligenceService.Overview context,com.fasterxml.jackson.databind.JsonNode out){
        return CkdAssessmentReportService.pdf(Map.of("patient_no","OPERATIONAL-QA-ONLY","full_name","Operational QA; not a clinical subject","model_version","Software verification"),List.of(),List.of(),List.of(),UUID.randomUUID(),null,Map.of(),List.of(),context,out);
    }
    private void save(String name,byte[] bytes)throws Exception{String directory=System.getProperty("govcare.renal.readiness.qa.output");if(directory!=null){Path target=Path.of(directory);Files.createDirectories(target);Files.write(target.resolve(name),bytes);}}
}
