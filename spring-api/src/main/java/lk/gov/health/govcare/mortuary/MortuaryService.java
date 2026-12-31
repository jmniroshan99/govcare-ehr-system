package lk.gov.health.govcare.mortuary;

import lk.gov.health.govcare.audit.AuditService;
import lk.gov.health.govcare.common.*;
import lk.gov.health.govcare.security.GovCarePrincipal;
import lk.gov.health.govcare.ward.WardWorkflowSupport;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.io.IOException;
import java.time.*;
import java.util.*;

import static lk.gov.health.govcare.common.ApiException.*;

@Service
public class MortuaryService {
    private final SqlSupport sql;
    private final JsonSupport json;
    private final WardWorkflowSupport ward;
    private final AuditService audit;
    private final MortuaryFiles files;
    private static final Set<String> DOCTORS=Set.of("doctor","surgeon","anesthetist");
    private static final Set<String> WARD=Set.of("nurse","emergency_staff","ward_manager");
    private static final Set<String> MONITORS=Set.of("super_admin","hospital_admin","quality_officer");
    private static final ZoneId ZONE=ZoneId.of("Asia/Colombo");

    public MortuaryService(SqlSupport sql,JsonSupport json,WardWorkflowSupport ward,AuditService audit,MortuaryFiles files) {
        this.sql=sql; this.json=json; this.ward=ward; this.audit=audit; this.files=files;
    }

    private static void check(boolean ok,String message) {
        if(!ok) throw conflict(message);
    }
    private static void allow(boolean ok) {
        if(!ok) throw forbidden("This action is outside your assigned mortuary duties.");
    }
    private static boolean has(GovCarePrincipal a,String permission) {
        return a.permissions().contains(permission) || a.permissions().contains("*");
    }
    private static String need(Map<String,String> input,String key) {
        String value=input.getOrDefault(key,"").trim();
        if(value.isEmpty())throw badRequest("Required field missing ("+key+").");
        return value;
    }
    private static UUID id(Map<String,String> input,String key) {
        try{return UUID.fromString(need(input,key));}
        catch(IllegalArgumentException e){throw badRequest("Invalid record reference.");}
    }
    private static int number(Map<String,String> input,String key) {
        try {int n=Integer.parseInt(need(input,key)); if(n>=0 && n<=1000000)return n;}
        catch(NumberFormatException ignored){}
        throw badRequest("Invalid "+key+".");
    }
    private static Instant time(Map<String,String> input,String key) {
        try {
            Instant t=LocalDateTime.parse(need(input,key)).atZone(ZONE).toInstant();
            check(!t.isAfter(Instant.now()),"An event cannot be recorded in the future.");
            return t;
        }catch(DateTimeException e){throw badRequest("Invalid "+key+".");}
    }
    private static void require(Map<String,String> input,String keys) {
        for(String k:keys.split(" "))need(input,k);
    }
    private static void yes(Map<String,String> input,String name) {
        check("true".equals(input.get(name)),"Confirm "+name+" to continue.");
    }

    private Map<String,Object> parameters(GovCarePrincipal a) {
        allow(a.active() && !a.mustChangePassword() && (a.hospitalId()!=null || a.role().equals("super_admin")));
        allow(switch(a.role()){
            case "super_admin","hospital_admin","mortuary_officer" -> has(a,"DASHBOARD_VIEW");
            case "nurse","emergency_staff","doctor","surgeon","anesthetist" -> has(a,"PATIENT_VIEW_CLINICAL");
            case "ward_manager" -> has(a,"WARD_VIEW");
            case "pathologist" -> has(a,"DOCUMENT_VIEW_CLINICAL");
            case "records_officer" -> has(a,"DOCUMENT_VIEW");
            case "quality_officer" -> has(a,"AUDIT_VIEW");
            default -> false;
        });
        var p=new HashMap<String,Object>();
        p.put("hospital",a.hospitalId());p.put("dept",a.departmentId());p.put("actor",a.id());p.put("role",a.role());
        return p;
    }

    private String scope(GovCarePrincipal a) {
        if(a.role().equals("super_admin"))return " true ";
        String h=" c.hospital_id=:hospital ";
        if(a.role().equals("emergency_staff"))return h+" and (c.reported_by=:actor or c.holder=:actor) ";
        if(WARD.contains(a.role()))return h+" and (c.department_id=:dept or c.reported_by=:actor or c.holder=:actor) ";
        if(DOCTORS.contains(a.role()))return h+" and (c.clinician_id=:actor or c.reported_by=:actor or c.confirmed_by=:actor or c.data->>'reviewer'=cast(:actor as text) or c.data->>'legalOfficer'=cast(:actor as text)) ";
        if(a.role().equals("pathologist"))return h+" and c.data->>'legalOfficer'=cast(:actor as text) ";
        return h;
    }

    private static final String JOINS="""
         from mortuary_cases c join hospitals h on h.id=c.hospital_id
         left join patients p on p.id=c.patient_id and p.hospital_id=c.hospital_id
         left join admissions a on a.id=c.admission_id
         left join wards w on w.id=c.ward_id left join beds b on b.id=c.bed_id
         left join ward_rooms r on r.id=b.room_id left join departments dep on dep.id=c.department_id
         left join app_users doc on doc.id=c.clinician_id left join app_users consultant on consultant.id=a.consultant_id
         left join mortuary_slots s on s.case_id=c.id
         left join mortuary_policy policy on policy.hospital_id=c.hospital_id and policy.valid_until>=(now() at time zone 'Asia/Colombo')::date
         where
         """;
    private static final String SUMMARY="""
         c.id,c.case_no,c.reported_at,c.clinical,c.custody,c.release,c.closed_at,c.legal_hold,c.version,c.received_at,
         c.hospital_id,h.name hospital,w.name ward,b.bed_code,c.bed_id,c.admission_id,a.admission_no,c.source,
         c.dispatched_at,c.bed_ready_at,c.released_at,doc.full_name clinician,c.data->>'documents' documentation,
         c.data->>'unclaimed' unclaimed,s.location,s.status slot_status,s.updated_at stored_at,
         exists(select 1 from mortuary_tasks t where t.case_id=c.id and t.completed_at is null and t.due_at<now()) overdue
         """;


    private boolean monitor(GovCarePrincipal a){
        return MONITORS.contains(a.role()) || a.role().equals("ward_manager");
    }

    public Map<String,Object> badge(GovCarePrincipal a){
        var p=parameters(a);
        return sql.required("""
            select count(*) pending from mortuary_tasks t join mortuary_cases c on c.id=t.case_id
            where t.completed_at is null and
            """+whereForTasks(a)+(MONITORS.contains(a.role())?"":" and (t.owner_id=:actor or (t.owner_id is null and t.owner_role=:role))"),p,"Task count unavailable.");
    }

    private String filtered(GovCarePrincipal a,Map<String,String> f,Map<String,Object> p){
        boolean monitor=monitor(a)||a.role().equals("emergency_staff");
        String where=scope(a);
        String q=f.getOrDefault("q","").trim();
        if(!q.isBlank()){
            p.put("q",q);
            where+=" and (strpos(lower(c.case_no),lower(:q))>0 or c.id::text=:q"
                    +(monitor?"":" or p.patient_no=:q or replace(c.tag::text,'-','')=replace(lower(:q),'-','') or c.source_ref=:q")+") ";
        }
        for(String key:List.of("ward","hospital","department","location","officer")){
            String val=f.getOrDefault(key,"").trim();
            if(!val.isBlank()){
                p.put("find_"+key,val);
                String col=switch(key){case "department"->"dep.name";case "location"->"s.location";case "ward"->"w.name";case "hospital"->"h.name";default->"concat(doc.full_name,' ',(select full_name from app_users where id=c.holder))";};
                where+=" and strpos(lower("+col+"),lower(:find_"+key+"))>0 ";
            }
        }
        for(String key:List.of("from","to"))if(!f.getOrDefault(key,"").isBlank()){
            try{p.put(key,LocalDate.parse(f.get(key)));}catch(DateTimeException e){throw badRequest("Invalid register date.");}
            where+=" and (c.reported_at at time zone 'Asia/Colombo')::date "+(key.equals("from")?">=":"<=")+":"+key;
        }
        if(!f.getOrDefault("facility","").isBlank()){
            p.put("facility",id(f,"facility"));where+=" and c.hospital_id=:facility ";
        }
        if(p.containsKey("from") && p.containsKey("to") && ((LocalDate)p.get("from")).isAfter((LocalDate)p.get("to")))
            throw badRequest("Check the date range.");
        return where;
    }

