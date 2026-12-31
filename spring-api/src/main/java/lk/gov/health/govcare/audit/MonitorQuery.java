package lk.gov.health.govcare.audit;

import lk.gov.health.govcare.common.*;
import lk.gov.health.govcare.security.GovCarePrincipal;
import org.springframework.stereotype.Service;
import java.time.*;
import java.util.*;

@Service
public class MonitorQuery {
    private final SqlSupport sql;
    public MonitorQuery(SqlSupport sql) {this.sql=sql;}
    static final ZoneId ZONE=ZoneId.of("Asia/Colombo");
    static final Set<String> CENTRAL=Set.of("super_admin","hospital_admin","ict_admin","quality_officer");
    static boolean admin(GovCarePrincipal a) {return Set.of("super_admin","hospital_admin").contains(a.role());}
    static boolean login(GovCarePrincipal a) {return (admin(a)||a.role().equals("ict_admin")) && a.permissions().contains("LOGIN_ACTIVITY_VIEW");}
    static boolean central(GovCarePrincipal a) {return CENTRAL.contains(a.role()) && a.permissions().contains("AUDIT_VIEW");}
    static void authorize(GovCarePrincipal a,boolean personal) {
        if(!a.role().equals("super_admin") && a.hospitalId()==null) throw ApiException.forbidden("Hospital assignment required.");
        if(personal ? !a.permissions().contains("DASHBOARD_VIEW") || Set.of("patient","guardian").contains(a.role()) : !central(a))
            throw ApiException.forbidden("This monitoring view is restricted.");
    }

    static String workScope(GovCarePrincipal a) {
        if(central(a) && !a.role().equals("ict_admin")) return "true";
        List<String> scopes=new ArrayList<>();
        scopes.add("(t.kind='mortuary' and t.owner_role=:role and (t.owner_id=:me or (t.owner_id is null and (:role in ('records_officer','mortuary_officer') or t.department_id=:dept))))");
        scopes.add("(t.kind='assigned' and t.owner_id=:me and t.owner_role=:role and (t.department_id is null or t.department_id=:dept))");
        var p=a.permissions();
        if(p.contains("DOCUMENT_VIEW") && !a.role().equals("ict_admin"))
            scopes.add("(t.kind='ack' and t.department_id=:dept)");
        switch(a.role()) {
            case "doctor","surgeon","anesthetist" -> {
                if(p.contains("CONSULTATION_VIEW")) scopes.add("(t.kind='followup' and t.owner_id=:me)");
                var modules=Map.of("QUEUE_VIEW","queue","APPOINTMENT_VIEW","appointment","LAB_REQUEST_VIEW","lab",
                    "RADIOLOGY_REQUEST_VIEW","radiology","PRESCRIPTION_VIEW","rx","CONSULTATION_VIEW","consultation","ADMISSION_VIEW","ward","REPORT_VIEW","pdf");
                modules.forEach((perm,kind)->{if(p.contains(perm)) scopes.add("(t.kind='"+kind+"' and t.requester=:me)");});
            }
            case "ward_manager" -> {if(p.contains("ADMISSION_VIEW") && p.contains("WARD_VIEW"))
                scopes.add("(t.kind='ward' and t.department_id=:dept and (t.owner_id=:me or t.owner_id is null))");}
            case "pharmacist" -> {if(p.contains("PRESCRIPTION_VIEW")) scopes.add("(t.kind='rx' and t.owner_role='pharmacist')");}
            case "lab_manager","pathologist","lab_technician" -> {if(p.contains("LAB_REQUEST_VIEW")) scopes.add("t.kind='lab'");}
            case "radiologist","radiology_technician" -> {if(p.contains("RADIOLOGY_REQUEST_VIEW")) scopes.add("t.kind='radiology'");}
            case "opd_officer","receptionist" -> {
                if(p.contains("APPOINTMENT_VIEW")) scopes.add("t.kind='appointment'");
                if(p.contains("QUEUE_VIEW")) scopes.add("t.kind='queue'");
            }
            case "emergency_staff" -> {if(p.contains("QUEUE_VIEW") && p.contains("EMERGENCY_VIEW"))
                scopes.add("(t.kind='queue' and t.priority in ('critical','stat','urgent'))");}
        }
        return "("+String.join(" or ",scopes)+")";
    }

