package lk.gov.health.govcare.workflow;

import lk.gov.health.govcare.audit.AuditService;
import lk.gov.health.govcare.common.*;
import lk.gov.health.govcare.security.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.util.*;

@Service
public class ClinicService {
    static final ZoneId ZONE=ZoneId.of("Asia/Colombo");
    static final Set<String> ADMINS=Set.of("super_admin","hospital_admin");
    static final Set<String> ROLES=Set.of("super_admin","hospital_admin","doctor","nurse","opd_officer","receptionist");
    final SqlSupport db;
    final SequenceService seq;
    final AuditService audit;
    final ClinicalPatientAccess access;
    final JsonSupport json;
    final AppointmentService appointments;
    final QueueService queue;
    final ConsultationService consult;

    public ClinicService(SqlSupport db,SequenceService seq,AuditService audit,ClinicalPatientAccess access,JsonSupport json,
                         AppointmentService appointments,QueueService queue,ConsultationService consult){
        this.db=db;this.seq=seq;this.audit=audit;this.access=access;this.json=json;
        this.appointments=appointments;this.queue=queue;this.consult=consult;
    }

    static void require(boolean ok){if(!ok)throw ApiException.forbidden("Clinic permission or assignment required.");}
    static void check(boolean ok,String message){if(!ok)throw ApiException.conflict(message);}
    static boolean has(GovCarePrincipal a,String key){return a.permissions().contains(key)||a.permissions().contains("*");}
    static String value(Map<String,Object> b,String key){return Objects.toString(b.get(key),"").trim();}
    static String text(Map<String,Object> b,String key,int max){
        String s=value(b,key);
        if(s.isEmpty()||s.length()>max)throw ApiException.badRequest("Check "+key+" (1–"+max+" characters).");
        return s;
    }
    static UUID id(Object o){
        try{return UUID.fromString(String.valueOf(o));}catch(Exception e){throw ApiException.badRequest("Select a valid record.");}
    }
    static Map<String,Object> args(Object... pairs){
        Map<String,Object> p=new HashMap<>();
        for(int i=0;i<pairs.length;i+=2)p.put((String)pairs[i],pairs[i+1]);
        return p;
    }
    static void staff(GovCarePrincipal a){
        require(a!=null&&a.active()&&!a.mustChangePassword()&&ROLES.contains(a.role())&&has(a,"APPOINTMENT_VIEW")&&a.hospitalId()!=null);
    }
    GovCarePrincipal scope(GovCarePrincipal a,UUID h){
        staff(a);
        if(h==null||h.equals(a.hospitalId()))return a;
        require(access.canAccessNetwork(a)&&has(a,"HOSPITAL_MANAGE"));
        db.required("select id from hospitals where id=:h and status='active'",Map.of("h",h),"Unknown facility.");
        return new GovCarePrincipal(a.id(),h,null,null,a.email(),a.fullName(),a.role(),a.permissions(),true,false,a.credentialsVersion());
    }
    boolean admin(GovCarePrincipal a){return ADMINS.contains(a.role())&&has(a,"APPOINTMENT_UPDATE");}
    boolean book(GovCarePrincipal a){return has(a,"APPOINTMENT_CREATE")&&has(a,"PATIENT_VIEW");}
    boolean nurse(GovCarePrincipal a){return a.role().equals("nurse")&&has(a,"PATIENT_VIEW_CLINICAL");}
    boolean doctor(GovCarePrincipal a){return a.role().equals("doctor")&&has(a,"CONSULTATION_UPDATE")&&has(a,"PATIENT_VIEW_CLINICAL");}
    boolean monitor(GovCarePrincipal a){
        return access.canAccessNetwork(a)&&has(a,"PATIENT_VIEW_CLINICAL")&&has(a,"CONSULTATION_VIEW");
    }
    boolean manage(GovCarePrincipal a){return nurse(a)||has(a,"QUEUE_MANAGE");}
    Map<String,Object> params(GovCarePrincipal a){
        staff(a);
        return args("h",a.hospitalId(),"u",a.id(),"doctor",a.role().equals("doctor"),"restricted",Set.of("doctor","nurse").contains(a.role()),"clinical",doctor(a)||nurse(a));
    }
    void log(GovCarePrincipal a,String action,UUID ref,UUID clinic){
        audit.record(a,"clinics",action,"clinic",ref,null,Map.of("clinicId",clinic,"hospitalId",a.hospitalId(),"role",a.role()));
    }
    static final String SCOPE=" c.hospital_id=:h and (not :restricted or exists(select 1 from clinic_staff cs where cs.clinic_id=c.id and cs.staff_id=:u)) ";
    static final String ENABLED=" c.active and not exists(select 1 from clinic_category_settings x where x.hospital_id=c.hospital_id and x.category_id=c.category_id and not x.enabled) ";
    Map<String,Object> clinic(GovCarePrincipal a,UUID cid,boolean active){
        var p=params(a);p.put("c",cid);
        return db.required("select c.* from clinics c where "+SCOPE+" and c.id=:c "+(active?" and "+ENABLED:"")+" for update",p,"Clinic unavailable.");
    }
    public Map<String,Object> directory(GovCarePrincipal a){
        var p=params(a);p.put("network",access.canAccessNetwork(a)&&has(a,"HOSPITAL_MANAGE"));
        var out=args("hospital",a.hospitalId(),"admin",admin(a),"monitor",monitor(a),"book",book(a),"manage",manage(a),"nurse",nurse(a),"doctor",doctor(a),
          "edit",has(a,"APPOINTMENT_UPDATE"),"complete",doctor(a)&&has(a,"CONSULTATION_COMPLETE"),"user",a.id());
        out.put("hospitals",db.list("select id,name from hospitals where status='active' and (:network or id=:h) order by name",p));
        out.put("categories",db.list("""
          select k.id,k.name,coalesce(x.enabled,true) enabled from clinic_categories k
          left join clinic_category_settings x on x.hospital_id=:h and x.category_id=k.id
          where k.hospital_id is null or k.hospital_id=:h order by k.name
          """,p));
        out.put("departments",db.list("select id,name from departments where hospital_id=:h and status='active' order by name",p));
        p.put("admin",admin(a));
        out.put("staff",db.list("""
          select id,full_name as name,role::text from app_users where hospital_id=:h and status='active'
          and (role='doctor' or (:admin and role::text in ('nurse','receptionist','opd_officer'))) order by full_name
          """,p));
        out.put("clinics",db.list("""
          select c.*,k.name category,
          (select jsonb_agg(staff_id) from clinic_staff where clinic_id=c.id) staff,
          (select jsonb_agg(s order by weekday,starts) from clinic_sessions s where clinic_id=c.id) sessions,
          (select jsonb_agg(z order by closed_on) from clinic_closures z where clinic_id=c.id and closed_on>=current_date) closures,
          coalesce(x.enabled,true) enabled from clinics c join clinic_categories k on k.id=c.category_id
          left join clinic_category_settings x on x.hospital_id=c.hospital_id and x.category_id=c.category_id where
          """+SCOPE+" order by c.name",p));
        p.put("refer",has(a,"INTER_HOSPITAL_TRANSFER_CREATE"));
        if(doctor(a))out.put("destinations",db.list("select c.id,c.name,h.name hospital,c.hospital_id from clinics c join hospitals h on h.id=c.hospital_id where h.status='active' and (:refer or c.hospital_id=:h) and "+ENABLED+" order by h.name,c.name",p));
        return out;
    }