    public Map<String,Object> register(GovCarePrincipal a,Map<String,String> f) {
        var p=parameters(a);
        boolean monitor=monitor(a);
        String where=filtered(a,f,p);
        var conditions=new LinkedHashMap<String,String>();
        conditions.put("Active","clinical<>'CORRECTED' and closed_at is null");
        conditions.put("Reported today","(reported_at at time zone 'Asia/Colombo')::date=(now() at time zone 'Asia/Colombo')::date");
        conditions.put("Confirmation","clinical='REPORTED'");
        conditions.put("Awaiting transfer","clinical='CONFIRMED' and custody='WARD'");
        conditions.put("In transit","custody='TRANSIT'");
        conditions.put("Transferred","dispatched_at is not null");
        conditions.put("Received","custody='RECEIVED'");
        conditions.put("Post-mortem","examination_pending and closed_at is null");
        conditions.put("Recipient","clinical='CONFIRMED' and not verified and closed_at is null");
        conditions.put("Property","property_pending");
        conditions.put("Released","release='RELEASED'");
        conditions.put("Stored","custody='STORED'");
        conditions.put("Legal hold","legal_hold and closed_at is null");
        conditions.put("Documents","clinical='CONFIRMED' and not reviewed and closed_at is null");
        conditions.put("Ready for review","custody='STORED' and reviewed and verified and not blocked and not legal_hold and release='PENDING'");
        conditions.put("Awaiting collection","release='APPROVED'");
        conditions.put("Released today","(released_at at time zone 'Asia/Colombo')::date=(now() at time zone 'Asia/Colombo')::date");
        conditions.put("Unclaimed","unclaimed='true' and closed_at is null");
        conditions.put("Overdue","overdue");
        conditions.put("Bed cleaning","bed_id is not null and dispatched_at is not null and bed_ready_at is null");
        conditions.put("Bed ready","bed_ready_at is not null");
        conditions.put("Closed","closed_at is not null");
        var counts=new StringJoiner(",");
        conditions.forEach((label,test)->counts.add("count(*) filter(where "+test+") as \""+label+"\""));
        String base="select "+SUMMARY+"""
            ,dep.name department,c.death_at,(select full_name from app_users where id=c.holder) custodian,
            c.data->>'postmortem'='REQUIRED' and c.data->>'postmortemRecord' is null examination_pending,
            c.data->>'recipient' is not null verified,
            coalesce(c.data->>'documents'=md5(to_jsonb(policy)::text) and policy.reference is not null,false) reviewed,
            c.data->>'correction' is not null or c.data->>'mismatch' is not null blocked,
            exists(select 1 from mortuary_property x where x.case_id=c.id and (x.collected<x.quantity or x.missing)) property_pending,
            (select workflow from mortuary_tasks mt where mt.case_id=c.id and mt.completed_at is null
             order by (mt.owner_id=:actor or (mt.owner_id is null and mt.owner_role=:role)) desc nulls last,
             mt.due_at nulls last,mt.created_at limit 1) next_task
            """+(monitor||a.role().equals("emergency_staff")?"":",p.full_name,p.patient_no ")+JOINS+where;
        var totals=sql.required("select count(*) as \"All\","+counts+" from ("+base+") z",p,"Unable to count cases.");
        String filter=f.getOrDefault("status","All");
        p.put("offset",f.containsKey("page") ? 20*number(f,"page"):0);
        var result=new LinkedHashMap<String,Object>();
        result.put("metrics",totals);
        result.put("facilities",sql.list("select id,name from hospitals "+(a.role().equals("super_admin")?"":"where id=:hospital ")+"order by name",p));
        result.put("options",sql.list("select distinct c.hospital_id,dep.name department,w.name ward "+JOINS+scope(a)
            +(p.containsKey("facility")?" and c.hospital_id=:facility":"")+" order by 1,2",p));
        result.put("items",sql.list("select * from ("+base+") z where "+conditions.getOrDefault(filter,"true")+" order by reported_at desc,id limit 20 offset :offset",p));
        if("tasks".equals(f.get("tab"))||!f.containsKey("tab"))tasksPage(a,f,p,where,result);
        if("reports".equals(f.get("tab"))){
            result.put("analytics",analytics(a,f));
            audit.record(a,"mortuary","ANALYTICS_VIEWED","mortuary_report",null,null,null);
        }
        if("settings".equals(f.get("tab")))settings(a,p,result);
        boolean overview="overview".equals(f.get("tab"));
        if(overview){
            // Preview queues are scoped independently of the register page number.
            var preview=new HashMap<>(p);
            preview.put("offset",0);
            var attention=new HashMap<String,Object>();
            tasksPage(a,Map.of("queue","attention","tab","overview"),preview,where,attention);
            result.put("alerts",attention.get("tasks"));
            tasksPage(a,Map.of("queue",MONITORS.contains(a.role())?"open":"assigned","tab","overview"),preview,where,result);
            result.put("taskCounts",sql.required("""
                 select count(*) filter(where t.overdue) overdue,count(*) pending from mortuary_work t
                 join mortuary_tasks mt on mt.id=t.id join (select c.*
                 """+JOINS+where+") c on c.id=mt.case_id where t.completed_at is null and "+whereForTasks(a),preview,"Tasks unavailable."));
        }
        if(overview || "history".equals(f.get("tab"))) {
            result.put("history",sql.list("""
                select e.id,e.case_id,e.created_at,e.actor_role,e.action,c.case_no,u.full_name staff,
                coalesce(e.details->>'event',e.action) event,count(*) over() total
                from mortuary_events e join app_users u on u.id=e.actor join
                (select c.id,c.case_no
                """+JOINS+where+") c on c.id=e.case_id order by e.created_at desc,e.id "+(overview?"limit 4":"limit 20 offset :offset"),p));
            if(!overview)audit.record(a,"mortuary","HISTORY_VIEWED","mortuary_events",null,null,null);
        }
        if(a.role().equals("mortuary_officer") || MONITORS.contains(a.role())) {
            result.put("slots",sql.list("""
                select s.id,s.location,s.restricted,s.status,s.version,s.updated_at,h.name hospital,s.hospital_id,s.case_id,c.case_no
                from mortuary_slots s join hospitals h on h.id=s.hospital_id left join mortuary_cases c on c.id=s.case_id
                """+(a.role().equals("super_admin")?" where true ":" where s.hospital_id=:hospital ")+(p.containsKey("facility")?" and s.hospital_id=:facility ":"")+" order by h.name,s.location",p));
        }
        result.put("canExport",canReportView(a)&&has(a,"REPORT_DOWNLOAD"));
        result.put("canReport",DOCTORS.contains(a.role()) || Set.of("nurse","emergency_staff").contains(a.role()));
        result.put("canManage",a.role().equals("mortuary_officer"));
        result.put("monitor",monitor);
        result.put("canExternal",!monitor && sql.one("""
            select hospital_id from mortuary_policy where hospital_id=:hospital and allow_external
            and valid_until>=(now() at time zone 'Asia/Colombo')::date
            """,p).isPresent());
        if(!monitor)result.put("staff",sql.list("""
            select id,full_name,role::text from app_users where hospital_id=:hospital and status='active'
            and role in ('doctor','surgeon','anesthetist','nurse','mortuary_officer','pathologist','records_officer','emergency_staff','ward_manager')
            order by full_name
            """,p));
        return result;
    }
    private void settings(GovCarePrincipal a,Map<String,Object> p,Map<String,Object> result){
        allow(Set.of("super_admin","hospital_admin").contains(a.role())&&has(a,"SETTINGS_MANAGE"));
        if(!p.containsKey("facility")&&a.hospitalId()!=null)p.put("facility",a.hospitalId());
        if(!p.containsKey("facility"))return;
        allow(a.role().equals("super_admin")||Objects.equals(a.hospitalId(),p.get("facility")));
        result.put("settings",Map.of(
            "id",p.get("facility"),
            "versions",sql.list("""
                select revision,operation,recorded_at,snapshot,
                (select string_agg(u.full_name,', ') from app_users u where u.hospital_id=:facility
                 and jsonb_exists(snapshot->'approvers',u.id::text)) approvers,
                (select string_agg(u.full_name,', ') from app_users u where u.hospital_id=:facility
                 and jsonb_exists(snapshot->'legal_officers',u.id::text)) legal_officers
                from mortuary_policy_history where hospital_id=:facility order by revision desc
                """,p),
            "staff",sql.list("""
                select id,full_name,role::text from app_users where hospital_id=:facility and status='active'
                and role in ('mortuary_officer','records_officer') order by full_name
                """,p),
            "routing",sql.list("""
                select r.*,u.full_name staff from mortuary_routing r join app_users u on u.id=r.created_by
                where r.hospital_id=:facility order by revision desc
                """,p)));
        audit.record(a,"mortuary","SETTINGS_VIEWED","hospitals",(UUID)p.get("facility"),null,null);
    }

