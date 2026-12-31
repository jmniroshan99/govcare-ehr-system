-- New writes only. Historical payloads are also filtered at read time.
alter table audit_logs
 add column staff_name text, add column employee_no text, add column department_id uuid,
 add column ward_id uuid, add column patient_ref uuid, add column encounter_ref uuid,
 add column session_ref text, add column correlation_id uuid, add column related_id uuid,
 add column outcome text not null default 'success' check(outcome in ('success','failed','denied')),
 add column failure text, add column risk int not null default 0 check(risk between 0 and 4),
 add column reason text;
alter table audit_logs alter column correlation_id set default gen_random_uuid();
create index audit_related on audit_logs(related_id) where related_id is not null;
create index audit_anon_time on audit_logs(ip_address,created_at desc) where actor_id is null;
create index audit_time on audit_logs(created_at desc,id);
create index audit_staff_time on audit_logs(actor_id,created_at desc);
create index audit_patient_time on audit_logs(patient_ref,created_at);
create index audit_entity_time on audit_logs(entity_id,created_at);
create index audit_session on audit_logs(session_ref);
create index audit_incident on audit_logs(hospital_id,created_at desc) where risk>=2;
create index audit_module_time on audit_logs(module,created_at desc);
create index audit_login_sessions on login_activities(user_id,login_time desc) where logout_status='active';
alter table login_activities add column expires_at timestamptz;

create table audit_reviews(
 id bigint generated always as identity primary key,
 event_id uuid not null references audit_logs,
 reviewer uuid not null, assigned_to uuid,
 state text not null check(state in ('acknowledged','assigned','investigating','escalated','resolved')),
 created_at timestamptz not null default clock_timestamp()
);
create index audit_review_latest on audit_reviews(event_id,id desc);
create table audit_policy(
 singleton boolean primary key default true check(singleton),
 window_minutes int not null default 10 check(window_minutes between 1 and 1440),
 failed_logins int default 5, denials int default 3, volume int default 200,
 downloads int default 20, changes int default 10, failures int default 5,
 sessions int default 4, night_start int, night_end int, archive_days int check(archive_days>=1)
);
insert into audit_policy default values;
create table audit_archive (like audit_logs including constraints, archived_at timestamptz default now(), primary key(id));
create function audit_immutable() returns trigger language plpgsql as $$
begin
 raise exception 'Audit history is append only';
end $$;
-- Immutable historical references survive later deletion of a staff or hospital row.
alter table audit_logs drop constraint if exists audit_logs_actor_id_fkey, drop constraint if exists audit_logs_hospital_id_fkey;
create trigger immutable_history before update or delete or truncate on audit_logs for each statement execute function audit_immutable();
create trigger immutable_reviews before update or delete or truncate on audit_reviews for each statement execute function audit_immutable();
create trigger immutable_archive before update or delete or truncate on audit_archive for each statement execute function audit_immutable();

create function audit_safe(payload jsonb) returns jsonb language sql immutable as $$
 select coalesce(jsonb_object_agg(key,value),'{}'::jsonb) from jsonb_each_text(
 case when jsonb_typeof(payload)='object' then payload else '{}'::jsonb end)
 where key in ('status','role','workflow_status','workflowStatus','priority','queue_status','pharmacy_status',
 'departmentId','wardId','hospitalId','bedId','assessmentId','release_status','document_status','active','mfaEnabled')
 and value ~ '^[a-zA-Z0-9_-]{1,48}$'
$$;
create function audit_enrich() returns trigger language plpgsql as $$
declare
 cfg audit_policy; start_at timestamptz; hits record; local_hour int; meta jsonb; source_table text;
