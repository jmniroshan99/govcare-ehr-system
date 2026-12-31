package lk.gov.health.govcare.ai;

import lk.gov.health.govcare.audit.AuditService;
import lk.gov.health.govcare.common.ApiException;
import lk.gov.health.govcare.common.SqlSupport;
import lk.gov.health.govcare.documents.DocumentAccessService;
import lk.gov.health.govcare.documents.DocumentStorageService;
import lk.gov.health.govcare.security.ClinicalPatientAccess;
import lk.gov.health.govcare.security.GovCarePrincipal;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;

/** Only generated CKD PDFs can enter this archive. Uploaded clinical evidence is separate. */
@Service
public class CkdGeneratedReports {
    public enum Purpose { PREVIEW, PRINT, DOWNLOAD }
    private final SqlSupport sql;
    private final ClinicalPatientAccess access;
    private final DocumentAccessService documents;
    private final DocumentStorageService storage;

    public CkdGeneratedReports(SqlSupport sql, ClinicalPatientAccess access, DocumentAccessService documents,
                               DocumentStorageService storage) {
        this.sql = sql;
        this.access = access;
        this.documents = documents;
        this.storage = storage;
    }

    private static final String SOURCE = """
            from generated_reports g
            join ai_ckd_predictions p on p.id=g.assessment_id and p.patient_id=g.patient_id and p.hospital_id=g.hospital_id
            join ai_assessments a on a.id=p.id and a.patient_id=g.patient_id and a.hospital_id=g.hospital_id
            join patient_documents d on d.id=g.patient_document_id and d.patient_id=g.patient_id and d.hospital_id=g.hospital_id
            join hospitals h on h.id=g.hospital_id
            join app_users u on u.id=g.generated_by
            where g.report_type='CKD_AI_PDF' and g.mime_type='application/pdf' and g.status='ACTIVE'
              and d.document_status not in ('ARCHIVED','REJECTED') and d.mime_type='application/pdf'
              and g.patient_id=:patient and g.hospital_id=:hospital
            """;
    private static final String FIELDS = """
            g.id::text, g.report_uuid::text "reportUuid", g.patient_id::text "patientId",
            g.assessment_id::text "assessmentId", g.patient_document_id::text "documentId",
            p.created_at "assessmentDate", g.generated_at "generatedAt", u.full_name "generatedBy",
            h.name "hospital", g.report_type "reportType", g.version, g.status,
            d.document_status "documentStatus", d.file_size_bytes "fileSize", g.file_name "fileName"
            """;

    private static boolean has(GovCarePrincipal actor, String permission) {
        return actor.permissions().contains(permission) || actor.permissions().contains("*");
    }

    private GovCarePrincipal scope(GovCarePrincipal actor, UUID patient) {
        if (Set.of("nurse","patient","guardian").contains(actor.role()) && has(actor,"DOCUMENT_VIEW"))
            return access.scopeToPatient(actor,patient);
        if ("hospital_admin".equals(actor.role()) && has(actor,"DOCUMENT_AUDIT_VIEW"))
            return access.scopeToPatient(actor,patient); // Governance metadata only.
        return access.clinicalScope(actor,patient,false);
    }

    private String visibility(GovCarePrincipal actor, Map<String,Object> params) {
        if (Set.of("patient","guardian").contains(actor.role()))
            return " and d.document_status='VERIFIED' and d.patient_release_status='RELEASED_TO_PATIENT'";
        if ("nurse".equals(actor.role())) {
            params.put("department",actor.departmentId());
            // OTHER_CLINICAL_DOCUMENT requires a verified, explicitly shared document for nurses.
            return """
                    and d.document_status='VERIFIED' and exists (
                        select 1 from document_department_access x where x.document_id=d.id
                        and x.department_id=:department and x.revoked_at is null
                        and (x.expires_at is null or x.expires_at>now()))
                    """;
        }
        return "";
    }

    private static LocalDate date(String value) {
        try { return LocalDate.parse(value); }
        catch (DateTimeParseException ex) { throw ApiException.badRequest("Invalid report date."); }
    }

    private static int number(String value, int max) {
        try {
            int n = Integer.parseInt(value);
            if (n > 0 && n <= max) return n;
        } catch (NumberFormatException ignored) {}
        throw ApiException.badRequest("Invalid report page or page size.");
    }

    List<Map<String,Object>> forAssessment(GovCarePrincipal actor,UUID patient,UUID assessment) {
        return sql.list("select " + FIELDS + SOURCE + " and g.assessment_id=:assessment order by g.generated_at desc,g.id desc",
                Map.of("patient",patient,"hospital",actor.hospitalId(),"assessment",assessment));
    }