    @Transactional
    public void routing(GovCarePrincipal a,Map<String,String> input){
        var p=parameters(a);
        UUID site=id(input,"facility");
        allow(has(a,"SETTINGS_MANAGE") && (a.role().equals("super_admin")||
            (a.role().equals("hospital_admin")&&site.equals(a.hospitalId()))));
        yes(input,"confirmed");p.put("facility",site);
        sql.required("select id from hospitals where id=:facility for update",p,"Hospital unavailable.");
        p.put("request",id(input,"requestId"));
        if(sql.one("select revision from mortuary_routing where request_id=:request and hospital_id=:facility and created_by=:actor",p).isPresent())return;
        var last=sql.required("select coalesce(max(revision),0) rev from mortuary_routing where hospital_id=:facility",p,"Missing routing.").get("rev");
        check(last.toString().equals(need(input,"revision")),"Routing changed. Refresh before saving.");
        for(String key:List.of("officer","records")){
            UUID chosen=input.getOrDefault(key,"").isBlank()?null:id(input,key);
            p.put(key,chosen);p.put("expected",key.equals("officer")?"mortuary_officer":"records_officer");
            if(chosen!=null)allow(sql.one("select id from app_users where hospital_id=:facility and status='active' and role::text=:expected and id=:"+key+" for share",p).isPresent());
        }
        p.put("reason",need(input,"reason"));check(input.get("reason").length()<=500,"Reason too long.");
        p.put("reminders","true".equals(input.get("reminders")));
        sql.update("""
            insert into mortuary_routing(hospital_id,created_by,officer,records,reminders,reason,request_id)
            values(:facility,:actor,:officer,:records,:reminders,:reason,:request)
            """,p);
        audit.record(a,"mortuary","TASK_ROUTING_CHANGED","hospitals",site,null,Map.of("previous",last,"request",p.get("request")));
    }

    private void tasksPage(GovCarePrincipal a,Map<String,String> f,Map<String,Object> p,String where,Map<String,Object> result){
        String queue=f.getOrDefault("queue","open");
        String filter=switch(queue){
            case "mine" -> "t.owner_id=:actor";
            case "assigned" -> "(t.owner_id=:actor or (t.owner_id is null and t.owner_role=:role))";
            case "attention" -> "(t.overdue or t.escalated or t.priority='urgent' or t.workflow in ('Legal clearance','Unclaimed review','Post-mortem','Documentation','Identity verification','Release approval'))";
            case "unassigned" -> "t.owner_id is null";
            case "today" -> "(t.due_at at time zone 'Asia/Colombo')::date=(now() at time zone 'Asia/Colombo')::date";
            case "overdue" -> "t.overdue";
            case "approval" -> "t.workflow='Release approval'";
            case "legal" -> "c.legal_hold";
            case "documents" -> "t.workflow='Documentation'";
            case "collection" -> "t.workflow='Recipient collection'";
            case "cleaning" -> "t.workflow in ('Bed cleaning','Storage cleaning')";
            case "completed" -> "(t.completed_at at time zone 'Asia/Colombo')::date=(now() at time zone 'Asia/Colombo')::date";
            default -> "true";
        };
        var rows=sql.list("""
            select t.*,c.case_no,c.id case_id,u.full_name assignee,mt.evidence,count(*) over() total,
            (select jsonb_agg(jsonb_build_object('event',l.action,'at',l.created_at) order by l.created_at)
             from audit_logs l where l.entity_id=t.id and l.module='workflow_monitor') escalation_history
            from mortuary_work t join mortuary_tasks mt on mt.id=t.id
            left join app_users u on u.id=t.owner_id join (select c.*
            """+JOINS+where+") c on c.id=mt.case_id where "+whereForTasks(a)+" and "+filter+
            (queue.equals("completed")?"":" and t.completed_at is null")+
            " order by t.completed_at desc,t.escalated desc,t.overdue desc,(t.priority='urgent') desc,t.due_at nulls last,t.created_at,t.id "+
            ("overview".equals(f.get("tab"))?"limit 4":"limit 20 offset :offset"),p);
        result.put("tasks",rows);
    }

    private boolean canReportView(GovCarePrincipal a){
        return has(a,"REPORT_VIEW") && (MONITORS.contains(a.role())||Set.of("records_officer","mortuary_officer","ward_manager").contains(a.role()));
    }

    private List<Map<String,Object>> analytics(GovCarePrincipal a,Map<String,String> f){
        var p=parameters(a);
        allow(canReportView(a));
        String where=filtered(a,f,p);
        // Cohort is selected by report date. Mortality buckets use the recorded local death date.
        return sql.list("""
            with cohort as (select c.id,c.clinical,c.death_at,c.dispatched_at,c.confirmed_at,c.received_at,
            c.released_at,c.legal_hold,c.closed_at,c.data,case when s.status='OCCUPIED' then s.updated_at end stored_at,h.name hospital,w.name ward,dep.name department
            """+JOINS+where+"""
            ), deaths as (select * from cohort where clinical='CONFIRMED'),
            jobs as (select t.*,u.full_name,u.id staff_id from mortuary_tasks t join cohort x on x.id=t.case_id
              left join mortuary_events ev on ev.id=t.evidence left join app_users u on u.id=coalesce(ev.actor,t.owner_id)),
            slots as (select status from mortuary_slots where true
            """+(a.role().equals("super_admin")?"":" and hospital_id=:hospital ")+(p.containsKey("facility")?" and hospital_id=:facility ":"")+"""
            )
            select 'Daily' category,to_char(death_at at time zone 'Asia/Colombo','YYYY-MM-DD') label,count(*) amount from deaths group by 2
            union all select 'Monthly',to_char(death_at at time zone 'Asia/Colombo','YYYY-MM'),count(*) from deaths group by 2
            union all select 'Hospital',hospital,count(*) from deaths group by 2
            union all select 'Ward',coalesce(ward,'—'),count(*) from deaths group by 2
            union all select 'Department',coalesce(department,'—'),count(*) from deaths group by 2
            union all select 'Cases','Legal hold',count(*) from deaths where legal_hold
            union all select 'Cases','Unclaimed',count(*) from deaths where data->>'unclaimed'='true' and closed_at is null
            union all select 'Cases','Documentation overdue',count(*) from jobs where workflow='Documentation' and completed_at is null and due_at<now()
            union all select 'Storage',status,count(*) from slots group by 2
            union all select 'Capacity','Occupied %',round(100.0*count(*) filter(where status='OCCUPIED')/nullif(count(*),0),1) from slots
            union all select 'Hours','Current storage',round(avg(extract(epoch from now()-stored_at))/3600,2) from deaths where stored_at is not null
            union all select 'Hours','Transfer',round(avg(extract(epoch from received_at-dispatched_at))/3600,2) from deaths
            union all select 'Hours','Receipt to release',round(avg(extract(epoch from released_at-received_at))/3600,2) from deaths
            union all select 'Hours','Documentation',round(avg(extract(epoch from completed_at-created_at))/3600,2) from jobs where workflow='Documentation'
            union all select 'Hours',workflow,round(avg(extract(epoch from completed_at-created_at))/3600,2) from jobs where workflow in ('Bed cleaning','Storage cleaning') group by 2
            union all select 'Completed',coalesce(full_name,owner_role),count(*) from jobs where completed_at is not null group by staff_id,2
            order by 1,2
            """,p);
    }

    public org.springframework.http.ResponseEntity<byte[]> export(GovCarePrincipal a,Map<String,String> f)throws IOException{
        allow(has(a,"REPORT_DOWNLOAD")&&canReportView(a));
        var filters=new TreeMap<String,String>();
        for(String key:List.of("facility","department","ward","from","to","format"))
            if(!f.getOrDefault(key,"").isBlank())filters.put(key,f.get(key));
        var rows=analytics(a,filters);
        var reportId=UUID.randomUUID();
        var p=parameters(a);
        p.put("site",filters.containsKey("facility")?id(filters,"facility"):a.role().equals("super_admin")?null:a.hospitalId());
        if(!a.role().equals("super_admin"))allow(a.hospitalId().equals(p.get("site")));
        String site=p.get("site")==null?"Hospital network":sql.required("select name from hospitals where id=:site",p,"Unknown hospital.").get("name").toString();
        var file=lk.gov.health.govcare.audit.AuditReport.mortuary(a,filters,rows,reportId,site);
        audit.record(a,"mortuary","REPORT_GENERATED","mortuary_report",reportId,null,filters);
        audit.record(a,"mortuary","REPORT_DOWNLOAD","mortuary_report",reportId,null,Map.of("format",filters.get("format")));
        return file;
    }

    private String whereForTasks(GovCarePrincipal a) {
        return scope(a)+(WARD.contains(a.role())?" and (t.owner_id=:actor or t.owner_role=:role) ":"");
    }

    @SuppressWarnings("unchecked")
    private static Map<String,Object> data(Map<String,Object> c){return (Map<String,Object>)c.get("data");}