    private static String source(GovCarePrincipal a,String kind,boolean personal) {
        boolean network=a.role().equals("super_admin");
        boolean quality=a.role().equals("quality_officer");
        boolean tech=a.role().equals("ict_admin");
        boolean details=admin(a) && !personal;
        boolean identity=!quality && !personal;
        String scope=network?"true":"t.hospital_id=:hospital";
        if(kind.equals("tasks")) {
            return """
                select t.id,t.created_at,h.name hospital,d.name department,w.name ward,t.owner_role role,
                 %s staff,%s staff_id,t.owner_id=:me mine,(t.kind='ack' and t.department_id=:dept and :canAck) can_ack,t.workflow module,t.stage action,t.state status,
                 t.priority,t.updated_at,t.completed_at,t.due_at,t.escalate_at,coalesce(t.overdue,false) overdue,
                 coalesce(t.escalated,false) escalated,t.owner_id is null unassigned,t.kind,
                 case when t.state='completed' then 'No further action' else t.next_action end next_action,
                 floor(extract(epoch from coalesce(t.completed_at,now())-t.created_at)/60) elapsed_minutes,
                 case when t.escalated then 3 when t.overdue or t.state in ('failed','requires review') then 2 else 0 end risk
                from (select * from monitor_work union all select * from mortuary_work) t left join app_users u on u.id=t.owner_id and u.hospital_id=t.hospital_id
                left join hospitals h on h.id=t.hospital_id left join departments d on d.id=t.department_id
                left join wards w on w.id=t.ward_id where %s and %s
                """.formatted(quality?"null::text":"u.full_name",quality?"null::uuid":"t.owner_id",scope,workScope(a));
        }
        if(kind.equals("sessions")) {
            if(personal || !login(a)) throw ApiException.forbidden("Login activity permission required.");
            return """
                select t.id,t.login_time created_at,h.name hospital,t.department_name department,t.role::text role,
                case when t.role::text not in ('patient','guardian') then t.full_name end staff,t.user_id staff_id,
                t.session_id session,t.ip_address ip,t.device_browser device,t.logout_time,t.expires_at,t.last_activity_time,
                case when t.login_status='failed' then 'failed' when t.logout_status='active' and t.expires_at<=now() then 'timed_out'
                     when t.logout_status='active' and t.expires_at is null then 'unknown' else t.logout_status end status
                from login_activities t left join hospitals h on h.id=t.hospital_id where
                """+scope;
        }
        if(!Set.of("events","alerts","staff","timeline").contains(kind) || (personal && !kind.equals("events")))
            throw ApiException.badRequest("Unknown view.");
        if(personal) scope+=" and t.actor_id=:me and t.actor_role::text=:role";
        if(tech && !personal) scope+=" and (t.module in ('authentication','security','system','login-activities','audit-logs','settings','integration') or t.outcome<>'success' or t.risk>=2)";
        if(!login(a)) scope+=" and t.module not in ('authentication','login-activities')";
        if(kind.equals("alerts")) scope+=" and t.risk>=2";
        if(kind.equals("staff")) scope+=" and t.actor_id is not null and t.actor_role::text not in ('patient','guardian')";
        return """
            select t.id,t.created_at,h.name hospital,d.name department,w.name ward,t.actor_role::text role,
             t.actor_id=:me mine,t.module,t.action,t.outcome status,t.risk,t.reason,t.failure,
             case when t.risk>=2 then coalesce(r.state,'open') end review,%s
             %s
             %s
             t.entity_type
            from audit_logs t left join hospitals h on h.id=t.hospital_id left join departments d on d.id=t.department_id
            left join wards w on w.id=t.ward_id
            left join lateral (select state,assigned_to from audit_reviews where event_id=t.id order by id desc limit 1) r on true
            where %s
            """.formatted(identity?"t.staff_name staff,t.actor_id staff_id,t.employee_no,r.assigned_to,":"",
              identity && login(a)?"t.ip_address ip,t.device_info device,t.session_ref session,":"",
              details?"""
              t.entity_id record,t.related_id related,coalesce(t.patient_ref,case when t.entity_type='patients' then t.entity_id end) patient,
              t.encounter_ref encounter,t.correlation_id correlation,audit_safe(t.before_state) previous,audit_safe(t.after_state) updated,
              """:"",scope);
    }