    public Map<String,Object> history(GovCarePrincipal actor, UUID patient, Map<String,String> filters) {
        AuditService.trackPdf(actor,null,null,"PDF_HISTORY_FAILED");
        var scoped = scope(actor,patient);
        AuditService.trackPdf(scoped,patient,null,"PDF_HISTORY_FAILED");
        var params = new HashMap<String,Object>();
        params.put("patient",patient);
        params.put("hospital",scoped.hospitalId());
        String visible = SOURCE + visibility(scoped,params);
        // Rank before filtering so a search cannot promote an older PDF to latest.
        String query = "with archive as (select " + FIELDS + """
                , row_number() over(partition by g.assessment_id order by g.generated_at desc,g.id desc) as position
                """ + visible + ") select * from archive where true";
        for (String name : List.of("reportUuid","hospital","generatedBy","reportType","assessmentId")) {
            String term = filters.getOrDefault(name,"").trim();
            if (term.isEmpty()) continue;
            if (term.length()>150) throw ApiException.badRequest("Report filter too long.");
            params.put("filter_"+name,term);
            // Identifiers come exclusively from the fixed list above.
            query += name.equals("assessmentId") || name.equals("reportType")
                    ? " and \"" + name + "\"=:filter_" + name
                    : " and strpos(lower(\"" + name + "\"),lower(:filter_" + name + "))>0";
        }
        for (String key : List.of("from","to","assessmentDate")) {
            String value = filters.getOrDefault(key,"");
            if (value.isBlank()) continue;
            params.put(key,date(value));
            query += switch (key) {
                case "from" -> " and (\"generatedAt\" at time zone 'Asia/Colombo')::date >= :from";
                case "to" -> " and (\"generatedAt\" at time zone 'Asia/Colombo')::date <= :to";
                default -> " and (\"assessmentDate\" at time zone 'Asia/Colombo')::date = :assessmentDate";
            };
        }
        if ("true".equals(filters.get("latest"))) query += " and position=1";
        if ("true".equals(filters.get("recent"))) query += " and \"generatedAt\">=now()-interval '7 days'";
        String order = switch (filters.getOrDefault("sort","")) {
            case "oldest" -> "\"generatedAt\" asc,id asc";
            case "assessment" -> "\"assessmentDate\" desc,\"generatedAt\" desc,id desc";
            case "version" -> "version desc,\"generatedAt\" desc,id desc";
            default -> "\"generatedAt\" desc,id desc";
        };
        int page = number(filters.getOrDefault("page","1"),1_000_000);
        int size = number(filters.getOrDefault("size","10"),100);
        params.put("limit",size);
        params.put("offset",(page-1)*size);
        var counts = sql.required("select (select count(*) " + visible + ") total, count(*) matched from (" + query + ") filtered",
                params,"Unable to count reports.");
        var items = sql.list(query+" order by "+order+" limit :limit offset :offset", params);
        boolean clinical = Set.of("doctor","surgeon","anesthetist","super_admin").contains(actor.role());
        return Map.of("patientId",patient,"items",items,"total",counts.get("total"),"matched",counts.get("matched"),
                "canRead",!"hospital_admin".equals(actor.role()),"canAssess",clinical,
                "canDoctorReview","doctor".equals(actor.role()) && (has(actor,"CONSULTATION_CREATE") || has(actor,"CONSULTATION_UPDATE")),
                "canGenerate",clinical && (has(actor,"CONSULTATION_CREATE") || has(actor,"CONSULTATION_UPDATE")),
                "canPrint",has(actor,"DOCUMENT_PRINT") && !"hospital_admin".equals(actor.role()),
                "canDownload",clinical || (has(actor,"DOCUMENT_DOWNLOAD") && !"hospital_admin".equals(actor.role())));
    }

    public CkdAssessmentReportService.StoredReport content(GovCarePrincipal actor, UUID id, Purpose purpose) throws IOException {
        AuditService.trackPdf(actor,null,id,"PDF_STORAGE_FAILED");
        var params = new HashMap<String,Object>();
        params.put("id",id);
        params.put("home",actor.hospitalId());
        params.put("network",access.canAccessNetwork(actor));
        String missing = "Generated report not found.";
        UUID patient = (UUID) sql.required("""
                select patient_id from generated_reports where id=:id and report_type='CKD_AI_PDF'
                    and (:network or hospital_id=:home) and status='ACTIVE'
                """,params,missing).get("patient_id");
        AuditService.trackPdf(actor,patient,id,"PDF_STORAGE_FAILED");
        var scoped = scope(actor,patient);
        if ("hospital_admin".equals(actor.role())) throw ApiException.forbidden("Clinical content requires clinical access.");
        params.put("patient", patient);
        params.put("hospital", scoped.hospitalId());
        var row = sql.required("""
                select g.file_name,g.storage_key,g.sha256_hash,d.file_size_bytes,d.id,
                       d.storage_key as document_key,d.sha256_checksum as document_hash
                """ + SOURCE + visibility(scoped,params) + """
                and g.id=:id
                """,params,missing);
        AuditService.trackPdf(scoped,patient,id,"PDF_STORAGE_FAILED");
        if (Set.of("nurse","patient","guardian").contains(actor.role())) {
            var doc = documents.requireDocument(scoped,patient,(UUID)row.get("id"));
            switch (purpose) {
                case PRINT -> documents.requirePrint(scoped,doc);
                case DOWNLOAD -> documents.requireDownload(scoped,doc);
                case PREVIEW -> documents.requireView(scoped,doc,"DOCUMENT_VIEWED");
            }
        } else if (purpose == Purpose.PRINT && !has(actor,"DOCUMENT_PRINT")) {
            throw ApiException.forbidden("Document print permission required.");
        }
        if (!Objects.equals(row.get("storage_key"),row.get("document_key"))
                || !Objects.equals(row.get("sha256_hash"),row.get("document_hash")))
            throw ApiException.conflict("Stored report verification failed.");
        var resource = storage.verifiedPdf((String)row.get("storage_key"),(String)row.get("sha256_hash"),
                ((Number)row.get("file_size_bytes")).longValue());
        String action = switch (purpose) {
            case PRINT -> "PDF_PRINT_REQUESTED";
            case PREVIEW -> "PDF_PREVIEWED";
            case DOWNLOAD -> "PDF_DOWNLOADED";
        };
        AuditService.clinical(sql,scoped,action,"generated_reports",id,patient,"{}");
        return new CkdAssessmentReportService.StoredReport(resource,(String)row.get("file_name"));
    }
}