    private Map<String,Object> load(GovCarePrincipal a,UUID caseId,boolean lock){
        var p=parameters(a);p.put("id",caseId);
        return sql.required("select "+SUMMARY+"""
            ,c.tag,c.data,c.confirmed_by,c.confirmed_at,c.death_at,c.patient_id,c.source_ref,c.reported_by,c.holder,
            c.clinician_id,c.ward_id,c.department_id,p.full_name,p.patient_no,p.gender::text,p.date_of_birth,
            extract(year from age(c.reported_at,p.date_of_birth))::int age,p.emergency_contact,
            (select concat_ws(' · ',g.full_name,g.relationship,g.phone) from guardians g where g.id=p.guardian_id and g.hospital_id=c.hospital_id) guardian,
            dep.name department,coalesce(r.room_number,b.room_no) room,consultant.full_name consultant,
            (select full_name from app_users where id=c.holder) custodian,
            policy.reference,policy.witnesses,to_jsonb(policy.required_documents) required_docs,
            md5(to_jsonb(policy)::text) policy_version, :actor=any(policy.approvers) approver,
            :actor=any(policy.legal_officers) legal_authority,policy.allow_external,
            exists(select 1 from mortuary_property x where x.case_id=c.id and (x.collected<x.quantity or x.missing)) outstanding
            """+JOINS+scope(a)+" and c.id=:id "+(lock?"for update of c":""),p,"Case unavailable.");
    }

    private List<String> actions(GovCarePrincipal a,Map<String,Object> c){
        var list=new ArrayList<String>();
        if(c.get("closed_at")!=null)return list;
        var d=data(c);
        boolean doctor=DOCTORS.contains(a.role()) && has(a,"CONSULTATION_UPDATE");
        boolean clinical=doctor && a.id().equals(c.get("clinician_id"));
        boolean officer=a.role().equals("mortuary_officer");
        boolean records=a.role().equals("records_officer");
        boolean jmo=(a.role().equals("pathologist")||doctor) && Boolean.TRUE.equals(c.get("legal_authority"))
                && a.id().toString().equals(d.get("legalOfficer"));
        boolean reported="REPORTED".equals(c.get("clinical"));
        String stage=(String)c.get("custody");
        boolean released="RELEASED".equals(stage);
        boolean held=Boolean.TRUE.equals(c.get("legal_hold"));
        if(d.containsKey("correction")){
            if(doctor && !Boolean.TRUE.equals(c.get("legal_hold")) && a.id().toString().equals(d.get("reviewer")))list.add("CORRECT");
            if(clinical)list.add("CANCEL_CORRECTION");
            return list;
        }
        if((clinical || a.id().equals(c.get("reported_by"))) && !released && !held && !Boolean.TRUE.equals(c.get("outstanding")))list.add("REQUEST_CORRECTION");
        if(reported){
            if(clinical)list.add("CONFIRM");
            return list;
        }
        if((clinical||officer||records||jmo))list.add("UPLOAD");
        if(officer || records){
            list.add("CONTACT");
            list.add("VERIFY");
            list.add("PROPERTY");
            if(Boolean.TRUE.equals(c.get("outstanding")))list.addAll(List.of("COLLECT","INVESTIGATE"));
            if(!released)list.addAll(List.of("DISPUTE","UNCLAIMED","DOCUMENTS"));
        }
        if(!released && (clinical || officer || jmo || a.role().equals("nurse")))list.addAll(List.of("HOLD","MISMATCH"));
        if(!released && (clinical||officer))list.add("ASSIGN_LEGAL");
        if(jmo && held)list.addAll(List.of("LEGAL","POSTMORTEM","CLEAR"));
        if(stage.equals("WARD") && !d.containsKey("mismatch") && (clinical||a.role().equals("nurse")||a.role().equals("emergency_staff")))list.add("DISPATCH");
        if(officer){
            if(stage.equals("TRANSIT"))list.add("RECEIVE");
            if(stage.equals("RECEIVED"))list.addAll(List.of("RESERVE","ALTERNATIVE"));
            if(!d.containsKey("mismatch") && (stage.equals("RECEIVED")||stage.equals("STORED")))list.add("STORE");
            if(stage.equals("STORED") && !held && d.containsKey("recipient") && c.get("reference")!=null
                    && Objects.equals(c.get("policy_version"),d.get("documents")) && Boolean.TRUE.equals(d.get("propertyReviewed"))){
                if("APPROVED".equals(c.get("release")))list.add("HANDOVER");
                else if(Boolean.TRUE.equals(c.get("approver")))list.add("APPROVE");
            }
            if(released && !Boolean.TRUE.equals(c.get("outstanding")))list.add("CLOSE");
        }
        return list;
    }

    public Map<String,Object> detail(GovCarePrincipal a,UUID id){
        var c=load(a,id,false);
        var params=Map.of("id",id);
        var available=actions(a,c);
        boolean restricted=MONITORS.contains(a.role()) || a.role().equals("ward_manager");
        boolean custody=a.role().equals("mortuary_officer")||a.role().equals("records_officer");
        boolean legal=a.role().equals("pathologist")||DOCTORS.contains(a.role());
        boolean filesAllowed=custody || legal;
        boolean transportOnly=a.role().equals("emergency_staff") && !a.id().equals(c.get("reported_by"));
        if(transportOnly){
            available.clear();
            restricted=true;
        }
        if(restricted)for(String key:List.of("tag","source_ref","emergency_contact","guardian","full_name","patient_no","patient_id","gender","age","date_of_birth","data"))c.remove(key);
        else{
            var d=new LinkedHashMap<>(data(c));
            if(!legal)d.keySet().removeAll(Set.of("cause","clinicalRemarks","legalNotes"));
            if(!custody)d.keySet().removeAll(Set.of("identity","address","contact","authority","recipientName"));
            c.put("data",d);
        }
        if(filesAllowed && c.get("required_docs")!=null){
            var missing=new ArrayList<String>();
            for(Object kind:(List<?>)c.get("required_docs")){
                if(sql.one("select id from mortuary_documents where case_id=:id and original and kind=:kind",
                    Map.of("id",id,"kind",kind)).isEmpty())missing.add(kind.toString());
            }
            c.put("missing_docs",missing);
        }
        c.put("reviewed",c.get("reference")!=null && Objects.equals(c.get("documentation"),c.get("policy_version")));
        c.put("actions",available);
        c.put("events",sql.list("select e.action,e.created_at,u.full_name staff,e.actor_role::text"+
                (filesAllowed?",e.details - 'identity' - 'address' - 'contact' - 'signature'"+(legal?"":" - 'cause' - 'clinicalRemarks' - 'legalNotes'"):"")+
                " from mortuary_events e join app_users u on u.id=e.actor where case_id=:id order by e.created_at desc",params));
        if(custody)c.put("property",sql.list("select * from mortuary_property where case_id=:id order by description",params));
        if(filesAllowed)c.put("documents",sql.list("select id,kind,version,created_at,original from mortuary_documents where case_id=:id "+documentScope(a)+" order by created_at desc",params));
        c.put("work",sql.list("""
            select t.workflow,t.due_at,t.completed_at,t.evidence,t.owner_role,u.full_name assignee,
              exists(select 1 from audit_logs e where e.entity_id=t.id and e.action='task_escalated') escalated
            from mortuary_tasks t left join app_users u on u.id=t.owner_id where t.case_id=:id order by t.created_at desc
            """,params));
        audit.record(a,"mortuary","CASE_VIEWED","mortuary_cases",id,null,null);
        return c;
    }

    private String documentScope(GovCarePrincipal actor){
        if(actor.role().equals("mortuary_officer")||actor.role().equals("records_officer"))
            return " and kind not in ('CAUSE_OF_DEATH','POST_MORTEM','POST_MORTEM_RECORDED','LEGAL_REVIEW_RECORDED','DEATH_CONFIRMED')";
        return " and kind not in ('RECIPIENT_PROOF','IDENTITY_VERIFIED','BODY_HANDED_OVER','PROPERTY_HANDED_OVER','AUTHORIZATION')";
    }

    public byte[] download(GovCarePrincipal a,UUID id,UUID document)throws IOException{
        load(a,id,false);
        allow(DOCTORS.contains(a.role())||Set.of("pathologist","records_officer","mortuary_officer").contains(a.role()));
        sql.required("select id from mortuary_documents where case_id=:id and id=:doc "+documentScope(a),
                Map.of("id",id,"doc",document),"Document unavailable.");
        byte[] bytes=files.read(id,document);
        audit.record(a,"mortuary","DOCUMENT_DOWNLOADED","mortuary_cases",id,null,null);
        return bytes;
    }

