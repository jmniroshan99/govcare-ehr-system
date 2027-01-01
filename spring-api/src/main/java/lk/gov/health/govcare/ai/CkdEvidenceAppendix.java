package lk.gov.health.govcare.ai;

import com.fasterxml.jackson.databind.*;
import com.lowagie.text.*;
import com.lowagie.text.pdf.PdfWriter;
import lk.gov.health.govcare.common.*;
import lk.gov.health.govcare.security.*;
import lk.gov.health.govcare.audit.AuditService;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

import java.io.*;
import java.util.Map;
import java.util.UUID;
import java.util.List;

/** A separate download rendered from the same immutable report version. */
@RestController
public class CkdEvidenceAppendix {
    private final CurrentUser current;
    private final CkdGeneratedReports archive;
    private final SqlSupport db;
    private final ObjectMapper mapper;
    private final AuditService audit;

    public CkdEvidenceAppendix(CurrentUser current,CkdGeneratedReports archive,SqlSupport db,ObjectMapper mapper,AuditService audit){
        this.current=current;this.archive=archive;this.db=db;this.mapper=mapper;this.audit=audit;
    }

    @GetMapping("/api/ai-cdss/ckd/assessments/reports/{id}/appendix")
    public ResponseEntity<byte[]> appendix(@PathVariable UUID id) throws IOException {
        var actor=current.get();
        archive.content(actor,id,CkdGeneratedReports.Purpose.DOWNLOAD);
        var record=db.required("""
          select g.ckd_snapshot,g.report_uuid,g.version from generated_reports g
          where g.id=:id and g.report_type='CKD_AI_PDF' and g.status='ACTIVE' and g.ckd_snapshot is not null
          """,Map.of("id",id),"This version has no stored evidence appendix.");
        JsonNode source=mapper.valueToTree(record.get("ckd_snapshot"));
        var assessment=source.path("assessment");
        var bytes=new ByteArrayOutputStream();
        try{
            var doc=new Document(PageSize.A4,42,42,45,45);
            PdfWriter.getInstance(doc,bytes);doc.open();
            heading(doc,"GovCare EHR   /   CKD evidence appendix");
            line(doc,"Confidential   /   "+assessment.path("patient_no").asText()+"   /   Version "+record.get("version"));
            line(doc,"Summary reference   "+record.get("report_uuid"));
            line(doc,"This appendix preserves the saved inputs and review notes. Refer to the linked two-page summary for findings, uncertainty and clinical alerts.");
            heading(doc,"Measurements and reported history");
            for(var input:source.path("inputs")){
                var meta=input.path("source_metadata");
                String when=meta.path("clinicalDate").asText("");
                String key=input.path("feature_key").asText().replaceAll("([a-z])([A-Z])","$1 $2");
                line(doc,key+"    "+input.path("value_numeric").asText("Unavailable")+" "+input.path("unit").asText("")+
                    "    /    "+input.path("source_type").asText("Source unavailable")+(when.isBlank()?"":"    /    "+when));
            }
            heading(doc,"Assessment and clinical review");
            for(String name:List.of("model_version","clinic_name","clinic_token","visit_no","clinician_name","suggested_icd_system",
                 "suggested_icd_code","clinician_icd","coding_basis","review_status","assessment_reviewer","reviewed_at","clinic_decision",
                 "clinic_comments","clinic_next","clinic_follow_date","clinic_plan")){
                if(assessment.hasNonNull(name))line(doc,name.replace('_',' ')+"    /    "+assessment.path(name).asText());
            }
            for(var recommendation:source.path("recommendations"))
                if(recommendation.hasNonNull("recommendation_text"))line(doc,recommendation.path("recommendation_text").asText());
            doc.close();
        }catch(DocumentException ex){throw new IOException("Cannot produce evidence appendix.",ex);}
        audit.record(actor,"clinics","ckd_appendix_download","generated_reports",id,null,null);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_PDF)
            .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=govcare-ckd-evidence-"+id+".pdf").body(bytes.toByteArray());
    }
    private static void heading(Document doc,String s)throws DocumentException{
        doc.add(CkdPdfLayout.paragraph(s,14,Font.BOLD,CkdPdfLayout.TEAL));
    }
    private static void line(Document doc,String s)throws DocumentException{
        doc.add(CkdPdfLayout.paragraph(s,10,Font.NORMAL,CkdPdfLayout.NAVY));
    }
}