    public record Session(int weekday, LocalTime starts, LocalTime ends,int minutes,int capacity){}
    public record Setup(UUID id,int version,UUID department,UUID category,String name,String code,String location,
                        String prefix,UUID consultant,Set<UUID> staff,List<Session> sessions,boolean active,boolean walkIn,boolean ckd){}
    @Transactional
    public UUID configure(GovCarePrincipal a,Setup b){
        require(admin(a));
        seq.lock("clinic-setup:"+a.hospitalId());
        var p=params(a);
        UUID cid=b.id()==null?UUID.randomUUID():b.id();
        p.putAll(args("c",cid,"d",b.department(),"k",b.category(),"lead",b.consultant(),"code",b.code(),"prefix",b.prefix(),
            "name",b.name(),"location",b.location(),"active",b.active(),"walk",b.walkIn(),"ckd",b.ckd(),"v",b.version()));
        text(p,"name",120);text(p,"location",180);
        check(text(p,"code",15).matches("[A-Z0-9-]+")&&text(p,"prefix",10).matches("[A-Z0-9]+"),"Use uppercase codes and token prefixes.");
        db.required("""
          select d.id from departments d join clinic_categories k on k.id=:k and (k.hospital_id is null or k.hospital_id=:h)
          where d.hospital_id=:h and d.id=:d and d.status='active'
          """,p,"Invalid category or department.");
        check(b.staff()!=null&&b.consultant()!=null&&b.sessions()!=null&&!b.sessions().isEmpty(),"Assign staff and operating hours.");
        var staff=new HashSet<>(b.staff()); staff.add(b.consultant());p.put("ids",staff);
        var members=db.list("""
          select id,role::text from app_users where hospital_id=:h and status='active' and id in (:ids)
           and role::text in ('doctor','nurse','receptionist','opd_officer') and (id<>:lead or role='doctor')
          """,p);
        check(members.size()==staff.size(),"Check active staff and consultant.");
        if(b.id()!=null){
            clinic(a,cid,false);
            check(db.one("select 1 from appointments where clinic_id=:c and workflow_status not in ('completed','cancelled','no_show') and (doctor_id not in (:ids) or not :active)",p).isEmpty(),"Reassign or cancel open bookings before removing staff or disabling this clinic.");
            check(db.update("""
              update clinics set name=:name,code=:code,department_id=:d,category_id=:k,location=:location,
              consultant_id=:lead,prefix=:prefix,active=:active,walk_in=:walk,ckd=:ckd,version=version+1
              where id=:c and version=:v
              """,p)==1,"Clinic changed. Refresh settings.");
            db.update("delete from clinic_staff where clinic_id=:c",p);
        }else db.update("""
          insert into clinics(id,hospital_id,department_id,category_id,code,name,location,consultant_id,prefix,active,walk_in,ckd)
          values(:c,:h,:d,:k,:code,:name,:location,:lead,:prefix,:active,:walk,:ckd)
          """,p);
        for(UUID member:staff){p.put("member",member);db.update("insert into clinic_staff values(:c,:member)",p);}
        var keep=new HashSet<UUID>();
        for(var s:b.sessions()){
            check(s.weekday()>=1&&s.weekday()<=7&&s.starts()!=null&&s.ends()!=null&&s.minutes()>=5&&s.minutes()<=240&&s.capacity()>0&&s.capacity()<=999&&Duration.between(s.starts(),s.ends()).toMinutes()>=s.minutes(),"Invalid session times or capacity.");
            p.putAll(args("day",s.weekday(),"start",s.starts(),"end",s.ends(),"mins",s.minutes(),"cap",s.capacity()));
            if(b.active())check(db.one("""
              select 1 from clinic_sessions s join clinics c on c.id=s.clinic_id join clinic_staff f on f.clinic_id=c.id
              join app_users u on u.id=f.staff_id where c.id<>:c and c.hospital_id=:h and c.active and u.role='doctor'
              and u.id in (:ids) and s.weekday=:day and s.starts<:end and s.ends>:start limit 1
              """,p).isEmpty(),"Doctor has another clinic at this time.");
            for(var other:b.sessions())if(other!=s&&other.weekday()==s.weekday()&&other.starts()!=null&&other.ends()!=null)
                check(!other.starts().isBefore(s.ends())||!other.ends().isAfter(s.starts()),"Sessions overlap.");
            check(db.one("""
              select 1 from clinic_sessions s join appointments a on a.clinic_session_id=s.id
              where s.clinic_id=:c and s.weekday=:day and s.starts=:start and (s.minutes<>:mins or s.ends<>:end or s.capacity<>:cap)
              and a.workflow_status not in ('completed','cancelled','no_show') limit 1
              """,p).isEmpty(),"Move open bookings before changing this session.");
            keep.add((UUID)db.required("""
              insert into clinic_sessions(clinic_id,weekday,starts,ends,minutes,capacity) values(:c,:day,:start,:end,:mins,:cap)
              on conflict(clinic_id,weekday,starts) do update set minutes=:mins,ends=:end,capacity=:cap returning id
              """,p,"Session not saved.").get("id"));
        }
        p.put("keep",keep);
        check(db.one("select 1 from appointments where clinic_id=:c and clinic_session_id not in (:keep) and workflow_status not in ('completed','cancelled','no_show') limit 1",p).isEmpty(),"Session still has open bookings.");
        db.update("update appointments set clinic_session_id=null where clinic_id=:c and clinic_session_id not in (:keep)",p);
        db.update("delete from clinic_sessions where clinic_id=:c and id not in (:keep)",p);
        log(a,"clinic_configured",cid,cid);
        return cid;
    }