begin
 if new.actor_id is not null then
  select case when u.role::text not in ('guardian','patient') then u.full_name end,
  case when u.role::text not in ('guardian','patient') then u.employee_no end,coalesce(new.department_id,
  case when u.hospital_id=new.hospital_id then u.department_id end)
  into new.staff_name,new.employee_no,new.department_id from app_users u where u.id=new.actor_id;
 end if;
 if new.entity_type='monitor_assignments' then
  select hospital_id into new.hospital_id from monitor_assignments where id=new.entity_id;
 end if;
 if new.entity_type='wards' then new.ward_id:=new.entity_id; end if;
 if new.entity_type='patients' then new.patient_ref:=new.entity_id; end if;
 if new.entity_type='visits' then new.encounter_ref:=new.entity_id; end if;
 source_table:=case when new.entity_type in ('admissions','opd_queue','consultations','prescriptions','lab_requests',
 'radiology_requests','lab_results','radiology_reports','visits','appointments','clinical_reports','patient_documents',
 'lab_blood_reports','ai_predictions','monitor_assignments') then new.entity_type end;
 if source_table is not null and new.entity_id is not null then
  execute format('select to_jsonb(t) from %I t where id=$1 and hospital_id=$2',source_table)
    into meta using new.entity_id,new.hospital_id;
  new.patient_ref:=coalesce(new.patient_ref,(meta->>'patient_id')::uuid);
  new.encounter_ref:=coalesce(new.encounter_ref,(meta->>'visit_id')::uuid,(meta->>'encounter_id')::uuid);
  new.related_id:=coalesce(new.related_id,(meta->>'lab_request_id')::uuid,(meta->>'radiology_request_id')::uuid);
  if new.entity_type='monitor_assignments' then
   new.department_id:=(meta->>'department_id')::uuid;
  end if;
  new.ward_id:=coalesce(new.ward_id,(meta->>'ward_id')::uuid);
 end if;
 new.before_state:=audit_safe(new.before_state);
 new.after_state:=audit_safe(new.after_state);
 if new.action in ('task_overdue','task_escalated') and new.module='workflow_monitor' then
  new.risk:=case when new.action='task_escalated' then 3 else 2 end;
  new.reason:='Workflow deadline exceeded – check task ownership and next action';return new;
 end if;
 if new.module='client_telemetry' then new.risk:=1; return new; end if;
 if new.action='access_denied'  then new.outcome:='denied'; end if;
 if new.action ~* '(failed|failure|error)$' then new.outcome:='failed'; end if;
 select * into cfg from audit_policy;
 start_at:=new.created_at-make_interval(mins=>cfg.window_minutes);
 local_hour:=extract(hour from new.created_at at time zone 'Asia/Colombo');
 select count(*) total,count(*) filter(where outcome='denied') denials,
 count(*) filter(where outcome='failed') failures,count(*) filter(where action='login_failed') logins,
 count(*) filter(where action ~* 'download|export|print') downloads,
 count(*) filter(where entity_id=new.entity_id and action ~* 'update|edit|modif|patch|save') changes
 into hits from audit_logs where created_at between start_at and new.created_at
 and (actor_id=new.actor_id or (new.actor_id is null and actor_id is null and ip_address=new.ip_address))
 and hospital_id is not distinct from new.hospital_id and module<>'client_telemetry';
 if new.action='login_failed' and hits.logins+1>=cfg.failed_logins then
  new.risk:=4; new.reason:='Repeated failed logins';
 elsif new.outcome='denied' and hits.denials+1>=cfg.denials then
  new.risk:=4; new.reason:='Repeated access violations';
 elsif new.action ~* 'role_changed|permission|password_reset' or
 (new.before_state ? 'role' and new.after_state ? 'role' and new.before_state->>'role'<>new.after_state->>'role') then
  new.risk:=3; new.reason:='Sensitive account change';
 elsif new.outcome='denied' then
  new.risk:=3; new.reason:='Access denied – check permissions and assigned scope';
 elsif new.action ~* 'download|export|print' and hits.downloads+1>=cfg.downloads then
  new.risk:=3; new.reason:='Frequent downloads or exports';
 elsif new.action='login' and (select count(*) from login_activities where user_id=new.actor_id
 and logout_status='active' and expires_at>now())>=cfg.sessions then
  new.risk:=3; new.reason:='Concurrent sessions';
 elsif new.action ~* 'update|edit|modif|patch|save' and hits.changes+1>=cfg.changes then
  new.risk:=3; new.reason:='Repeated changes to one record';
 elsif new.outcome='failed' and hits.failures+1>=cfg.failures then
  new.risk:=3; new.reason:='Repeated failed operations';
 elsif new.outcome='failed' then
  new.risk:=2; new.reason:='Failed operation';
 elsif hits.total+1>=cfg.volume then
  new.risk:=2; new.reason:='High activity volume';
 elsif (local_hour>=cfg.night_start or local_hour<cfg.night_end) and cfg.night_start>cfg.night_end then
  new.risk:=2; new.reason:='Activity outside configured hours';
 elsif new.action ~* 'download|print|export' then new.risk:=1;
 end if;
 if new.reason is not null then new.reason:=new.reason||' · '||cfg.window_minutes||' min review window'; end if;
 return new;
end $$;
create trigger enrich_event before insert on audit_logs for each row execute function audit_enrich();

