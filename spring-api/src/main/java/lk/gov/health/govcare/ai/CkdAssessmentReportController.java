package lk.gov.health.govcare.ai;
import lk.gov.health.govcare.security.CurrentUser;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import java.io.IOException;
import java.util.*;

@RestController
@RequestMapping("/api/ai-cdss/ckd/assessments")
public class CkdAssessmentReportController {
    private final CkdAssessmentReportService reports;
    private final CkdPredictionService predictions;
    private final CurrentUser current;

    public CkdAssessmentReportController(CkdAssessmentReportService reports, CkdPredictionService predictions, CurrentUser current) {
        this.reports=reports;
        this.predictions=predictions;
        this.current=current;
    }

    @GetMapping("/{id}")
    public Map<String,Object> get(@PathVariable UUID id) {
        return predictions.assessment(current.get(),id);
    }

    public record DoctorReview(UUID patientId,boolean acknowledged) {}

    @GetMapping("/{id}/doctor-review")
    public ResponseEntity<Map<String,Object>> reviewState(@PathVariable UUID id,@RequestParam UUID patientId){
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(reports.doctorReview(current.get(),id,patientId));
    }

    @PostMapping("/{id}/doctor-review")
    public ResponseEntity<Map<String,Object>> review(@PathVariable UUID id,@RequestBody DoctorReview body){
        if(!body.acknowledged())throw lk.gov.health.govcare.common.ApiException.badRequest("Confirm assessment review first.");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(reports.markReviewed(current.get(),id,body.patientId()));
    }

    public record ReportSelection(UUID clinicalSnapshotId,UUID outlookSnapshotId,UUID requestId,UUID baseReportId) {}

    @PostMapping("/{id}/report")
    public Map<String,Object> generate(@PathVariable UUID id,@RequestBody(required=false) ReportSelection selection) throws IOException {
        return selection==null ? reports.generate(current.get(),id) : reports.generate(current.get(),id,
                selection.clinicalSnapshotId(),selection.outlookSnapshotId(),selection.requestId(),selection.baseReportId());
    }

    @GetMapping("/{id}/reports")
    public Map<String,Object> list(@PathVariable UUID id) {
        return Map.of("items",reports.list(current.get(),id));
    }

    @GetMapping("/patients/{patientId}/reports")
    public ResponseEntity<Map<String,Object>> history(@PathVariable UUID patientId,@RequestParam Map<String,String> filters) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(reports.history(current.get(),patientId,filters));
    }

    @GetMapping("/reports/{reportId}/download")
    public ResponseEntity<byte[]> download(@PathVariable UUID reportId) throws IOException {
        return response(reports.content(current.get(),reportId));
    }

    @GetMapping("/reports/{reportId}/preview")
    public ResponseEntity<byte[]> preview(@PathVariable UUID reportId) throws IOException {
        return response(reports.content(current.get(),reportId,CkdGeneratedReports.Purpose.PREVIEW));
    }

    @GetMapping("/reports/{reportId}/print")
    public ResponseEntity<byte[]> print(@PathVariable UUID reportId) throws IOException {
        return response(reports.content(current.get(),reportId,CkdGeneratedReports.Purpose.PRINT));
    }

    private ResponseEntity<byte[]> response(CkdAssessmentReportService.StoredReport r) throws IOException {
        byte[] bytes;
  try(var stream=r.resource().getInputStream()){bytes=stream.readAllBytes();}
  // A generated report is a complete immutable document. Return one bounded body
  // rather than Resource range conversion. Clinical responses must not be cached.
  return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).contentLength(bytes.length).cacheControl(CacheControl.noStore())
   .header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment().filename(r.filename()).build().toString()).body(bytes);
 }
}