    private static OffsetDateTime date(String value,boolean end) {
        try {return LocalDate.parse(value).plusDays(end?1:0).atStartOfDay(ZONE).toOffsetDateTime();}
        catch(Exception ex){throw ApiException.badRequest("Use YYYY-MM-DD dates.");}
    }
    private static int number(String value,int max) {
        try {int n=Integer.parseInt(value); if(n>=0 && n<=max) return n;}
        catch(NumberFormatException ignored){}
        throw ApiException.badRequest("Invalid page or size.");
    }
    record Query(String from,Map<String,Object> params) {}
    Query query(GovCarePrincipal a,Map<String,String> f,String kind,boolean personal) {
        authorize(a,personal);
        var p=new HashMap<String,Object>();
        p.put("canAck",a.permissions().contains("DOCUMENT_VIEW")); p.put("me",a.id()); p.put("role",a.role()); p.put("hospital",a.hospitalId()); p.put("dept",a.departmentId());
        var where=new ArrayList<String>();
        String src=source(a,kind,personal);
        boolean tasks=kind.equals("tasks"), sessions=kind.equals("sessions");
        if(f.containsKey("asOf")) {
            try {p.put("asOf",OffsetDateTime.parse(f.get("asOf")));where.add("created_at<=:asOf");}
            catch(DateTimeException ex){throw ApiException.badRequest("Invalid snapshot time.");}
        }
        String time=tasks && "completion".equals(f.get("time"))?"completed_at":"created_at";
        if(!f.getOrDefault("from","").isBlank()) {where.add(time+">=:start");p.put("start",date(f.get("from"),false));}
        if(!f.getOrDefault("to","").isBlank()) {where.add(time+"<:end");p.put("end",date(f.get("to"),true));}
        for(String key:List.of("after","before")) {
            if(!f.getOrDefault(key,"").isBlank()) {
                try {
                    p.put(key,LocalTime.parse(f.get(key)));
                    where.add("("+time+" at time zone 'Asia/Colombo')::time"+(key.equals("after")?">=":"<=")+":"+key);
                } catch(DateTimeException ex) {throw ApiException.badRequest("Invalid time.");}
            }
        }
        var searchable=new ArrayList<>(List.of("hospital","department","role","status"));
        if(!a.role().equals("quality_officer") && (!personal || tasks)) searchable.addAll(List.of("staff","staff_id"));
        if(!sessions) searchable.addAll(List.of("module","action","ward","risk"));
        if(!tasks && !personal && login(a)) searchable.addAll(List.of("ip","session"));
        if(!tasks && !sessions) {
            searchable.add("review");
            if(!personal && !a.role().equals("quality_officer")) searchable.add("employee_no");
            if(!personal && admin(a)) searchable.addAll(List.of("record","patient","encounter","correlation"));
        }
        for(String field:searchable) {
            String v=f.getOrDefault(field,"").strip();
            if(v.isEmpty()) continue;
            String key="s_"+field;
            if(field.equals("record")) {
                if(v.length()==36) {
                    where.add("(record=:recordRef or related=:recordRef)");
                    p.put("recordRef",sql.uuid(v,"record"));
                } else {
                    where.add("strpos(record::text,:prefix)>0");p.put("prefix",v);
                }
            } else if(v.equals("(Unknown)")) where.add(field+" is null");
            else if(Set.of("risk","status","review","staff_id","patient","session","record","encounter","correlation").contains(field)
                || "exact".equals(f.get("match"))) {
                where.add(field+"::text=:"+key);p.put(key,v);
            } else {
                where.add("strpos(lower("+field+"::text),lower(:"+key+"))>0");p.put(key,v);
            }
        }
        if(!f.getOrDefault("q","").isBlank()) {
            p.put("q",f.get("q").strip());
            where.add("strpos(lower(concat_ws(' ',id,"+String.join(",",searchable)+")),lower(:q))>0");
        }
        if(!sessions && "true".equals(f.get("mine"))) where.add("mine");
        if(!sessions && "true".equals(f.get("high"))) where.add("risk>=3");
        if(tasks) {
            switch(f.getOrDefault("bucket","")) {
                case "unassigned" -> where.add("unassigned and status<>'completed'");
                case "overdue" -> where.add("overdue");
                case "escalated" -> where.add("escalated");
                case "open" -> where.add("status<>'completed'");
                case "attention" -> where.add("risk>=2");
            }
        } else if(!sessions) {
            if("true".equals(f.get("open"))) where.add("risk>=2 and review<>'resolved'");
            if("true".equals(f.get("people"))) where.add("role not in ('patient','guardian')");
            switch(f.getOrDefault("category","")) {
                case "permissions" -> where.add("(action ~* 'role_changed|permission|password_reset' or reason like 'Sensitive account%')");
                case "exports" -> where.add("action ~* 'export|download|print'");
                case "documents" -> where.add("(module ilike '%document%' or action ~* 'export|download|print')");
                case "patients" -> where.add(admin(a)&&!personal?"(patient is not null or module='patients')":"module='patients'");
            }
        }
        if(f.containsKey("kind") && tasks) {where.add("kind=:taskKind");p.put("taskKind",f.get("kind"));}
        if(f.containsKey("hour")) {
            p.put("hour",number(f.get("hour"),23));
            where.add("extract(hour from created_at at time zone 'Asia/Colombo')=:hour");
        }
        if(f.containsKey("event")) {where.add("id=:event");p.put("event",sql.uuid(f.get("event"),"event"));}
        return new Query(" from ("+src+") visible "+(where.isEmpty()?"":" where "+String.join(" and ",where)),p);
    }