    private Map<String,Object> staff(GovCarePrincipal actor,UUID user,Set<String> roles){
        var p=parameters(actor);p.put("user",user);
        var row=sql.required("select role::text,full_name,professional_registration_no from app_users where id=:user and hospital_id=:hospital and status='active'",p,"Staff member unavailable.");
        allow(roles.contains(row.get("role")));
        return row;
    }

    private UUID report(GovCarePrincipal a,Map<String,String> in,Map<String,Object> p){
        allow(DOCTORS.contains(a.role())||Set.of("nurse","emergency_staff").contains(a.role()));
        UUID clinician=id(in,"clinician");
        staff(a,clinician,DOCTORS);
        if(DOCTORS.contains(a.role()))allow(a.id().equals(clinician));
        String source=need(in,"source");
        p.put("clinician",clinician);p.put("source",source);
        p.put("patient",null);p.put("admission",null);p.put("ward",null);p.put("bed",null);
        if(source.equals("INPATIENT")){
            p.put("admission",id(in,"admission"));
            var active=sql.required("""
                select a.patient_id,a.bed_id,a.ward_id,w.department_id,a.consultant_id,a.admission_no,w.responsible_consultant_id,
                  (select doctor_id from visits v where v.id=a.visit_id and v.hospital_id=a.hospital_id) attending
                from admissions a left join wards w on w.id=a.ward_id and w.hospital_id=a.hospital_id
                where a.hospital_id=:hospital and a.id=:admission and a.status='active' and a.discharged_at is null for update of a
                """,p,"Active admission unavailable.");
            if(WARD.contains(a.role()))allow(a.departmentId()!=null && a.departmentId().equals(active.get("department_id")));
            allow(clinician.equals(active.get("consultant_id")) || clinician.equals(active.get("responsible_consultant_id"))
                    || clinician.equals(active.get("attending")));
            p.put("patient",active.get("patient_id"));p.put("bed",active.get("bed_id"));p.put("ward",active.get("ward_id"));
            p.put("dept",active.get("department_id"));p.put("ref","admission-"+p.get("admission"));
        }else{
            check(Set.of("EMERGENCY","DOA","UNIDENTIFIED","HOME","ESTATE").contains(source),"Unknown origin.");
            allow(sql.one("""
                select hospital_id from mortuary_policy where hospital_id=:hospital and allow_external
                  and valid_until>=(now() at time zone 'Asia/Colombo')::date
                """,p).isPresent());
            p.put("ref",need(in,"sourceRef"));
            if(!source.equals("UNIDENTIFIED")){
                p.put("patient",id(in,"patient"));
                sql.required("""
                    select id from patients where id=:patient and hospital_id=:hospital and status<>'deleted' for update
                    """,p,"Patient unavailable.");
                check(sql.one("select id from admissions where patient_id=:patient and status='active'",p).isEmpty(),"Use the active admission.");
            }else require(in,"description");
            if(!source.equals("EMERGENCY"))require(in,"broughtBy relationship address");
        }
        need(in,"place");
        p.put("data",json.write(Map.of("place",need(in,"place"),"description",in.getOrDefault("description",""))));
        return (UUID)sql.required("""
            insert into mortuary_cases(hospital_id,patient_id,admission_id,ward_id,bed_id,department_id,
              clinician_id,reported_by,holder,source,source_ref,data)
            values(:hospital,:patient,:admission,:ward,:bed,:dept,:clinician,:actor,:actor,:source,:ref,cast(:data as jsonb))
            returning id
            """,p,"Unable to register report.").get("id");
    }

    @Transactional(rollbackFor=Exception.class)
    public Map<String,Object> execute(GovCarePrincipal a,Map<String,String> in)throws IOException{
        var p=parameters(a);
        String action=need(in,"action");
        yes(in,"confirmed");
        UUID request=id(in,"requestId");
        p.put("request",request);p.put("action",action);
        sql.list("select pg_advisory_xact_lock(hashtextextended(cast(:request as text),0))",p);
        var previous=sql.one("select action,case_id,details->>'event'='IDENTITY_MISMATCH' as blocked from mortuary_events where actor=:actor and request_id=:request and hospital_id=:hospital",p);
        if(previous.isPresent()){
            var prev=previous.get();
            check(action.equals(prev.get("action")) && (!in.containsKey("caseId")||id(in,"caseId").equals(prev.get("case_id"))),"Request already processed.");
            return prev;
        }
        if(action.equals("SLOT_CREATE")||action.equals("SLOT_STATUS"))return slot(a,in,p);
        UUID caseId=action.equals("REPORT")?report(a,in,p):id(in,"caseId");
        p.put("id",caseId);
        if(Set.of("DOCUMENTS","APPROVE","HANDOVER","CLEAR","ASSIGN_LEGAL").contains(action)){
            sql.required("""
                select reference from mortuary_policy where hospital_id=:hospital and valid_until>=(now() at time zone 'Asia/Colombo')::date
                for share
                """,p,"No current hospital policy on file.");
        }
        var c=load(a,caseId,true);
        allow(a.hospitalId()!=null && a.hospitalId().equals(c.get("hospital_id")));
        var requestContext=org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
        if(requestContext!=null)requestContext.setAttribute("mortuary.case",caseId,0);
        if(a.role().equals("emergency_staff")&&!a.id().equals(c.get("reported_by")))allow(action.equals("CLAIM"));
        if(action.equals("CLAIM")){
            allow(!MONITORS.contains(a.role()));
            p.put("taskId",id(in,"taskId"));
            check(sql.update("""
                update mortuary_tasks set owner_id=:actor where id=:taskId and case_id=:id and owner_role=:role
                and owner_id is null and completed_at is null
                """,p)==1,"Task no longer available to your role.");
            record(p,Map.of("taskId",in.get("taskId")));
            log(a,"TASK_CLAIMED",caseId);
            return Map.of("case_id",caseId,"action",action);
        }
        if(!action.equals("REPORT")){
            check(number(in,"version")==((Number)c.get("version")).intValue(),"Case changed. Refresh before continuing.");
            allow(actions(a,c).contains(action));
        }
        var d=data(c);
        p.put("patient",c.get("patient_id"));p.put("bed",c.get("bed_id"));p.put("admission",c.get("admission_id"));
        p.put("ward",c.get("ward_id"));p.put("hold",c.get("legal_hold"));
        boolean mismatch=Set.of("DISPATCH","RECEIVE","STORE","RESERVE","APPROVE","HANDOVER").contains(action)
                && !c.get("tag").toString().replace("-","").equalsIgnoreCase(need(in,"tag").replace("-",""));
        if(action.equals("HANDOVER") && !need(in,"identity").equals(d.get("identity")))mismatch=true;
        if(mismatch){
            hold(c,d);
            d.put("mismatch",true);d.remove("recipient");d.remove("approval");d.remove("legalReference");d.remove("postmortemRecord");
            c.put("release","PENDING");
            p.put("state",json.write(d));
            sql.update("update mortuary_cases set legal_hold=true,release='PENDING',data=cast(:state as jsonb),version=version+1,updated_at=now() where id=:id",p);
            UUID evidence=record(p,Map.of("event","IDENTITY_MISMATCH","action",action));
            log(a,"LEGAL_HOLD_APPLIED",caseId);
            tasks(a,c,p,evidence);
            return Map.of("blocked",true,"case_id",caseId);
        }
        String event=transition(a,in,c,d,p,action);
        if(!Set.of("APPROVE","HANDOVER").contains(action) && "APPROVED".equals(c.get("release"))){
            c.put("release","PENDING");d.remove("approval");
        }
        p.put("details",json.write(d));
        for(String k:List.of("clinical","custody","release","holder","legal_hold","confirmed_by","case_no","confirmed_at","death_at",
                "dispatched_at","received_at","released_at","closed_at"))p.put(k,c.get(k));
        sql.update("""
            update mortuary_cases set clinical=:clinical,custody=:custody,release=:release,holder=:holder,legal_hold=:legal_hold,
              data=cast(:details as jsonb),confirmed_by=:confirmed_by,case_no=:case_no,confirmed_at=:confirmed_at,death_at=:death_at,
              dispatched_at=:dispatched_at,received_at=:received_at,released_at=:released_at,closed_at=:closed_at,
              updated_at=clock_timestamp(),version=version+1 where id=:id
            """,p);
        if(action.equals("DISPATCH"))vacate(a,c,p);
        if(action.equals("CONFIRM")){
            files.generate(a,c,"IDENTIFICATION_LABEL",Map.of("case",c.get("case_no").toString()),null);
            log(a,"MORTUARY_CASE_CREATED",caseId);log(a,"TRANSFER_REQUESTED",caseId);
        }
        var detail=new LinkedHashMap<>(in);
        if(action.equals("DISPATCH"))detail.put("source",Objects.toString(c.get("ward"),d.get("place").toString())+" "+Objects.toString(c.get("bed_code"),""));
        if(action.equals("RECEIVE"))detail.put("transport",Objects.toString(d.get("transport"),""));
        for(String k:List.of("pdf","signature","requestId","caseId","confirmed","version"))detail.remove(k);
        detail.put("event",event);detail.put("holder",Objects.toString(c.get("holder"),""));
        detail.put("custody",c.get("custody").toString());
        if(action.equals("HANDOVER"))detail.put("receipt",d.get("receipt").toString());
        UUID evidence=record(p,detail);
        if(action.equals("UPLOAD")){
            String kind=need(in,"kind");
            if(Set.of("CAUSE_OF_DEATH","POST_MORTEM","MEDICAL_CONFIRMATION").contains(kind))
                allow(DOCTORS.contains(a.role())||a.role().equals("pathologist"));
            if(Set.of("RECIPIENT_PROOF","AUTHORIZATION").contains(kind))
                allow(Set.of("records_officer","mortuary_officer").contains(a.role()));
            files.upload(a,caseId,in);
            if(!"RELEASED".equals(c.get("custody")))d.remove("documents");
            if(!"RELEASED".equals(c.get("custody")))sql.update("update mortuary_cases set data=data-'documents' where id=:id",p);
        }
        if(Set.of("CONFIRM","DISPATCH","RECEIVE","STORE","APPROVE","HANDOVER","COLLECT","POSTMORTEM","VERIFY","CLEAR","HOLD","LEGAL","DOCUMENTS","CORRECT").contains(action)){
            files.generate(a,c,event,detail,in.get("signature"));
            log(a,"DOCUMENT_GENERATED",caseId);
        }
        log(a,event,caseId);
        tasks(a,c,p,evidence);
        return Map.of("case_id",caseId,"action",action);
    }