    @Transactional
    public void setting(GovCarePrincipal a,String action,Map<String,Object> b){
        require(admin(a));var p=params(a);
        if(action.equals("category")){
            p.put("name",text(b,"name",100));
            var key=(UUID)db.required("insert into clinic_categories(hospital_id,name) values(:h,:name) returning id",p,"Category not saved.").get("id");
            log(a,"category_added",key,key);return;
        }
        UUID key=id(b.get("id"));p.put("id",key);
        if(action.equals("enable")){
            p.put("on",Boolean.TRUE.equals(b.get("enabled")));
            db.required("select id from clinic_categories where id=:id and (hospital_id is null or hospital_id=:h) for update",p,"Invalid category.");
            db.list("select id from clinics where category_id=:id and hospital_id=:h order by id for update",p);
            check(db.one("select 1 from clinics c join appointments a on c.id=a.clinic_id where c.hospital_id=:h and c.category_id=:id and not :on and a.workflow_status not in ('cancelled','completed','no_show') limit 1",p).isEmpty(),"Category still has open bookings.");
            db.update("insert into clinic_category_settings values(:h,:id,:on) on conflict(hospital_id,category_id) do update set enabled=:on",p);
        }else{
            clinic(a,key,false);p.put("day",LocalDate.parse(value(b,"date")));
            if(action.equals("close")){
                check(db.one("select 1 from appointments where clinic_id=:id and (scheduled_at at time zone 'Asia/Colombo')::date=:day and workflow_status not in ('cancelled','completed','no_show') limit 1",p).isEmpty(),"Move or cancel appointments before closing the clinic.");
                p.put("reason",text(b,"reason",200));
                db.update("insert into clinic_closures values(:id,:day,:reason) on conflict(clinic_id,closed_on) do update set reason=:reason",p);
            }else if(action.equals("open"))db.update("delete from clinic_closures where clinic_id=:id and closed_on=:day",p);
            else throw ApiException.badRequest("Unknown setting.");
        }
        log(a,"clinic_"+action,key,key);
    }
    public List<?> search(GovCarePrincipal a,String search){
        require(book(a)&&search.trim().length()>=2);
        var p=params(a);p.put("key",search.trim());
        var results=db.list("""
          select id,patient_no,full_name,date_of_birth from patients where hospital_id=:h and status<>'deleted'
          and (position(lower(:key) in lower(full_name))>0 or patient_no=:key or id::text=:key or nic=:key or qr_payload=:key)
          order by patient_no limit 20
          """,p);
        audit.record(a,"clinics","patient_search","hospital",a.hospitalId(),null,null);
        return results;
    }
    @Transactional
    public Map<String,Object> enrol(GovCarePrincipal a,UUID cid,UUID patient){
        require(book(a));clinic(a,cid,true);
        var p=params(a);p.put("c",cid);p.put("p",patient);
        var row=db.required("""
          insert into clinic_enrolments(clinic_id,patient_id,registered_by)
          select :c,id,:u from patients where id=:p and hospital_id=:h and status<>'deleted'
          on conflict(clinic_id,patient_id) do update set patient_id=excluded.patient_id returning id,number
          """,p,"Patient unavailable.");
        log(a,"enrolment",(UUID)row.get("id"),cid);return row;
    }