    Map<String,Object> list(GovCarePrincipal a,Map<String,String> f,boolean personal,boolean export) {
        String kind=f.getOrDefault("view","events");
        var effective=new HashMap<>(f);
        effective.putIfAbsent("asOf",OffsetDateTime.now(ZONE).toString());
        Query q=query(a,effective,kind,personal);
        int limit=export?5000:Math.max(1,number(f.getOrDefault("size","30"),100));
        int page=export?0:number(f.getOrDefault("page","0"),10000000);
        String sort=f.getOrDefault("sort","created_at");
        if(!Set.of("created_at","role","hospital","department","status","module","action","risk","due_at").contains(sort)
            || (kind.equals("sessions") && Set.of("module","action","risk").contains(sort)) ||
            (!kind.equals("tasks") && sort.equals("due_at"))) sort="created_at";
        String dir=f.getOrDefault("dir",kind.equals("timeline")?"asc":"desc").equals("asc")?" asc":" desc";
        if(export && "daily".equals(f.get("summary")) && kind.equals("events")) {
            var summary=sql.list("select (created_at at time zone 'Asia/Colombo')::date activity_date,hospital,department,role,status,count(*) events,count(*) filter(where risk>=2) flagged"
                +q.from+" group by 1,2,3,4,5 order by 1 desc,2,3 limit 5001",q.params);
            if(summary.size()>5000) throw ApiException.badRequest("Narrow the report filters.");
            return Map.of("items",summary);
        }
        var rows=sql.list("select *"+q.from+" order by "+sort+dir+" nulls last,id"+dir+(kind.equals("tasks")?",kind":"")+" limit "+(limit+1)+" offset "+page*limit,q.params);
        if(export && rows.size()>limit) throw ApiException.badRequest("More than 5,000 matches. Narrow the filters first.");
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("items",rows.subList(0,Math.min(limit,rows.size())));
        result.put("asOf",effective.get("asOf"));
        result.put("more",rows.size()>limit);
        result.put("canExport",!personal && a.permissions().contains("REPORT_DOWNLOAD"));
        result.put("canAssign",!personal && admin(a) && a.permissions().contains("USER_MANAGE"));
        result.put("canReview",!personal && (admin(a)||a.role().equals("ict_admin")));
        return result;
    }


    Map<String,Object> overview(GovCarePrincipal a,Map<String,String> filters) {
        var f=new HashMap<String,String>();
        for(String key:List.of("from","to","hospital","department","match")) if(filters.containsKey(key)) f.put(key,filters.get(key));
        var events=query(a,f,"events",false);
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("events",sql.required("""
            select count(*) total,count(*) filter(where status='denied') denied,count(*) filter(where status='failed') failed,
            count(*) filter(where risk>=3) high,count(*) filter(where risk>=2 and review<>'resolved') attention
            """+events.from,events.params,"No activity counts"));
        result.put("groups",sql.list("""
            select case when grouping(hospital)=0 then 'hospital' when grouping(role)=0 then 'role'
              when grouping(department)=0 then 'department' when grouping(status)=0 then 'status'
              when grouping(hr)=0 then 'hour' else 'incidents' end dimension,
              coalesce(hospital,department,role,status,hr::text,event_day::text,'(Unknown)') label,
              case when grouping(event_day)=0 then count(*) filter(where risk>=2) else count(*) end value
            from (select hospital,department,role,status,risk,
              extract(hour from created_at at time zone 'Asia/Colombo') hr,
              (created_at at time zone 'Asia/Colombo')::date event_day
            """+events.from+") x group by grouping sets ((hospital),(role),(department),(status),(hr),(event_day)) order by value desc",events.params));
        f.put("time","completion");
        Query completed=query(a,f,"tasks",false);
        result.put("completions",sql.list("select (completed_at at time zone 'Asia/Colombo')::date label,count(*) value"+completed.from+
            " group by 1 order by 1",completed.params));
        f.remove("from"); f.remove("to"); f.remove("time");
        Query tasks=query(a,f,"tasks",false);
        result.put("tasks",sql.required("""
            select count(*) filter(where status='pending') pending,count(*) filter(where overdue) overdue,
            count(*) filter(where risk>=2) attention
            """+tasks.from,tasks.params,"No task counts"));
        if(login(a)) {
            f.put("status","active");
            Query sessions=query(a,f,"sessions",false);
            result.put("sessions",sql.required("select count(*) sessions,count(distinct staff_id) users"+sessions.from,sessions.params,"No session counts"));
        }
        return result;
    }
}