    private void log(GovCarePrincipal actor,String action,UUID id){
        audit.record(actor,"mortuary",action,"mortuary_cases",id,null,null);
    }
    private UUID record(Map<String,Object> p,Map<String,String> details){
        p.put("evidence",json.write(details));
        return (UUID)sql.required("""
            insert into mortuary_events(hospital_id,case_id,actor,actor_role,action,request_id,details)
            values(:hospital,:id,:actor,cast(:role as user_role),:action,:request,cast(:evidence as jsonb)) returning id
            """,p,"Cannot save custody evidence.").get("id");
    }

    private static java.sql.Timestamp now(){return java.sql.Timestamp.from(Instant.now());}
    private static void tag(Map<String,Object> c,Map<String,String> in){
        check(c.get("tag").toString().replace("-","").equalsIgnoreCase(need(in,"tag").replace("-","")),"Tag mismatch. Stop and report an identity discrepancy.");
    }
    private static void copy(Map<String,Object> d,Map<String,String> in,String fields){
        for(String field:fields.split(" "))d.put(field,need(in,field));
    }
    private static void hold(Map<String,Object> c,Map<String,Object> d){
        c.put("legal_hold",true);d.remove("clearance");d.remove("documents");
    }

    private String transition(GovCarePrincipal a,Map<String,String> in,Map<String,Object> c,Map<String,Object> d,Map<String,Object> p,String action){
        UUID caseId=(UUID)c.get("id");
        switch(action){
            case "REPORT": return "DEATH_REPORTED";
            case "REQUEST_CORRECTION": {
                UUID reviewer=id(in,"reviewer");
                staff(a,reviewer,DOCTORS);
                check(!reviewer.equals(a.id())&&!reviewer.equals(c.get("confirmed_by")),"Select an independent doctor.");
                d.put("reviewer",reviewer.toString());
                d.put("correction",need(in,"reason"));d.put("correctionBy",a.id().toString());
                return "CORRECTION_REQUESTED";
            }
            case "CANCEL_CORRECTION":
                need(in,"reason");d.remove("correction");d.remove("reviewer");return "CORRECTION_CANCELLED";
            case "CORRECT":
                allow(a.id().toString().equals(d.get("reviewer")));
                require(in,"reason reconciliation");
                check(!Boolean.TRUE.equals(c.get("legal_hold")),"Legal hold must be resolved before correction.");
                if(!"WARD".equals(c.get("custody"))){
                    yes(in,"custodyReconciled");
                    check(!Boolean.TRUE.equals(c.get("outstanding")) && !Boolean.TRUE.equals(c.get("legal_hold")),
                            "Resolve custody, property and legal restrictions before correcting this record.");
                    releaseSlot(p);
                }
                c.put("clinical","CORRECTED");c.put("custody","CORRECTED");c.put("closed_at",now());
                d.remove("correction");return "DEATH_RECORD_CORRECTED";
            case "CONFIRM": {
                var clinician=staff(a,a.id(),DOCTORS);
                String reg=Objects.toString(clinician.get("professional_registration_no"),"");
                check(!reg.isBlank(),"A professional registration number is required.");
                Instant death=time(in,"deathTime");
                if(c.get("admission_id")!=null){
                    var row=sql.required("""
                        select admitted_at,bed_id,ward_id from admissions where id=:admission and hospital_id=:hospital
                        and patient_id=:patient and status='active' for update
                        """,p,"Admission changed. Request a correction.");
                    check(Objects.equals(c.get("bed_id"),row.get("bed_id"))&&Objects.equals(c.get("ward_id"),row.get("ward_id")),
                            "Assignment changed. Request a correction.");
                    check(!death.isBefore(((java.sql.Timestamp)row.get("admitted_at")).toInstant()),"Death time predates admission.");
                    ward.requireNoTransfer((UUID)c.get("admission_id"));
                }
                if(!"INPATIENT".equals(c.get("source"))){
                    check(Boolean.TRUE.equals(c.get("allow_external")),"External case policy is not active.");
                    if(c.get("patient_id")!=null)check(sql.one("select id from admissions where patient_id=:patient and status='active'",p).isEmpty(),"Reconcile the active admission before confirmation.");
                }
                String assessment=need(in,"medicoLegal");
                check(Set.of("REFERRED","NATURAL","PENDING").contains(assessment),"Select medico-legal assessment.");
                if(!"NATURAL".equals(assessment)||Set.of("DOA","UNIDENTIFIED","HOME","ESTATE").contains(c.get("source")))hold(c,d);
                d.put("registration",reg);d.put("medicoLegal",assessment);
                d.put("cause",in.getOrDefault("cause",""));d.put("clinicalRemarks",in.getOrDefault("clinicalRemarks",""));
                c.put("confirmed_by",a.id());c.put("death_at",java.sql.Timestamp.from(death));c.put("confirmed_at",now());
                c.put("clinical","CONFIRMED");
                var seq=sql.required("select nextval('mortuary_number') n",p,"Missing case sequence.");
                c.put("case_no","MOR-"+LocalDate.now(ZONE).getYear()+"-"+String.format(Locale.ROOT,"%06d",seq.get("n")));
                return "DEATH_CONFIRMED";
            }
            case "DISPATCH": {
                tag(c,in);yes(in,"removed");require(in,"destination condition");
                UUID transport=id(in,"transport");
                staff(a,transport,Set.of("mortuary_officer","nurse","emergency_staff"));
                d.put("transport",transport.toString());d.put("destination",in.get("destination"));d.put("sender",a.id().toString());
                c.put("holder",transport);c.put("custody","TRANSIT");c.put("dispatched_at",now());
                return "BODY_DISPATCHED";
            }
            case "RECEIVE":
                tag(c,in);yes(in,"matched");yes(in,"accepted");need(in,"condition");
                check(!d.containsKey("mismatch"),"Identity investigation pending.");
                check(!time(in,"arrival").isBefore(((java.sql.Timestamp)c.get("dispatched_at")).toInstant().truncatedTo(java.time.temporal.ChronoUnit.MINUTES)),"Arrival predates dispatch.");
                c.put("custody","RECEIVED");c.put("holder",a.id());c.put("received_at",now());
                return "BODY_RECEIVED";
            case "STORE":case "RESERVE": {
                tag(c,in);
                p.put("slot",id(in,"slot"));
                var target=sql.required("select * from mortuary_slots where id=:slot and hospital_id=:hospital for update",p,"Slot unavailable.");
                boolean own=caseId.equals(target.get("case_id"))&&"RESERVED".equals(target.get("status"));
                check("AVAILABLE".equals(target.get("status"))||own,"This storage slot is already in use.");
                if(Boolean.TRUE.equals(target.get("restricted")))yes(in,"restrictedAccess");
                boolean moving="STORED".equals(c.get("custody"));
                if(!own)releaseSlot(p);
                p.put("state",action.equals("RESERVE")?"RESERVED":"OCCUPIED");
                sql.update("update mortuary_slots set status=:state,case_id=:id,version=version+1,updated_at=now() where id=:slot",p);
                in.put("fromLocation",Objects.toString(c.get("location"),Objects.toString(d.get("destination"),"")));
                in.put("toLocation",target.get("location").toString());
                if(action.equals("RESERVE"))return "STORAGE_RESERVED";
                c.put("custody","STORED");c.put("holder",a.id());d.put("storage",target.get("location"));
                d.remove("alternative");return moving?"STORAGE_TRANSFERRED":"STORAGE_ALLOCATED";
            }
            case "ALTERNATIVE":
                require(in,"alternative authority");d.put("alternative",in.get("alternative"));return "CAPACITY_ESCALATED";
            case "HOLD":case "MISMATCH":case "DISPUTE":case "UNCLAIMED":
                hold(c,d);d.put("holdReason",need(in,"reason"));d.remove("legalReference");d.remove("postmortemRecord");
                if(action.equals("MISMATCH"))d.put("mismatch",true);
                if(action.equals("UNCLAIMED"))d.put("unclaimed",true);
                if(!action.equals("HOLD"))d.remove("recipient");
                return "LEGAL_HOLD_APPLIED";
            case "ASSIGN_LEGAL": {
                UUID user=id(in,"legalOfficer");
                staff(a,user,Set.of("pathologist","doctor"));
                p.put("legal",user);
                allow(sql.one("select hospital_id from mortuary_policy where hospital_id=:hospital and :legal=any(legal_officers)",p).isPresent());
                hold(c,d);d.put("legalOfficer",user.toString());need(in,"reason");
                return "JMO_REFERRED";
            }
            case "LEGAL":
                copy(d,in,"legalReference authority investigation postmortem");
                check(Set.of("REQUIRED","NOT_REQUIRED").contains(in.get("postmortem")),"Select a post-mortem decision.");
                d.remove("postmortemRecord");return "LEGAL_REVIEW_RECORDED";
            case "POSTMORTEM":
                check("REQUIRED".equals(d.get("postmortem")),"Record the examination decision first.");
                copy(d,in,"postmortemRecord legalNotes");return "POST_MORTEM_RECORDED";
            case "CLEAR":
                yes(in,"identityResolved");yes(in,"authorityVerified");
                check(d.containsKey("legalReference")&&("NOT_REQUIRED".equals(d.get("postmortem"))||d.containsKey("postmortemRecord")),"Investigation or post-mortem pending.");
                document(p,in,"clearance","LEGAL_CLEARANCE");
                copy(d,in,"clearance legalNotes");
                c.put("legal_hold",false);d.remove("mismatch");d.remove("unclaimed");
                return "LEGAL_HOLD_REMOVED";
            case "CONTACT":
                require(in,"name relationship contact outcome");d.put("contacted",true);return "FAMILY_CONTACT_RECORDED";
            case "VERIFY":
                require(in,"recipientName relationship identity contact address authority");
                yes(in,"identityVerified");yes(in,"authorityVerified");
                document(p,in,"proof","RECIPIENT_PROOF");
                copy(d,in,"recipientName relationship identity contact address authority proof");
                d.put("recipient",p.get("request").toString());d.put("verifiedBy",a.id().toString());d.put("contacted",true);
                if(!"RELEASED".equals(c.get("custody")))d.remove("documents");return "IDENTITY_VERIFIED";
            case "UPLOAD":return "DOCUMENT_STORED";
            case "DOCUMENTS":
                yes(in,"checked");yes(in,"propertyReviewed");
                check(c.get("reference")!=null,"An approved facility policy is required.");
                requiredDocuments(c,p);d.put("documents",c.get("policy_version"));d.put("propertyReviewed",true);
                return "DOCUMENTS_VERIFIED";
            case "PROPERTY":case "COLLECT":case "INVESTIGATE":
                if(!action.equals("COLLECT") && !"RELEASED".equals(c.get("custody")))d.remove("documents");
                return property(in,p,d,action);
            case "APPROVE":case "HANDOVER":
                tag(c,in);
                check(c.get("reference")!=null && Objects.equals(c.get("policy_version"),d.get("documents"))
                        && d.containsKey("recipient") && d.containsKey("propertyReviewed") && !d.containsKey("mismatch")
                        && !Boolean.TRUE.equals(c.get("legal_hold")),"Verification, clearance or current policy missing.");
                requiredDocuments(c,p);
                check(sql.one("select id from mortuary_slots where case_id=:id and hospital_id=:hospital and status='OCCUPIED' for update",p).isPresent(),"Custody location missing.");
                yes(in,"matched");yes(in,"authorityVerified");
                if(action.equals("APPROVE")){
                    d.put("approval",a.id().toString());c.put("release","APPROVED");return "RELEASE_APPROVED";
                }
                p.put("approved",d.get("approval"));
                check(sql.one("""
                    select id from app_users where hospital_id=:hospital and id=cast(:approved as uuid)
                      and status='active' and role='mortuary_officer' for share
                    """,p).isPresent(),"Approver is no longer active. Obtain a new release approval.");
                check(need(in,"identity").equals(d.get("identity")),"Recipient identity mismatch.");
                yes(in,"physical");yes(in,"accepted");need(in,"signature");
                long count=Arrays.stream(in.getOrDefault("witnesses","").split("[,;\n]")).map(String::trim)
                        .filter(v->!v.isBlank()).map(v->v.toLowerCase(Locale.ROOT)).distinct().count();
                check(count>=((Number)c.get("witnesses")).intValue(),"Required witnesses missing.");
                d.put("receipt","HND-"+caseId);c.put("released_at",now());c.put("custody","RELEASED");
                c.put("holder",null);c.put("release","RELEASED");releaseSlot(p);return "BODY_HANDED_OVER";
            case "CLOSE":
                check(!Boolean.TRUE.equals(c.get("outstanding"))&&!Boolean.TRUE.equals(c.get("legal_hold"))
                        &&d.containsKey("documents") && d.containsKey("receipt"),"Outstanding records prevent closure.");
                yes(in,"checked");c.put("closed_at",now());return "CASE_CLOSED";
            default:throw badRequest("Unknown action.");
        }
    }

