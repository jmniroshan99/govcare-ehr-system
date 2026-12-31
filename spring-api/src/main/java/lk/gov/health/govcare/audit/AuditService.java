package lk.gov.health.govcare.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import lk.gov.health.govcare.security.GovCarePrincipal;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.*;

@Service
public class AuditService {
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final HttpServletRequest request;
    public AuditService(NamedParameterJdbcTemplate jdbc,ObjectMapper mapper,HttpServletRequest request) {
        this.jdbc=jdbc;
        this.mapper=mapper;
        this.request=request;
    }

    public void record(GovCarePrincipal actor,String module,String action,String type,UUID id,Object before,Object after) {
        if (Set.of("offline_queue","integration").contains(module)) {
            action = module.equals("integration") ? "CLIENT_SYNC" : "CLIENT_OFFLINE_ACTION";
            type = "client_event";
            module = "client_telemetry";
            after = null;
        }
        write(request,actor,module,action,type,id,before,after,"success",null);
    }

    // The outer filter persists failures only after the clinical transaction has rolled back.
    record PdfOperation(GovCarePrincipal actor, UUID patient, UUID report, String failure) {}

    public static void trackPdf(GovCarePrincipal actor, UUID patient, UUID report, String failure) {
        var attrs = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        if (attrs instanceof org.springframework.web.context.request.ServletRequestAttributes servlet)
            servlet.getRequest().setAttribute("audit.pdf", new PdfOperation(actor, patient, report, failure));
    }

    public void denied(GovCarePrincipal actor,String path) {
        // The outer filter records the denied request after transaction rollback.
        request.setAttribute("audit.denied", true);
    }

    void write(HttpServletRequest req,GovCarePrincipal actor,String module,String action,String type,UUID id,
               Object before,Object after,String outcome,String failure) {
        Map<String,Object> p=new HashMap<>();
        p.put("hospital",actor==null?null:actor.hospitalId());
        p.put("actor",actor==null?null:actor.id());
        p.put("role",actor==null?null:actor.role());
        p.put("module",module);
        p.put("action",action);
        p.put("type",type);
        p.put("id",id);
        p.put("before",safe(before));
        p.put("after",safe(after));
        p.put("ip",req==null?null:req.getRemoteAddr());
        p.put("device",req==null?null:Objects.toString(req.getHeader("User-Agent"),"").replaceAll("[\\p{Cntrl}]",""));
        p.put("session",req==null?null:req.getAttribute("audit.session"));
        p.put("correlation",req==null?null:req.getAttribute("audit.id"));
        p.put("outcome",outcome);
        p.put("failure",failure);
        p.put("patient",req!=null && req.getAttribute("audit.pdf") instanceof PdfOperation pdf
                && "generated_reports".equals(type) ? pdf.patient() : null);
        jdbc.update("""
            insert into audit_logs(hospital_id,actor_id,actor_role,module,action,entity_type,entity_id,before_state,after_state,
                ip_address,device_info,session_ref,correlation_id,outcome,failure,patient_ref)
            values(:hospital,:actor,cast(:role as user_role),:module,:action,:type,:id,cast(:before as jsonb),cast(:after as jsonb),
                :ip,left(:device,240),:session,coalesce(:correlation,gen_random_uuid()),:outcome,:failure,:patient)
            """,p);
        if(req!=null) req.setAttribute("audit.written",true);
    }

    // Projection services participate in their caller's transaction, including non-HTTP imports.
    public static void clinical(lk.gov.health.govcare.common.SqlSupport sql, GovCarePrincipal actor, String action,
                                String type, UUID id, UUID patient, String details) {
        var p=new HashMap<String,Object>();
        p.put("h",actor.hospitalId());p.put("actor",actor.id());p.put("role",actor.role());
        p.put("action",action);p.put("type",type);p.put("id",id);p.put("patient",patient);p.put("details",details);
        var attrs=org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        var req=attrs instanceof org.springframework.web.context.request.ServletRequestAttributes servlet?servlet.getRequest():null;
        p.put("ip",req==null?null:req.getRemoteAddr());
        p.put("device",req==null?null:req.getHeader("User-Agent"));
        p.put("session",req==null?null:req.getAttribute("audit.session"));
        p.put("cid",req==null?null:req.getAttribute("audit.id"));
        sql.update("""
            insert into audit_logs(hospital_id,actor_id,actor_role,module,action,entity_type,entity_id,patient_ref,after_state,
            ip_address,device_info,session_ref,correlation_id)
            values(:h,:actor,cast(:role as user_role),'ai_cdss',:action,:type,:id,:patient,cast(:details as jsonb),
            :ip,left(:device,240),:session,coalesce(:cid,gen_random_uuid()))
            """,p);
        if(req!=null) req.setAttribute("audit.written",true);
    }

    private String safe(Object input) {
        var output=mapper.createObjectNode();
        if(input instanceof Map<?,?> values) {
            for(String field:List.of("status","role","workflow_status","workflowStatus","priority","queue_status",
                    "pharmacy_status","departmentId","wardId","hospitalId","bedId","release_status","document_status","active","mfaEnabled")) {
                Object value=values.get(field);
                if(value!=null && value.toString().matches("[A-Za-z0-9_-]{1,48}")) output.put(field,value.toString());
            }
        }
        return output.toString();
    }
}