    public record Booking(UUID clinic,UUID patient,UUID doctor,LocalDate date,LocalTime time,String type,String reason,UUID replace){}
    void assigned(Map<String,Object> p){
        db.required("""
          select u.id from app_users u join clinic_staff f on f.staff_id=u.id
          where f.clinic_id=:c and u.id=:d and u.role='doctor' and u.hospital_id=:h and u.status='active'
          """,p,"Select a doctor assigned to this clinic.");
    }
    void free(Map<String,Object> p){
        check(db.one("""
          select 1 from appointments where hospital_id=:h and (patient_id=:p or doctor_id=:d)
          and workflow_status not in ('cancelled','no_show','completed') and id<>:ignore
          and scheduled_at<:until and scheduled_at+make_interval(mins=>coalesce(clinic_minutes,1))>:time limit 1
          """,p).isEmpty(),"The patient or doctor already has an appointment at that time.");
    }
    @Transactional
    public UUID reserve(GovCarePrincipal a,Booking b){
        require(book(a)&&b.clinic()!=null&&b.patient()!=null&&b.doctor()!=null);
        var c=clinic(a,b.clinic(),true);
        check(b.date()!=null&&b.time()!=null&&!b.date().isBefore(LocalDate.now(ZONE))&&b.time().getSecond()==0&&b.time().getNano()==0,"Select a valid appointment date and time.");
        check(b.type()!=null&&Set.of("New","Follow-up","Walk-in").contains(b.type()),"Select appointment type.");
        check(!"Walk-in".equals(b.type())||(Boolean.TRUE.equals(c.get("walk_in"))&&b.date().equals(LocalDate.now(ZONE))),"Walk-ins are unavailable.");
        var p=params(a);
        var start=b.date().atTime(b.time()).atZone(ZONE).toOffsetDateTime();
        p.putAll(args("c",b.clinic(),"day",b.date(),"weekday",b.date().getDayOfWeek().getValue(),"clock",b.time(),"d",b.doctor(),"p",b.patient(),"time",start,"ignore",b.replace()==null?UUID.randomUUID():b.replace(),"reason",b.reason()));
        text(p,"reason",500);assigned(p);
        var session=db.required("""
          select * from clinic_sessions s where s.clinic_id=:c and weekday=:weekday and starts<=:clock and ends>:clock
          and not exists(select 1 from clinic_closures where clinic_id=:c and closed_on=:day)
          """,p,"No clinic session is open at that time.");
        int minutes=(int)session.get("minutes");
        var begin=((java.sql.Time)session.get("starts")).toLocalTime();
        var end=((java.sql.Time)session.get("ends")).toLocalTime();
        check(Duration.between(begin,b.time()).toMinutes()%minutes==0&&Duration.between(b.time(),end).toMinutes()>=minutes,"Select an available slot.");
        p.put("until",start.plusMinutes(minutes));p.put("s",session.get("id"));p.put("mins",minutes);
        seq.lock("clinic-slots:"+a.hospitalId());
        if(b.replace()!=null){
            require(has(a,"APPOINTMENT_UPDATE"));
            db.required("select id from appointments where id=:ignore and clinic_id=:c and patient_id=:p and hospital_id=:h and workflow_status in ('scheduled','confirmed') and queue_id is null for update",p,"Booking cannot be rescheduled.");
        }
        free(p);
        var counts=db.required("""
          select count(*) filter(where workflow_status not in ('cancelled','no_show') and id<>:ignore and clinic_session_id=:s) used,
          count(*) filter(where workflow_status not in ('cancelled','no_show') and id<>:ignore and patient_id=:p and clinic_session_id=:s) duplicate,
          count(*)+1 next from appointments where clinic_id=:c and (scheduled_at at time zone 'Asia/Colombo')::date=:day
          """,p,"Cannot check capacity.");
        check((long)counts.get("duplicate")==0,"Patient is already booked for this session.");
        check((long)counts.get("used")<(int)session.get("capacity"),"Session is full.");
        enrol(a,b.clinic(),b.patient());
        if(b.replace()!=null)appointments.updateStatus(a,b.replace().toString(),Map.of("status","cancelled"));
        var row=appointments.create(a,args("patientIdentifier",b.patient(),"departmentUuid",c.get("department_id"),"doctorUuid",b.doctor(),
          "scheduledAt",start.toString(),"reason",b.reason(),"appointmentType",b.type(),"location",c.get("location")));
        var key=id(row.get("id"));p.put("key",key);p.put("token",c.get("prefix")+"-"+String.format("%03d",counts.get("next")));
        db.update("update appointments set clinic_id=:c,clinic_token=:token,clinic_session_id=:s,clinic_minutes=:mins where id=:key",p);
        log(a,b.replace()==null?"clinic_booked":"clinic_rescheduled",key,b.clinic());
        notifyPatient(p);
        if(b.type().equals("Walk-in"))appointments.checkIn(a,key.toString());
        return key;
    }
    void notifyPatient(Map<String,Object> p){
        db.update("""
          insert into notifications(hospital_id,target_user_id,title,message,module,action_url,created_by)
          select :h,id,'Clinic appointment','Open My Appointments to check your booking.','clinics','/portal/appointments',:u
          from app_users where patient_id=:p and hospital_id=:h and role='patient' and status='active'
          """,p);
    }
    static final String JOINS="""
       from appointments a join clinics c on c.id=a.clinic_id and c.hospital_id=a.hospital_id
       join clinic_enrolments e on e.clinic_id=c.id and e.patient_id=a.patient_id
       join patients pt on pt.id=a.patient_id and pt.hospital_id=a.hospital_id and pt.status<>'deleted'
       join app_users u on u.id=a.doctor_id
       left join opd_queue q on q.id=a.queue_id and q.appointment_id=a.id and q.patient_id=a.patient_id
       left join lateral (select id,workflow_status,updated_at from consultations where visit_id=q.visit_id
         and hospital_id=a.hospital_id and patient_id=a.patient_id order by created_at desc limit 1) n on true
       left join lateral (select id,review_status,suggested_ckd_stage from ai_assessments
         where encounter_id=q.visit_id and hospital_id=a.hospital_id and patient_id=a.patient_id
          and assessment_type='CKD_RISK_ASSESSMENT' order by created_at desc limit 1) r on :clinical
       where
       """;
    static final String FIELDS="""
       select a.id,a.clinic_session_id,c.id clinic_id,c.name clinic_name,c.location,c.ckd,e.number,a.appointment_no,a.clinic_token token,
       a.appointment_type,a.scheduled_at,a.priority::text,a.checked_in_at,a.patient_id,pt.full_name,pt.patient_no,
       a.doctor_id,u.full_name doctor,a.queue_id,q.visit_id,n.id consultation_id,n.workflow_status consultation_state,
       q.started_at,q.completed_at,a.clinic_vitals_at,r.id assessment_id,r.review_status,r.suggested_ckd_stage,
       case when a.workflow_status in ('completed','no_show','cancelled') then a.workflow_status
       when q.queue_status='checking' then 'in-consultation'
       else coalesce(q.queue_status,a.workflow_status) end state
       """;
    static final String OWN=" and (not :doctor or a.doctor_id=:u) ";
    public Map<String,Object> board(GovCarePrincipal a,UUID cid,LocalDate date,int page){
        var p=params(a);p.putAll(args("c",cid,"day",date,"offset",Math.max(page,0)*50));
        String filter=SCOPE+(cid==null?"":" and c.id=:c ");
        String rows=FIELDS+JOINS+filter+OWN+" and (a.scheduled_at at time zone 'Asia/Colombo')::date=:day ";
        var bookings=db.list(rows+" order by a.scheduled_at,a.clinic_token",p);
        var register=db.list("""
          select e.id,e.number,e.registered_at,c.id clinic_id,c.name clinic_name,pt.full_name,pt.patient_no,pt.id patient_id,
                 count(*) over() total from clinic_enrolments e join clinics c on c.id=e.clinic_id
          join patients pt on pt.id=e.patient_id and pt.hospital_id=c.hospital_id and pt.status<>'deleted' where
          """+filter+"""
           and (not :doctor or exists(select 1 from appointments a where a.clinic_id=c.id and a.patient_id=pt.id and a.doctor_id=:u))
           order by e.registered_at desc limit 50 offset :offset
          """,p);
        var tasks=tasks(a,cid);
        var attendance=db.list("""
          select (a.scheduled_at at time zone 'Asia/Colombo')::date as day,a.doctor_id,
            count(*) filter(where a.checked_in_at is not null) attended,count(*) booked
          from appointments a join clinics c on c.id=a.clinic_id and a.hospital_id=c.hospital_id
          where (a.scheduled_at at time zone 'Asia/Colombo')::date between cast(:day as date)-6 and :day and
          """+filter+OWN+" group by 1,2 order by 1",p);
        audit.record(a,"clinics","clinic_register_view","hospital",a.hospitalId(),null,Map.of("date",date.toString(),"page",page));
        return args("rows",bookings,"attendance",attendance,"register",register,"tasks",tasks,"date",date,"capacity",db.list("""
          select s.id,s.clinic_id,s.starts,s.ends,s.minutes,s.capacity,count(a.id) used
          from clinic_sessions s join clinics c on c.id=s.clinic_id left join appointments a on a.clinic_session_id=s.id
          and (a.scheduled_at at time zone 'Asia/Colombo')::date=:day and a.workflow_status not in ('cancelled','no_show')
          where s.weekday=extract(isodow from cast(:day as date)) and not exists(select 1 from clinic_closures where clinic_id=c.id and closed_on=:day)
          and
          """+filter+" and "+ENABLED+" group by s.id order by s.starts",p));
    }
    List<Map<String,Object>> tasks(GovCarePrincipal a,UUID cid){
        var p=params(a);p.put("c",cid);
        if(!doctor(a)&&!nurse(a)&&!book(a))return List.of();
        return db.list("""
          select t.id,t.due,t.state,t.kind,c.name clinic_name,src.name origin,t.target_id,t.assigned_to,u.full_name doctor,
            case when :clinical and (t.assigned_to=:u or t.created_by=:u) then t.note end note,
            case when a.hospital_id=:h then pt.full_name end full_name,
            case when a.hospital_id=:h then pt.patient_no end patient_no,
            case when a.hospital_id=:h then pt.id end patient_id,
            case when a.hospital_id=:h then a.id end appointment_id
          from clinic_tasks t join clinics c on c.id=t.target_id join app_users u on u.id=t.assigned_to
          join appointments a on a.id=t.appointment_id join clinics src on src.id=a.clinic_id join patients pt on pt.id=a.patient_id
          where ((c.hospital_id=:h and (not :restricted or t.assigned_to=:u or
           (not :doctor and exists(select 1 from clinic_staff where clinic_id=c.id and staff_id=:u))))
           or (a.hospital_id=:h and t.created_by=:u)) and (:clinical or t.kind='Follow-up')
          """+(cid==null?"":" and (c.id=:c or src.id=:c)")+" order by t.due,t.id",p);
    }
    public int pending(GovCarePrincipal a){
        var p=params(a);
        return ((Number)db.required("""
          select count(*) total from clinic_tasks t join clinics c on c.id=t.target_id where
          """+SCOPE+" and t.state in ('Pending','Accepted') and t.assigned_to=:u",p,"Unknown task count.").get("total")).intValue();
    }