    private void document(Map<String,Object> p,Map<String,String> in,String key,String kind){
        p.put("document",id(in,key));p.put("kind",kind);
        check(sql.one("select id from mortuary_documents where id=:document and case_id=:id and kind=:kind and original",p).isPresent(),"Attach the matching original PDF first.");
    }

    private void requiredDocuments(Map<String,Object> c,Map<String,Object> p){
        for(Object kind:(List<?>)c.get("required_docs")){
            p.put("kind",kind);
            check(sql.one("select id from mortuary_documents where case_id=:id and kind=:kind and original",p).isPresent(),"Missing original document "+kind);
        }
    }

    private void vacate(GovCarePrincipal actor,Map<String,Object> c,Map<String,Object> p){
        if(c.get("admission_id")==null)return;
        var active=sql.required("""
            select bed_id from admissions where id=:admission and patient_id=:patient and hospital_id=:hospital and status='active'
            for update
            """,p,"Active admission missing.");
        check(Objects.equals(active.get("bed_id"),p.get("bed")),"Assignment changed.");
        UUID admission=(UUID)p.get("admission"),patient=(UUID)p.get("patient"),bed=(UUID)p.get("bed");
        ward.requireNoTransfer(admission);
        if(bed!=null){
            ward.requireSource(admission,patient,bed,(UUID)p.get("ward"));
            check(sql.update("""
                update patient_bed_assignments set active=false,released_at=clock_timestamp(),released_by=:actor,
                    release_reason='Mortuary transfer' where admission_id=:admission and bed_id=:bed and patient_id=:patient and active
                """,p)==1,"Bed allocation changed.");
            sql.update("""
                update beds set status='CLEANING',current_patient_id=null,current_admission_id=null,reserved_patient_id=null,
                reserved_until=null,updated_by=:actor,version=version+1 where id=:bed
                """,p);
            ward.audit(actor,"BED_RELEASED","beds",bed,null,Map.of("status","CLEANING"));
        }
        sql.update("""
            update admissions set status='completed',discharged_at=clock_timestamp(),discharge_reason='DECEASED',
            bed_id=null,ward_id=null,updated_by=:actor,updated_at=now() where id=:admission
            """,p);
        ward.movement(patient,admission,null,"MORTUARY_TRANSFER",actor.hospitalId(),actor.hospitalId(),(UUID)p.get("ward"),null,bed,null,actor,null);
    }

