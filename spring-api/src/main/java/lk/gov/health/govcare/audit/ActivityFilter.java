package lk.gov.health.govcare.audit;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import lk.gov.health.govcare.security.GovCarePrincipal;
import org.slf4j.LoggerFactory;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;
import java.io.IOException;
import java.util.*;

@Component
@Order(-110) // Outside Spring Security and controller transactions, including their failures.
public class ActivityFilter extends OncePerRequestFilter {
    private final AuditService audit;
    public ActivityFilter(AuditService audit) { this.audit=audit; }

    @Override protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain)
            throws ServletException,IOException {
        if (!req.getRequestURI().startsWith(req.getContextPath()+"/api/") || req.getMethod().equals("OPTIONS")) {
            chain.doFilter(req,res);
            return;
        }
        req.setAttribute("audit.id",UUID.randomUUID());
        boolean returned=false;
        try {
            chain.doFilter(req,res);
            returned=true;
        } finally {
            try { finish(req,returned?res.getStatus():500); }
            catch(RuntimeException ex) {
                LoggerFactory.getLogger(ActivityFilter.class).error("Audit persistence failed for request {}",req.getAttribute("audit.id"));
            }
        }
    }

    private void finish(HttpServletRequest req,int status) {
        if(req.getAttribute("audit.login")!=null || (status<400 && req.getAttribute("audit.written")!=null)) return;
        var actor=(GovCarePrincipal)req.getAttribute("audit.actor");
        if (status >= 400 && req.getAttribute("audit.pdf") instanceof AuditService.PdfOperation pdf) {
            boolean denied = status == 401 || status == 403 || (status == 404 && pdf.patient() == null);
            audit.write(req, pdf.actor(), "ai_cdss", denied ? "PDF_ACCESS_DENIED" : pdf.failure(),
                    "generated_reports", pdf.report(), null, null, denied ? "denied" : "failed", "HTTP " + status);
            return;
        }
        if(status>=400 && req.getRequestURI().startsWith(req.getContextPath()+"/api/mortuary")) {
            boolean denied=status==401 || status==403 || status==404;
            boolean release=Boolean.TRUE.equals(req.getAttribute("mortuary.release"));
            audit.write(req,actor,"mortuary",release?"RELEASE_DENIED":denied?"UNAUTHORIZED_ACCESS_ATTEMPT":"MORTUARY_ACTION_FAILED",
                    "mortuary_cases",(UUID)req.getAttribute("mortuary.case"),null,null,denied?"denied":"failed","HTTP "+status);
            return;
        }
        String pattern=Objects.toString(req.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE),"/api/security");
        String route=pattern.replaceFirst("^/api/","").replaceAll("\\{[^}]+}","").replaceAll("/+","/").replaceAll("/$","");
        String module=route.split("/")[0];
        String action=switch(req.getMethod()) {
            case "GET" -> "view";
            case "POST" -> "create";
            case "PUT","PATCH" -> "update";
            case "DELETE" -> "delete";
            default -> "request";
        };
        if(route.contains("/")) action+="_"+route.substring(route.indexOf('/')+1).replace('/','_');
        String type=switch(module) {
            case "doctor-queue","queue" -> "opd_queue";
            case "laboratory" -> route.contains("orders")?"lab_requests":"lab_results";
            case "radiology" -> route.contains("orders")?"radiology_requests":"radiology_reports";
            case "pharmacy" -> route.contains("prescriptions")?"prescriptions":"pharmacy_stock";
            default -> module.replace('-','_');
        };
        UUID id=null;
        if(!route.contains("self-registration") && req.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) instanceof Map<?,?> vars) {
            for(String key:List.of("id","patientId","patientUuid","orderId","documentId","reportId","admissionId","visitId","uuid")) {
                try {
                    id=UUID.fromString(Objects.toString(vars.get(key),""));
                    if(key.startsWith("patient") || pattern.contains("/patient/{")) type="patients";
                    if(key.equals("visitId") || pattern.contains("/visit/{")) type="visits";
                    break;
                } catch(IllegalArgumentException ignored) {}
            }
        }
        boolean denied=status==401 || status==403;
        audit.write(req,actor,module,denied?"access_denied":action,type,status>=400?null:id,null,null,
            denied?"denied":status>=400?"failed":"success",status>=400?"HTTP "+status+" · "+action:null);
    }
}
