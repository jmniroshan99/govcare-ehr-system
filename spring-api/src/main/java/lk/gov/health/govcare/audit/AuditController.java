package lk.gov.health.govcare.audit;

import lk.gov.health.govcare.common.*;
import lk.gov.health.govcare.security.*;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.time.OffsetDateTime;
import java.util.*;

@RestController
@RequestMapping("/api/audit-logs")
public class AuditController {
    private final SqlSupport sql;
    private final CurrentUser current;
    private final AuditService audit;
    private final MonitorQuery monitor;

    public AuditController(SqlSupport sql, CurrentUser current, AuditService audit, MonitorQuery monitor) {
        this.sql=sql; this.current=current; this.audit=audit; this.monitor=monitor;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('AUDIT_VIEW')")
    public Map<String,Object> list(@RequestParam Map<String,String> filters) {
        return monitor.list(current.get(),filters,false,false);
    }
    @GetMapping("/overview")
    @PreAuthorize("hasAuthority('AUDIT_VIEW')")
    public Map<String,Object> overview(@RequestParam Map<String,String> filters) {
        return monitor.overview(current.get(),filters);
    }
    @GetMapping("/mine")
    @PreAuthorize("hasAuthority('DASHBOARD_VIEW')")
    public Map<String,Object> personal(@RequestParam Map<String,String> filters) {
        return monitor.list(current.get(),filters,true,false);
    }

    @GetMapping("/export")
    @PreAuthorize("hasAuthority('AUDIT_VIEW') and hasAuthority('REPORT_DOWNLOAD')")
    @SuppressWarnings("unchecked")
    public ResponseEntity<byte[]> export(@RequestParam Map<String,String> filters) throws java.io.IOException {
        var a=current.get();
        var result=monitor.list(a,filters,false,true);
        var file=AuditReport.create(a,filters,(List<Map<String,Object>>)result.get("items"));
        audit.record(a,"audit-logs","export_"+filters.getOrDefault("view","events")+"_"+filters.get("format"),"report",null,null,null);
        return file;
    }

    @PostMapping
    public ResponseEntity<Map<String,Object>> create(@RequestBody Map<String,Object> input) {
        String action=Objects.toString(input.get("action"),"");
        if(action.isBlank() || Objects.toString(input.get("module"),"").isBlank()) throw ApiException.badRequest("Module and action required.");
        audit.record(current.get(),"client_telemetry",switch(action) {
            case "print" -> "CLIENT_PRINT";
            case "export" -> "CLIENT_EXPORT";
            default -> "CLIENT_EVENT";
        },"client_event",null,null,null);
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("ok",true));
    }

    private Map<String,Object> incident(UUID id) {
        var a=current.get();
        if(!MonitorQuery.admin(a) && !a.role().equals("ict_admin")) throw ApiException.forbidden("Reviewer required.");
        var q=monitor.query(a,Map.of("event",id.toString()),"alerts",false);
        return sql.required("select *"+q.from(),q.params(),"Incident unavailable.");
    }
    @GetMapping("/alerts/{id}")
    public Map<String,Object> history(@PathVariable UUID id) {
        var event=incident(id);
        var a=current.get();
        var q=monitor.query(a,Map.of(),"events",false);
        var p=q.params();
        p.put("id",id);
        var evidence=sql.list("""
            select id,created_at,module,action,status from (select *
            """+q.from()+"""
            ) e join lateral (select created_at stamp,actor_id who,ip_address origin,hospital_id scope from audit_logs where id=:id) x on true
            where created_at between x.stamp-make_interval(mins=>(select window_minutes from audit_policy)) and x.stamp
            and (staff_id=x.who or (x.who is null and staff_id is null and id=:id))
            and exists(select 1 from audit_logs z where z.id=e.id and z.hospital_id is not distinct from x.scope)
            order by created_at desc limit 25
            """,p);
        return Map.of("event",event,"evidence",evidence,"history",sql.list("""
            select state,reviewer,assigned_to,created_at from audit_reviews where event_id=:id order by id desc
            """,Map.of("id",id)));
    }

    public record Review(String state,UUID assignee){}
    @PostMapping("/alerts/{id}")
    @Transactional
    public Map<String,Object> review(@PathVariable UUID id,@RequestBody Review body) {
        var event=incident(id);
        if(body.state()==null || !Set.of("acknowledged","assigned","investigating","escalated","resolved").contains(body.state()))
            throw ApiException.badRequest("Invalid review action.");
        UUID owner=(UUID)event.get("assigned_to");
        if("assigned".equals(body.state())) {
            if(body.assignee()==null) throw ApiException.badRequest("Select a reviewer.");
            owner=body.assignee();
            sql.required("""
                select u.id from app_users u join audit_logs e on e.id=:event
                where u.id=:owner and u.status='active' and (u.role='super_admin' or
                 (u.role in ('hospital_admin','ict_admin') and u.hospital_id=e.hospital_id))
                and exists(select 1 from role_permissions rp join permissions p on p.id=rp.permission_id
                 where rp.role_id=u.role_id and p.code='AUDIT_VIEW')
                """,Map.of("event",id,"owner",owner),"Eligible reviewer unavailable.");
        }
        var p=new HashMap<String,Object>();
        p.put("owner",owner);p.put("id",id);p.put("state",body.state());p.put("me",current.get().id());
        sql.update("insert into audit_reviews(event_id,reviewer,assigned_to,state) values(:id,:me,:owner,:state)",p);
        audit.record(current.get(),"audit-logs","review_"+body.state(),"incident",id,null,null);
        return Map.of("ok",true);
    }