create function audit_session_event() returns trigger language plpgsql as $$
begin
 if tg_op='INSERT' or (old.logout_time is null and new.logout_time is not null) then
  insert into audit_logs(hospital_id,actor_id,actor_role,module,action,entity_type,entity_id,session_ref,ip_address,device_info,outcome,failure)
  values(new.hospital_id,new.user_id,new.role,'authentication',
   case when tg_op='UPDATE' then case when new.logout_status='timed_out' then 'session_expired' else 'logout' end
        when new.login_status='failed' then 'login_failed' else 'login' end,
   'login_activities',new.id,new.session_id,new.ip_address,left(new.device_browser,180),
   case when new.login_status='failed' then 'failed' else 'success' end,new.failure_reason);
 end if;
 return new;
end $$;
create trigger capture_session after insert or update of logout_time on login_activities
for each row execute function audit_session_event();

-- Approved workflow deadlines are opt-in. Operational records stay authoritative.
create table monitor_deadlines(
 hospital_id uuid references hospitals, workflow text not null, due_minutes int not null check(due_minutes>0),
 escalate_minutes int check(escalate_minutes>=due_minutes), primary key(hospital_id,workflow)
);
create table monitor_assignments(
 id uuid primary key default gen_random_uuid(), hospital_id uuid not null references hospitals,
 department_id uuid, ward_id uuid, assignee uuid not null references app_users, assigned_role user_role not null,
 workflow text not null check(workflow in ('nursing care','document acknowledgement','follow up','discharge','stock review','administration','technical review')),
 state text not null default 'pending' check(state in ('pending','in progress','completed','failed','requires review','escalated')),
 priority priority_level not null default 'routine', created_by uuid not null, created_at timestamptz not null default now(),
 updated_at timestamptz not null default now(), due_at timestamptz, completed_at timestamptz
);
create index assignment_owner on monitor_assignments(hospital_id,assignee,state);
create table monitor_confirmations(
 source_id uuid not null, kind text not null check(kind in ('ack','followup')), hospital_id uuid not null,
 source_time timestamptz not null, confirmed_by uuid not null, confirmed_at timestamptz not null default now(),
 primary key(source_id,kind,source_time)
);
create unique index audit_task_notice on audit_logs(entity_id,action) where module='workflow_monitor';
create index monitor_due_followups on consultations(hospital_id,doctor_id,follow_up_date) where follow_up_date is not null;
create index monitor_due_documents on document_department_access(department_id,document_id) where revoked_at is null;
create view monitor_work as
with source(id,hospital_id,department_id,ward_id,owner_id,owner_role,workflow,stage,priority,created_at,updated_at,completed_at,explicit_due,next_action,kind,requester) as (
 select id,hospital_id,department_id,ward_id,assignee,assigned_role::text,workflow,state,priority::text,created_at,updated_at,completed_at,due_at,'Update assigned work','assigned',created_by
 from monitor_assignments
 union all
 select g.id,d.hospital_id,g.department_id,null,c.confirmed_by,null,'document acknowledgement',
 case when c.confirmed_at is null then 'pending' else 'completed' end,'routine',g.granted_at,
 coalesce(c.confirmed_at,g.granted_at),c.confirmed_at,null,'Confirm departmental receipt','ack',g.granted_by
 from document_department_access g join patient_documents d on d.id=g.document_id
 left join monitor_confirmations c on c.source_id=g.id and c.kind='ack' and c.source_time=g.granted_at
 where g.access_type='VIEW' and g.revoked_at is null and (g.expires_at is null or g.expires_at>now())
 and d.archived_at is null and d.document_status='VERIFIED'
 union all
 select s.id,s.hospital_id,null,null,s.doctor_id,'doctor','follow up',
 case when c.confirmed_at is null then 'pending' else 'completed' end,'routine',s.completed_at,
 coalesce(c.confirmed_at,s.updated_at),c.confirmed_at,(s.follow_up_date+1)::timestamp at time zone 'Asia/Colombo',
 'Confirm follow-up completion','followup',s.doctor_id
 from consultations s left join monitor_confirmations c on c.source_id=s.id and c.kind='followup'
 and c.source_time=s.completed_at where s.follow_up_date is not null and s.completed_at is not null and s.status not in ('deleted','cancelled')
 union all
 select id,hospital_id,department_id,null,doctor_id,'doctor','OPD queue',queue_status,priority::text,created_at,updated_at,completed_at,null,
 case when doctor_id is null then 'Assign clinician' when queue_status='checking' then 'Finish consultation' else 'Call patient' end,'queue',doctor_id
 from opd_queue where queue_status not in ('cancelled','no_show')
 union all
 select id,hospital_id,department_id,null,null,'receptionist','appointment',workflow_status,priority::text,created_at,updated_at,checked_in_at,scheduled_at,'Check in patient','appointment',doctor_id
 from appointments where workflow_status not in ('cancelled','no_show') and status not in ('deleted','cancelled')
 union all
 select id,hospital_id,null,null,doctor_id,'doctor','consultation',workflow_status,'routine',created_at,updated_at,completed_at,null,'Complete consultation','consultation',doctor_id
 from consultations where status not in ('deleted','cancelled')
 union all
 select id,hospital_id,null,null,case when workflow_status in ('verified','released','reviewed') then requested_by end,
 case when workflow_status in ('verified','released','reviewed') then 'doctor' else 'lab_technician' end,
 'laboratory',workflow_status,priority::text,created_at,updated_at,reviewed_at,null,
 case workflow_status when 'ordered' then 'Collect sample' when 'sample_collected' then 'Receive sample'
 when 'received' then 'Enter result' when 'result_entered' then 'Verify result' else 'Review result' end,'lab',requested_by
 from lab_requests where status not in ('deleted','cancelled') and workflow_status<>'cancelled'
 union all
 select id,hospital_id,null,null,case when workflow_status in ('verified','released','reviewed') then requested_by end,
 case when workflow_status in ('verified','released','reviewed') then 'doctor' else 'radiology_technician' end,
 'radiology',workflow_status,priority::text,created_at,updated_at,reviewed_at,null,
 case when workflow_status in ('verified','released') then 'Review report' when workflow_status='report_drafted' then 'Verify report' else 'Complete imaging and report' end,'radiology',requested_by
 from radiology_requests where status not in ('deleted','cancelled') and workflow_status<>'cancelled'
 union all
 select id,hospital_id,null,null,case when workflow_status in ('draft','signed') then doctor_id end,
 case when workflow_status in ('draft','signed') then 'doctor' else 'pharmacist' end,
 'prescription',workflow_status,priority::text,created_at,updated_at,
 case when workflow_status not like '%partial%' then dispensed_at end,null,
 case workflow_status when 'draft' then 'Sign prescription' when 'signed' then 'Send to pharmacy' when 'verified' then 'Dispense medicine'
 when 'rejected' then 'Review rejection' else 'Check pharmacy status' end,'rx',doctor_id
 from prescriptions where status not in ('deleted','cancelled')
 union all
 select a.id,a.hospital_id,w.department_id,a.ward_id,w.ward_manager_id,'ward_manager','admission',
 case when a.discharged_at is not null then 'discharged' when a.bed_id is null then 'awaiting bed' else 'admitted' end,
 a.priority::text,a.created_at,a.updated_at,a.discharged_at,null,
 case when a.bed_id is null then 'Allocate bed' else 'Monitor ward stay' end,'ward',a.consultant_id
 from admissions a left join wards w on w.id=a.ward_id and w.hospital_id=a.hospital_id where a.status not in ('deleted','cancelled')
 union all
 select c.id,c.hospital_id,null,null,null,null,'clinical PDF',lower(c.workflow_status),'routine',c.created_at,c.updated_at,
 (select max(v.created_at) from clinical_pdf_verifications v where v.report_id=c.id and v.hospital_id=c.hospital_id),null,
 case when c.workflow_status='EXTRACTION_FAILED' then 'Check extraction failure' else 'Review extracted data' end,'pdf',c.uploaded_by
 from clinical_reports c where c.source_type ilike '%pdf%' or c.mime_type='application/pdf'
), timed as (
 select s.*,coalesce(s.explicit_due,s.created_at+make_interval(mins=>d.due_minutes)) due_at,
 coalesce(s.explicit_due,s.created_at+make_interval(mins=>d.due_minutes))
 +make_interval(mins=>d.escalate_minutes-d.due_minutes) escalate_at,
 case when s.completed_at is not null or stage in ('completed','reviewed','discharged','clinical_data_verified','dispensed') then 'completed'
 when stage in ('extraction_failed','failed','rejected') then 'failed'
 when stage in ('requires review','manual_review_required','result_entered','report_drafted','released','verified') then 'requires review'
 when stage='escalated' then 'escalated'
 when stage in ('pending','ordered','scheduled','draft','waiting','awaiting bed','sent_to_pharmacy','confirmed') then 'pending'
 else 'in progress' end state
 from source s left join monitor_deadlines d using(hospital_id,workflow)
)
select *,state<>'completed' and due_at<now() overdue,
 state<>'completed' and (state='escalated' or escalate_at<now()) escalated from timed;