    Map<String,Object> appointment(GovCarePrincipal a,UUID key,boolean lock){
        var p=params(a);p.put("key",key);
        return db.required(FIELDS+JOINS+SCOPE+OWN+" and a.id=:key "+(lock?" for update of a":""),p,"Clinic booking unavailable.");
    }
    public Map<String,Object> detail(GovCarePrincipal a,UUID key){
        var r=appointment(a,key,false);
        require(doctor(a)||nurse(a)||monitor(a));
        var pid=(UUID)r.get("patient_id");var p=params(a);p.putAll(args("p",pid,"key",key,"n",r.get("consultation_id")));
        var out=db.required("""
          select pt.date_of_birth,pt.gender,pt.allergies,pt.chronic_diseases,a.reason,a.clinic_vitals,a.clinic_vitals_at
          from patients pt join appointments a on a.patient_id=pt.id where a.id=:key and pt.id=:p and pt.hospital_id=:h
          """,p,"Patient not found.");
        out.put("row",r);
        log(a,"clinic_record_opened",key,(UUID)r.get("clinic_id"));
        if(nurse(a))return out;
        access.requireClinical(a,pid);
        p.put("visit",r.get("visit_id"));
        out.put("readOnly",monitor(a));
        if(r.get("consultation_id")!=null){
            out.put("note",consult.get(a,r.get("consultation_id").toString()));
            if(doctor(a))out.put("versions",db.list("select revision,recorded_at,snapshot from clinic_revisions where consultation_id=:n order by revision desc limit 25",p));
        }
        out.put("history",db.list("""
          select c.id,c.started_at,c.diagnosis,c.icd10_code,c.treatment_plan,c.current_medications,c.clinical_notes,u.full_name from consultations c
          join app_users u on u.id=c.doctor_id where c.hospital_id=:h and c.patient_id=:p and c.workflow_status='completed'
          order by c.started_at desc limit 12
          """,p));
        if(has(a,"LAB_REQUEST_VIEW")){
            out.put("results", db.list("""
              select l.test_type,l.workflow_status,l.instructions,l.priority,l.id,l.created_at,
                     x.numeric_result,x.text_result,x.unit,x.reference_range,x.verified_at
              from lab_requests l join lab_results x on x.lab_request_id=l.id and x.hospital_id=l.hospital_id
                and x.patient_id=l.patient_id
              where l.hospital_id=:h and l.patient_id=:p and l.workflow_status in ('verified','released','reviewed')
                and x.verified_at is not null order by x.verified_at desc limit 10
              """,p));
        }
        if(has(a,"PRESCRIPTION_VIEW")){
            out.put("medications",db.list("""
              select rx.id,rx.prescription_no,rx.dispensed_at,rx.pharmacy_status,
                string_agg(concat_ws(' ',pi.medicine_name,
                case when right(lower(trim(pi.medicine_name)),length(trim(pi.strength))) <> lower(trim(pi.strength)) then pi.strength end,
                pi.dosage,pi.route,pi.frequency,pi.duration),', ' order by pi.id) medicines
              from prescriptions rx join prescription_items pi on pi.prescription_id=rx.id
              where rx.patient_id=:p and rx.hospital_id=:h and rx.dispensed_at is not null
                and rx.pharmacy_status in ('dispensed','partially_dispensed') and pi.status='completed'
              group by rx.id order by rx.dispensed_at desc limit 5
              """,p));
        }
        out.put("orders",orders(a,p));
        out.put("tests",db.list("""
          select test_type name,workflow_status,created_at from lab_requests where hospital_id=:h and patient_id=:p
          union all select imaging_type,workflow_status,created_at from radiology_requests where hospital_id=:h and patient_id=:p
          order by created_at desc limit 20
          """,p));
        out.put("labs",db.list("""
          select * from (select feature_key,display_name,normalized_value,normalized_unit,source_type,status,effective_at,
             row_number() over(partition by feature_key order by effective_at desc nulls last, created_at desc) pos
             from clinical_observations where hospital_id=:h and patient_id=:p and normalized_value is not null) x
             where pos<=2 order by feature_key,pos
          """,p));
        out.put("assessments",db.list("""
          select r.id,r.review_status,r.created_at,r.suggested_ckd_stage,r.suggested_icd_code,r.model_version,r.risk_category,
          r.encounter_id,u.full_name reviewer,r.reviewed_at
          from ai_assessments r left join app_users u on u.id=r.reviewed_by where r.hospital_id=:h and r.patient_id=:p
          and r.assessment_type='CKD_RISK_ASSESSMENT' order by r.created_at desc limit 12
          """,p));
        out.put("decisions",db.list("""
          select d.id,d.assessment_id,d.decision,d.comments,d.next_review,d.recorded_at,u.full_name,d.registration_no
          from clinic_review_decisions d join app_users u on u.id=d.author
          where d.consultation_id=:n order by d.recorded_at desc
          """,p));
        return out;
    }
    // Orders can also arrive through the general doctor workspace. A clinic visit
    // must still belong to the signed-in doctor and be open at submission time.
    static void requireOrderAccess(SqlSupport db,GovCarePrincipal a,String patient,String visit,String consultation){
        if(visit==null&&consultation==null)return;
        var p=args("h",a.hospitalId(),"p",patient,"v",visit,"n",consultation,"u",a.id());
        var clinics=db.list("""
            select (a.patient_id=cast(:p as uuid) and a.doctor_id=:u
               and q.visit_id=cast(:v as uuid) and q.queue_status='checking'
               and a.workflow_status not in ('completed','cancelled','no_show')
               and exists(select 1 from clinic_staff s where s.clinic_id=a.clinic_id and s.staff_id=:u)
               and exists(select 1 from consultations n where n.id=cast(:n as uuid) and n.visit_id=q.visit_id
                  and n.patient_id=a.patient_id and n.hospital_id=a.hospital_id and n.doctor_id=:u
                  and n.workflow_status not in ('completed','cancelled'))) allowed
            from opd_queue q join appointments a on a.id=q.appointment_id and a.queue_id=q.id
            where a.hospital_id=:h and a.clinic_id is not null and
              (q.visit_id=cast(:v as uuid) or q.visit_id=(select visit_id from consultations where id=cast(:n as uuid)))
            for update of a
            """,p);
        if(!clinics.isEmpty())require("doctor".equals(a.role())&&has(a,"CONSULTATION_UPDATE")&&has(a,"PATIENT_VIEW_CLINICAL")
            &&clinics.size()==1&&Boolean.TRUE.equals(clinics.get(0).get("allowed")));
    }