    @GetMapping("/assignees")
    @PreAuthorize("hasAuthority('USER_MANAGE') and hasAuthority('AUDIT_VIEW')")
    public Map<String,Object> assignees(@RequestParam String q) {
        var a=current.get();
        if(!MonitorQuery.admin(a)) throw ApiException.forbidden("Administrator required.");
        MonitorQuery.authorize(a,false);
        var p=new HashMap<String,Object>();
        p.put("q",q);p.put("h",a.hospitalId());p.put("network",a.role().equals("super_admin"));
        return Map.of("items",sql.list("""
            select u.id,u.full_name staff,u.employee_no,u.role::text role,h.name hospital from app_users u
            join hospitals h on h.id=u.hospital_id where u.status='active' and u.role not in ('patient','guardian')
            and (:network or u.hospital_id=:h)
            and strpos(lower(concat_ws(' ',u.full_name,u.employee_no,u.id,h.name)),lower(:q))>0
            order by u.full_name limit 20
            """,p));
    }

    public record Assignment(UUID assignee,String workflow,String priority,OffsetDateTime due,UUID ward){}
    @PostMapping("/tasks")
    @PreAuthorize("hasAuthority('USER_MANAGE') and hasAuthority('AUDIT_VIEW')")
    @Transactional
    public Map<String,Object> assign(@RequestBody Assignment body) {
        var a=current.get();
        if(!MonitorQuery.admin(a)) throw ApiException.forbidden("Administrator required.");
        if(body.assignee()==null || body.workflow()==null || !Set.of("nursing care","document acknowledgement","follow up","discharge","stock review","administration","technical review").contains(body.workflow())
            || body.priority()==null || !Set.of("routine","urgent","stat","critical").contains(body.priority()))
            throw ApiException.badRequest("Check assignment fields.");
        var p=new HashMap<String,Object>();
        p.put("owner",body.assignee());p.put("creator",a.id());p.put("h",a.hospitalId());p.put("network",a.role().equals("super_admin"));
        p.put("workflow",body.workflow());p.put("priority",body.priority());p.put("due",body.due());p.put("ward",body.ward());
        var task=sql.required("""
            insert into monitor_assignments(hospital_id,department_id,ward_id,assignee,assigned_role,workflow,priority,created_by,due_at)
            select u.hospital_id,u.department_id,cast(:ward as uuid),u.id,u.role,:workflow,cast(:priority as priority_level),:creator,:due
            from app_users u where u.id=:owner and u.status='active' and u.role not in ('guardian','patient')
            and u.hospital_id is not null and (:network or u.hospital_id=:h)
            and (cast(:ward as uuid) is null or exists(select 1 from wards where id=:ward and hospital_id=u.hospital_id and department_id=u.department_id))
            returning id
            """,p,"Assigned staff or ward unavailable.");
        audit.record(a,"tasks","task_assigned","monitor_assignments",(UUID)task.get("id"),null,null);
        return task;
    }
    @PatchMapping("/tasks/{id}")
    @Transactional
    public Map<String,Object> update(@PathVariable UUID id,@RequestBody Map<String,String> body) {
        var a=current.get();
        MonitorQuery.authorize(a,true);
        String state=body.getOrDefault("state","");
        if(!Set.of("in progress","completed","failed","requires review","escalated").contains(state))
            throw ApiException.badRequest("Invalid task status.");
        var p=new HashMap<String,Object>();
        p.put("state",state);p.put("id",id);p.put("me",a.id());p.put("role",a.role());p.put("h",a.hospitalId());p.put("dept",a.departmentId());
        String kind=body.getOrDefault("kind","assigned");
        if(Set.of("ack","followup").contains(kind)) {
            if(!state.equals("completed") || !a.permissions().contains(kind.equals("ack")?"DOCUMENT_VIEW":"CONSULTATION_VIEW"))
                throw ApiException.forbidden("Confirmation unavailable.");
            p.put("kind",kind);
            int inserted=sql.update("""
                insert into monitor_confirmations(source_id,kind,hospital_id,source_time,confirmed_by)
                select id,kind,hospital_id,created_at,:me from monitor_work
                where id=:id and kind=:kind and hospital_id=:h and completed_at is null
                and ((kind='ack' and department_id=:dept) or (kind='followup' and owner_id=:me))
                on conflict do nothing
                """,p);
            if(inserted!=1) throw ApiException.conflict("Confirmation unavailable or already recorded.");
            audit.record(a,"tasks",kind+"_confirmed",kind.equals("ack")?"document_department_access":"consultations",id,null,null);
            return Map.of("ok",true);
        }
        int changed=sql.update("""
            update monitor_assignments set state=:state,updated_at=now(),completed_at=case when :state='completed' then now() end
            where id=:id and assignee=:me and assigned_role::text=:role and hospital_id=:h
            and (department_id is null or department_id=:dept) and state<>'completed' and state<>:state
            """,p);
        if(changed!=1) throw ApiException.conflict("Task unavailable or already updated.");
        audit.record(a,"tasks","task_"+state.replace(' ','_'),"monitor_assignments",id,null,Map.of("status",state));
        return Map.of("ok",true);
    }
}