    private String property(Map<String,String> in,Map<String,Object> p,Map<String,Object> d,String action){
        if(action.equals("INVESTIGATE")){
            p.put("item",id(in,"item"));p.put("missing",!"RESOLVED".equals(need(in,"finding")));
            need(in,"reason");
            check(sql.update("update mortuary_property set missing=:missing where id=:item and case_id=:id",p)==1,"Unknown item.");
            return "PROPERTY_INVESTIGATION";
        }
        int n=number(in,"quantity");check(n>0,"Enter a positive quantity.");p.put("qty",n);
        if(action.equals("PROPERTY")){
            require(in,"description seal location witnesses");
            for(String key:List.of("description","seal","location"))p.put(key,in.get(key));
            var item=sql.required("""
                insert into mortuary_property(case_id,description,seal,location,quantity)
                values(:id,:description,:seal,:location,:qty) returning id
                """,p,"Unable to record property.");
            in.put("item",item.get("id").toString());
            return "PROPERTY_RECEIVED";
        }
        yes(in,"accepted");require(in,"identity signature witnesses");
        check(in.get("identity").equals(d.get("identity")) && d.containsKey("recipient")
                && !Boolean.TRUE.equals(p.get("hold")),"Verified recipient required.");
        p.put("item",id(in,"item"));
        check(sql.update("""
            update mortuary_property set collected=collected+:qty where id=:item and case_id=:id
                and not missing and collected+:qty<=quantity
            """,p)==1,"Quantity or investigation prevents collection.");
        return "PROPERTY_HANDED_OVER";
    }

    private void releaseSlot(Map<String,Object> p){
        sql.update("""
            update mortuary_slots set status=case when status='RESERVED' then 'AVAILABLE' else 'CLEANING' end,
            cleaning_case=case when status='OCCUPIED' then :id end,case_id=null,updated_at=clock_timestamp(),version=version+1
            where case_id=:id and hospital_id=:hospital
            """,p);
    }

    private Map<String,Object> slot(GovCarePrincipal a,Map<String,String> in,Map<String,Object> p){
        allow(a.role().equals("mortuary_officer"));
        UUID slot;
        p.put("id",null);
        if(in.get("action").equals("SLOT_CREATE")){
            var path=new StringJoiner(" / ");
            for(String key:List.of("building","room","chamber","unit","rack","slotName"))path.add(need(in,key));
            p.put("location",path.toString());p.put("restricted","true".equals(in.get("restricted")));
            slot=(UUID)sql.required("""
                insert into mortuary_slots(hospital_id,location,restricted) values(:hospital,:location,:restricted) returning id
                """,p,"Cannot create slot.").get("id");
        }else{
            slot=id(in,"slot");p.put("slot",slot);
            String state=need(in,"status");p.put("state",state);
            check(Set.of("AVAILABLE","MAINTENANCE","OUT_OF_SERVICE","RESTRICTED","CLEANING").contains(state),"Unsupported state.");
            var row=sql.required("select * from mortuary_slots where id=:slot and hospital_id=:hospital for update",p,"Unknown slot.");
            check(row.get("case_id")==null && row.get("version").equals(number(in,"version")),"Slot changed or in use.");
            if("CLEANING".equals(row.get("status"))){
                yes(in,"cleaned");check(state.equals("AVAILABLE"),"Confirm cleaning before changing status.");
                p.put("id",row.get("cleaning_case"));
            }
            sql.update("update mortuary_slots set status=:state,version=version+1,cleaning_case=null,updated_at=clock_timestamp() where id=:slot",p);
        }
        in.put("slot",slot.toString());
        var event=record(p,in);
        if(p.get("id")!=null){
            p.put("e",event);
            sql.update("""
                update mortuary_tasks set completed_at=clock_timestamp(),evidence=:e where case_id=:id and workflow='Storage cleaning'
                and completed_at is null and not exists(select 1 from mortuary_slots where cleaning_case=:id)
                """,p);
        }
        audit.record(a,"mortuary",in.get("action"),"mortuary_slots",slot,null,null);
        return Map.of("slot",slot);
    }

    private void tasks(GovCarePrincipal a,Map<String,Object> c,Map<String,Object> p,UUID evidence){
        var work=new LinkedHashMap<String,String>();
        var d=data(c);
        String officer="mortuary_officer";
        boolean finished=c.get("closed_at")!=null;
        if(!finished && d.containsKey("correction"))work.put("Correction review","doctor");
        else if(!finished && c.get("clinical").equals("REPORTED"))work.put("Medical confirmation","doctor");
        else if(!finished){
            switch(c.get("custody").toString()){
                case "WARD" -> work.put("Mortuary transfer","nurse");
                case "TRANSIT" -> work.put("Receiving confirmation",officer);
                case "RECEIVED" -> {
                    work.put("Storage allocation",officer);
                    if(d.containsKey("alternative") || sql.one("select id from mortuary_slots where hospital_id=:hospital and status='AVAILABLE' limit 1",p).isEmpty())
                        work.put("Capacity escalation",officer);
                }
                case "STORED" -> work.put(c.get("release").equals("APPROVED")?"Recipient collection":"Release approval",officer);
                case "RELEASED" -> work.put("Archive review",officer);
            }
            if(!d.containsKey("contacted"))work.put("Family contact","records_officer");
            if(!d.containsKey("documents"))work.put("Documentation","records_officer");
            if(!d.containsKey("recipient"))work.put("Identity verification",officer);
            if(d.containsKey("mismatch"))work.put("Identity investigation",officer);
            if(d.containsKey("unclaimed"))work.put("Unclaimed review",officer);
            if(Boolean.TRUE.equals(c.get("legal_hold")))work.put("Legal clearance",d.containsKey("legalOfficer")?"pathologist":"doctor");
            if("REQUIRED".equals(d.get("postmortem"))&&!d.containsKey("postmortemRecord"))work.put("Post-mortem","pathologist");
            if(sql.one("select id from mortuary_property where case_id=:id and (quantity>collected or missing)",p).isPresent())work.put("Property reconciliation",officer);
        }
        if(c.get("bed_id")!=null&&c.get("dispatched_at")!=null&&c.get("bed_ready_at")==null)work.put("Bed cleaning","ward_manager");
        if(sql.one("select id from mortuary_slots where cleaning_case=:id",p).isPresent())work.put("Storage cleaning",officer);
        p.put("e",evidence);
        if("TRANSIT".equals(c.get("custody"))) work.put("Transport custody",officer);
        p.put("needed",work.isEmpty()?List.of("-"):work.keySet());
        sql.update("""
            update mortuary_tasks set completed_at=clock_timestamp(),evidence=:e
            where case_id=:id and completed_at is null and workflow not in (:needed)
            """,p);
        var routing=sql.one("select officer,records from mortuary_routing where hospital_id=:hospital order by revision desc limit 1",p).orElse(Map.of());
        for(var entry:work.entrySet()){
            String task=entry.getKey(),role=entry.getValue();
            Object owner=switch(task){
                case "Transport custody" -> c.get("holder");
                case "Correction review" -> UUID.fromString(d.get("reviewer").toString());
                case "Medical confirmation" -> c.get("clinician_id");
                case "Legal clearance","Post-mortem" -> d.containsKey("legalOfficer")?UUID.fromString(d.get("legalOfficer").toString()):c.get("clinician_id");
                default -> null;
            };
            Object preferred=role.equals("records_officer")?routing.get("records"):role.equals(officer)?routing.get("officer"):null;
            if(owner==null && preferred!=null && !task.equals("Release approval")){
                p.put("preferred",preferred);p.put("expected",role);
                if(sql.one("select id from app_users where id=:preferred and hospital_id=:hospital and status='active' and role::text=:expected",p).isPresent())
                    owner=preferred;
            }
            p.put("task",task);p.put("owner",owner);
            if(owner!=null)role=sql.required("select role::text from app_users where id=:owner",p,"Assignee missing.").get("role").toString();
            p.put("ownerRole",role);
            int created=sql.update("""
                insert into mortuary_tasks(case_id,workflow,owner_role,owner_id,requester,due_at,escalate_at)
                select :id,:task,:ownerRole,:owner,:actor,now()+make_interval(mins=>policy.due_minutes),
                 now()+make_interval(mins=>policy.escalate_minutes) from hospitals h
                 left join mortuary_policy policy on policy.hospital_id=h.id and policy.valid_until>=(now() at time zone 'Asia/Colombo')::date where h.id=:hospital
                on conflict do nothing
                """,p);
            if(created>0){
                p.put("url",task.equals("Bed cleaning")?"/wards/bed-board":"/mortuary?tab=tasks");
                sql.update("""
                    insert into notifications(hospital_id,target_user_id,target_role,title,message,module,priority,action_url,status,created_by)
                    values(:hospital,:owner,case when cast(:owner as uuid) is null then cast(:ownerRole as user_role) end,
                    'Assigned work','Review your restricted task queue.','mortuary','routine',:url,'active',:actor)
                    """,p);
            }
            else if(owner!=null && !Objects.equals(owner,preferred))sql.update("update mortuary_tasks set owner_id=:owner,owner_role=:ownerRole where case_id=:id and workflow=:task and completed_at is null",p);
        }
    }
}
