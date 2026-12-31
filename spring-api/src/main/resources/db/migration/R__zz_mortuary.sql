-- Runs after V51 (including the divergent V51/V52 installation's audit compatibility migration).
create sequence if not exists mortuary_number;
-- No hospital is implicitly authorised to release. Provision from the signed local SOP.
create table if not exists mortuary_policy(
 hospital_id uuid primary key references hospitals, reference text not null check(length(trim(reference))>0),
 approved_by text not null, valid_until date not null, witnesses int not null check(witnesses>=0),
 required_documents text[] not null, approvers uuid[] not null check(cardinality(approvers)>0),
 legal_officers uuid[] not null, due_minutes int check(due_minutes>0),
 escalate_minutes int check(escalate_minutes>due_minutes), retention_reference text not null,
 allow_external boolean not null default false
);
create table if not exists mortuary_cases(
 id uuid primary key default gen_random_uuid(), hospital_id uuid not null references hospitals,
 patient_id uuid references patients, admission_id uuid references admissions, ward_id uuid references wards,
 bed_id uuid references beds, department_id uuid references departments, clinician_id uuid not null references app_users,
 case_no text unique, tag uuid unique not null default gen_random_uuid(), source text not null, source_ref text not null,
 reported_by uuid not null references app_users, reported_at timestamptz not null default clock_timestamp(),
 clinical text not null default 'REPORTED', custody text not null default 'WARD', release text not null default 'PENDING',
 confirmed_at timestamptz, confirmed_by uuid references app_users, death_at timestamptz,
 holder uuid references app_users, dispatched_at timestamptz, received_at timestamptz, released_at timestamptz,
 closed_at timestamptz, bed_ready_at timestamptz, legal_hold boolean not null default false,
 data jsonb not null default '{}', version int not null default 0, updated_at timestamptz not null default now()
);
create unique index if not exists mortuary_patient_once on mortuary_cases(patient_id) where clinical<>'CORRECTED';
create unique index if not exists mortuary_source_once on mortuary_cases(hospital_id,lower(source_ref)) where clinical<>'CORRECTED';
create index if not exists mortuary_register on mortuary_cases(hospital_id,reported_at desc);
create index if not exists mortuary_admission on mortuary_cases(admission_id);
create table if not exists mortuary_slots(
 id uuid primary key default gen_random_uuid(), hospital_id uuid not null references hospitals, location text not null,
 restricted boolean not null, status text not null default 'AVAILABLE', case_id uuid unique references mortuary_cases,
 cleaning_case uuid references mortuary_cases, updated_at timestamptz not null default now(), version int not null default 0,
 unique(hospital_id,location), check ((status in ('RESERVED','OCCUPIED'))=(case_id is not null)),
 check(status in ('AVAILABLE','RESERVED','OCCUPIED','CLEANING','MAINTENANCE','OUT_OF_SERVICE','RESTRICTED'))
);
create table if not exists mortuary_events(
 id uuid primary key default gen_random_uuid(), hospital_id uuid not null references hospitals,
 case_id uuid references mortuary_cases, actor uuid not null references app_users, actor_role user_role not null,
 action text not null, request_id uuid not null, details jsonb not null, created_at timestamptz not null default clock_timestamp(),
 unique(actor,request_id)
);
create index if not exists mortuary_timeline on mortuary_events(case_id,created_at);
create table if not exists mortuary_documents(
 id uuid primary key default gen_random_uuid(), case_id uuid not null references mortuary_cases,
 kind text not null, version int not null, storage_key text not null unique, checksum text not null,
 size_bytes bigint not null, original boolean not null, created_by uuid not null references app_users,
 created_at timestamptz not null default clock_timestamp(),unique(case_id,kind,version)
);
create table if not exists mortuary_property(
 id uuid primary key default gen_random_uuid(), case_id uuid not null references mortuary_cases,
 description text not null, quantity int not null check(quantity>0), collected int not null default 0,
 missing boolean not null default false, seal text not null, location text not null,
 check(collected between 0 and quantity)
);
create table if not exists mortuary_tasks(
 id uuid primary key default gen_random_uuid(), case_id uuid not null references mortuary_cases,
 workflow text not null, owner_role text not null, owner_id uuid references app_users, requester uuid not null references app_users,
 created_at timestamptz not null default clock_timestamp(), due_at timestamptz, escalate_at timestamptz,
 completed_at timestamptz, evidence uuid references mortuary_events
);
create unique index if not exists mortuary_pending on mortuary_tasks(case_id,workflow) where completed_at is null;
create or replace view mortuary_work as
 select t.id,c.hospital_id,c.department_id,c.ward_id,t.owner_id,t.owner_role,t.workflow,
 case when t.completed_at is null then 'pending' else 'completed' end stage,
 case when t.workflow in ('Identity investigation','Capacity escalation','Medical confirmation') then 'urgent' else 'routine' end priority,
 t.created_at,coalesce(t.completed_at,t.created_at) updated_at,t.completed_at,t.due_at explicit_due,
 'Open Mortuary task monitor'::text next_action,'mortuary'::text kind,t.requester,t.due_at,t.escalate_at,
 case when t.completed_at is not null then 'completed' when t.escalate_at<now() then 'escalated' else 'pending' end state,
 t.completed_at is null and t.due_at<now() overdue,t.completed_at is null and t.escalate_at<now() escalated
 from mortuary_tasks t join mortuary_cases c on c.id=t.case_id;

create or replace function mortuary_immutable() returns trigger language plpgsql as $$
begin raise exception 'Custody evidence is append only'; end $$;
create or replace trigger custody_events before update or delete or truncate on mortuary_events for each statement execute function mortuary_immutable();
create or replace trigger custody_documents before update or delete or truncate on mortuary_documents for each statement execute function mortuary_immutable();

-- Cover every admission path, including transfers initiated outside the ward UI.
create or replace function guard_mortuary_admission() returns trigger language plpgsql as $$
begin
 if exists(select 1 from mortuary_cases where patient_id=new.patient_id and clinical='CONFIRMED'
    and (custody='WARD' or new.status in ('active','pending'))) then
    raise exception 'Admission is protected by a confirmed death record' using errcode='23514';
 end if;
 return new;
end $$;
create or replace trigger protect_custody before insert or update of ward_id,bed_id,status,discharged_at on admissions
 for each row execute function guard_mortuary_admission();