    // Filter all three queues by the same encounter, including for network-wide readers.
    private List<Map<String,Object>> orders(GovCarePrincipal a,Map<String,Object> p){
        List<Map<String,Object>> rows=new ArrayList<>();
        if(p.get("n")==null||p.get("visit")==null)return rows;
        if(has(a,"LAB_REQUEST_VIEW"))rows.addAll(db.list("""
          select l.id,'Laboratory' department,l.test_type name,l.workflow_status status,l.created_at,l.priority,
            l.instructions,l.clinical_reason, x.numeric_result,x.text_result,x.unit,x.reference_range,x.verified_at
          from lab_requests l left join lateral (
            select * from lab_results x where x.lab_request_id=l.id and x.hospital_id=:h and x.patient_id=:p
              and x.verified_at is not null and l.workflow_status in ('verified','released','reviewed')
              order by x.verified_at desc limit 1
          ) x on true
          where l.hospital_id=:h and l.patient_id=:p and l.visit_id=:visit and l.consultation_id=:n
          order by l.created_at desc
          """,p));
        if(has(a,"RADIOLOGY_REQUEST_VIEW"))rows.addAll(db.list("""
          select id,'Radiology' department,imaging_type name,workflow_status status,created_at,priority
          from radiology_requests where hospital_id=:h and patient_id=:p and visit_id=:visit and consultation_id=:n
          order by created_at desc
          """,p));
        if(has(a,"PRESCRIPTION_VIEW"))rows.addAll(db.list("""
          select rx.id,'Pharmacy' department,rx.prescription_no name,coalesce(rx.pharmacy_status,rx.workflow_status) status,
            rx.created_at,rx.priority,rx.pharmacy_verified_at,rx.dispensed_at,
            string_agg(concat_ws(' ',pi.medicine_name,
                case when right(lower(trim(pi.medicine_name)),length(trim(pi.strength))) <> lower(trim(pi.strength)) then pi.strength end,
                pi.dosage,pi.route,pi.frequency,pi.duration,
              '×',pi.quantity,pi.instructions),', ' order by pi.id) medicines
          from prescriptions rx left join prescription_items pi on pi.prescription_id=rx.id
          where rx.hospital_id=:h and rx.patient_id=:p and rx.visit_id=:visit and rx.consultation_id=:n
          group by rx.id order by rx.created_at desc
          """,p));
        return rows;
    }
    @org.springframework.scheduling.annotation.Scheduled(cron="0 0 * * * *",zone="Asia/Colombo")
    @Transactional
    public void dueReminders(){
        db.update("""
          with due as (
            insert into clinic_task_reminders(task_id)
            select id from clinic_tasks where due<=(now() at time zone 'Asia/Colombo')::date
            and state in ('Accepted','Pending') on conflict do nothing returning task_id)
          insert into notifications(hospital_id,target_user_id,title,message,module,action_url)
          select c.hospital_id,t.assigned_to,'Clinic follow-up due','Open Clinics to review your due tasks.','clinics','/clinics'
          from due join clinic_tasks t on t.id=due.task_id join clinics c on c.id=t.target_id
          """,Map.of());
    }
    @Transactional
    public UUID next(GovCarePrincipal a,UUID cid){
        require(manage(a));var p=params(a);p.put("c",cid);p.put("day",LocalDate.now(ZONE));
        var key=(UUID)db.required("""
          select a.id from appointments a join clinics c on c.id=a.clinic_id join opd_queue q on q.id=a.queue_id
          where q.queue_status='waiting' and (a.scheduled_at at time zone 'Asia/Colombo')::date=:day and
          """+SCOPE+OWN+(cid==null?"":" and c.id=:c ")+"""
          order by a.priority desc, a.checked_in_at,a.id limit 1 for update of a skip locked
          """,p,"No patient waiting.").get("id");
        action(a,key,"call",Map.of());return key;
    }
    @Transactional
    public void action(GovCarePrincipal a,UUID key,String action,Map<String,Object> b){
        var r=appointment(a,key,true);
        UUID cid=(UUID)r.get("clinic_id"),pid=(UUID)r.get("patient_id");
        String state=value(r,"state"),qid=value(r,"queue_id");
        var p=params(a);p.putAll(args("key",key,"c",cid,"p",pid,"q",r.get("queue_id"),"visit",r.get("visit_id"),"n",r.get("consultation_id")));
        boolean waiting=Set.of("waiting","called","paused").contains(state),scheduled=Set.of("scheduled","confirmed").contains(state);
        boolean started="in-consultation".equals(state);
        if(!qid.isBlank())db.required("select id from opd_queue where id=:q and hospital_id=:h and appointment_id=:key for update",p,"Queue unavailable.");
        switch(action){
            case "remind" -> {require(book(a));check(scheduled,"Only scheduled appointments can be reminded.");notifyPatient(p);}
            case "check-in" -> {
                require(manage(a));check(scheduled,"Already checked in or closed.");
                check(((java.sql.Timestamp)r.get("scheduled_at")).toInstant().atZone(ZONE).toLocalDate().equals(LocalDate.now(ZONE)),"Check in on the appointment date.");
                appointments.checkIn(a,key.toString());
            }
            case "cancel","missed" -> {
                require(has(a,"APPOINTMENT_UPDATE"));check(scheduled||waiting,"Cannot cancel after consultation starts.");
                if(waiting) {
                    db.update("update opd_queue set queue_status='no_show',no_show_at=now(),updated_by=:u,version=version+1 where id=:q",p);
                    db.update("update visits set status='cancelled',workflow_status='cancelled',updated_by=:u where id=:visit",p);
                }
                appointments.updateStatus(a,key.toString(),Map.of("status",action.equals("cancel")?"cancelled":"no_show"));
            }
            case "call","recall","resume" -> {
                require(manage(a));check(waiting,"Patient is not in queue.");
                queue.transition(a,qid,action.equals("resume")?"return-waiting":action);
            }
            case "hold" -> {
                require(manage(a));check(waiting,"Not waiting.");
                db.update("update opd_queue set queue_status='paused',paused_at=now(),updated_by=:u,version=version+1 where id=:q",p);
                db.update("update visits set workflow_status='paused',updated_by=:u where id=:visit",p);
            }
            case "priority" -> {
                require(nurse(a)||doctor(a));check(waiting,"Priority can only change while waiting.");
                var priority=text(b,"priority",12);check(Set.of("routine","urgent","stat","critical").contains(priority),"Invalid priority.");
                p.put("priority",priority);
                db.update("update appointments set priority=cast(:priority as priority_level),updated_by=:u where id=:key",p);
                db.update("update opd_queue set priority=cast(:priority as priority_level),updated_by=:u,version=version+1 where id=:q",p);
                db.update("update visits set priority=cast(:priority as priority_level),updated_by=:u where id=:visit",p);
            }
            case "transfer" -> {
                require(has(a,"QUEUE_MANAGE"));check(waiting||scheduled,"Reassign before consultation.");
                p.put("d",id(b.get("doctor")));assigned(p);
                if(waiting)queue.assignClinic(a,qid,Map.of("doctorUuid",p.get("d")));
                db.update("update appointments set doctor_id=:d,updated_by=:u where id=:key",p);
            }
            case "vitals" -> {
                require(nurse(a)||doctor(a));check(waiting||(started&&doctor(a)),"Record nursing observations before starting consultation.");
                if(started)access.requireClinicalWrite(a,pid);
                var vitals=new LinkedHashMap<String,String>();
                for(String k:List.of("systolic","diastolic","pulse","temperature","weight","height","spo2")){
                    var s=value(b,k);if(s.isEmpty())continue;
                    check(s.matches("[0-9]{1,4}([.][0-9]{1,2})?")&&Double.parseDouble(s)>0,"Check "+k+".");vitals.put(k,s);
                }
                check(!vitals.isEmpty(),"Enter a measurement.");
                p.put("data",json.write(vitals));
                check(db.update("update appointments set clinic_vitals=cast(:data as jsonb),clinic_vitals_at=now(),clinic_vitals_by=:u,updated_by=:u where id=:key and clinic_vitals_at is null",p)==1,"Observations already recorded. Review them in consultation.");
            }
            case "start" -> {
                require(doctor(a)&&has(a,"CONSULTATION_CREATE"));check(Set.of("called","waiting").contains(state),"Call or resume the patient first.");
                access.requireClinicalWrite(a,pid);queue.start(a,qid);
            }
            case "draft","finalize" -> {
                require(doctor(a));access.requireClinicalWrite(a,pid);
                check(started&&p.get("n")!=null,"No active consultation.");
                boolean finish=action.equals("finalize");
                if(finish){require(has(a,"CONSULTATION_COMPLETE"));text(b,"clinicalNotes",10000);}
                db.required("select id from consultations where id=:n and hospital_id=:h and doctor_id=:u and visit_id=:visit and workflow_status not in ('completed','cancelled') for update",p,"Consultation closed.");
                var revision=db.required("select coalesce(max(revision),0) rev from clinic_revisions where consultation_id=:n",p,"Missing revision.").get("rev");
                check(revision.toString().equals(value(b,"revision")),"Notes changed in another workspace. Refresh before editing.");
                var safe=new HashMap<String,Object>();
                for(String k:List.of("chiefComplaint","history","allergyReview","currentMedications","examination","diagnosis","icd10Code","clinicalNotes","treatmentPlan","followUpInstructions","followUpDate","completionOverrideReason")){
                    if(b.containsKey(k)){check(value(b,k).length()<=10000,"Note too long.");safe.put(k,value(b,k));}
                }
                if(!value(safe,"followUpDate").isEmpty())LocalDate.parse(value(safe,"followUpDate"));
                safe.put("workflowStatus","active");safe.put("queueUuid",qid);
                consult.update(a,p.get("n").toString(),safe,finish);
            }
            case "interpret" -> {
                require(doctor(a)&&started&&Boolean.TRUE.equals(r.get("ckd")));access.requireClinicalWrite(a,pid);
                check(id(b.get("assessment")).equals(r.get("assessment_id")),"Refresh to review the most recent clinic assessment.");
                p.putAll(args("assessment",r.get("assessment_id"),"decision",text(b,"decision",50),"comments",text(b,"comments",2000),
                        "next",value(b,"next").isBlank()?null:LocalDate.parse(value(b,"next"))));
                check(p.get("next")==null||!((LocalDate)p.get("next")).isBefore(LocalDate.now(ZONE)),"Select today or later.");
                check(db.update("""
                  insert into clinic_review_decisions(assessment_id,consultation_id,author,registration_no,decision,comments,next_review)
                  select r.id,n.id,u.id,u.professional_registration_no,:decision,:comments,:next from ai_assessments r
                  join consultations n on n.visit_id=r.encounter_id and n.patient_id=r.patient_id and n.hospital_id=r.hospital_id
                  join app_users u on u.id=n.doctor_id and u.hospital_id=n.hospital_id
                  where r.id=:assessment and r.encounter_id=:visit and r.hospital_id=:h and r.patient_id=:p and n.id=:n
                  and u.id=:u and n.workflow_status not in ('completed','cancelled')
                  """,p)==1,"Consultation closed. Refresh to review.");
            }
            case "task" -> {
                require(doctor(a));access.requireClinicalWrite(a,pid);check(started||state.equals("completed"),"Open a consultation first.");
                String kind=text(b,"kind",32);
                check(Set.of("Referral","Follow-up","CKD reassessment","Repeat tests").contains(kind),"Invalid task.");
                LocalDate due=LocalDate.parse(value(b,"due"));check(!due.isBefore(LocalDate.now(ZONE)),"Select today or later.");
                p.putAll(args("target",id(b.get("target")),"due",due,"kind",kind,"note",text(b,"note",2000)));
                var target=db.required("select c.hospital_id,c.consultant_id from clinics c join app_users u on u.id=c.consultant_id and u.status='active' where c.id=:target and "+ENABLED,p,"Target clinic unavailable.");
                boolean remote=!target.get("hospital_id").equals(a.hospitalId());
                require(!remote||(kind.equals("Referral")&&has(a,"INTER_HOSPITAL_TRANSFER_CREATE")));
                p.put("to",target.get("consultant_id"));p.put("dest",target.get("hospital_id"));
                db.update("insert into clinic_tasks(appointment_id,kind,due,target_id,assigned_to,note,created_by) values(:key,:kind,:due,:target,:to,:note,:u)",p);
                db.update("""
                  insert into notifications(hospital_id,target_user_id,title,message,module,action_url,created_by)
                  values(:dest,:to,'Clinic task','A clinic request needs review.','clinics','/clinics',:u)
                  """,p);
            }
            default -> throw ApiException.badRequest("Unsupported clinic action.");
        }
        log(a,"clinic_"+action,key,cid);
    }

    @Transactional
    public void resolve(GovCarePrincipal a,UUID task,String state){
        require(doctor(a));
        check(Set.of("Accepted","Completed","Cancelled").contains(state),"Invalid task state.");
        var p=params(a);p.put("task",task);p.put("state",state);
        var key=db.required("""
          update clinic_tasks t set state=:state,updated_at=now() from clinics c
          where t.id=:task and c.id=t.target_id and c.hospital_id=:h and t.assigned_to=:u
          and exists(select 1 from clinic_staff where clinic_id=c.id and staff_id=:u)
          and (t.state='Pending' and :state in ('Accepted','Cancelled') or t.state='Accepted' and :state in ('Completed','Cancelled'))
          returning t.target_id
          """,p,"Task changed or is unavailable.");
        log(a,"task_"+state,task,(UUID)key.get("target_id"));
    }
}
