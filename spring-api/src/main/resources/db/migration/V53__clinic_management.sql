-- One clinic enrolment per EHR patient. Bookings, encounters and assessments retain their original IDs.
create table clinic_categories (
 id uuid primary key default gen_random_uuid(), hospital_id uuid references hospitals,
 name text not null check(length(trim(name)) between 1 and 100)
);
create unique index clinic_category_key on clinic_categories(hospital_id,lower(name)) nulls not distinct;
insert into clinic_categories(name) values
 ('Nephrology / Renal'),('Chronic Kidney Disease (CKD)'),('CKDu'),('Dialysis Follow-up'),
 ('Renal Transplant Follow-up'),('Diabetic'),('Hypertension'),('Non-Communicable Disease (NCD)'),
 ('General Medical'),('Cardiology'),('Neurology'),('Respiratory'),('Gastroenterology'),
 ('Endocrinology'),('Dermatology'),('Rheumatology'),('Oncology'),('Urology'),('Surgical'),
 ('Orthopaedic'),('Eye'),('ENT'),('Dental'),('Paediatric'),('Antenatal'),('Gynaecology'),
 ('Mental Health'),('Geriatric'),('Nutrition'),('Rehabilitation'),('Wound Care');
create table clinic_category_settings (
 hospital_id uuid references hospitals, category_id uuid references clinic_categories,
 enabled boolean not null, primary key(hospital_id,category_id)
);
create table clinics (
 id uuid primary key default gen_random_uuid(), hospital_id uuid not null references hospitals,
 department_id uuid not null references departments, category_id uuid not null references clinic_categories,
 code varchar(15) not null, name varchar(120) not null, location varchar(180) not null,
 consultant_id uuid not null references app_users, prefix varchar(10) not null,
 active boolean not null, walk_in boolean not null, ckd boolean not null,
 version integer not null default 1, unique(hospital_id,code)
);
create table clinic_staff (
 clinic_id uuid references clinics, staff_id uuid references app_users, primary key(clinic_id,staff_id)
);
create index clinic_staff_lookup on clinic_staff(staff_id);
create table clinic_sessions (
 id uuid primary key default gen_random_uuid(), clinic_id uuid not null references clinics,
 weekday smallint not null check(weekday between 1 and 7),
 starts time not null, ends time not null, minutes int not null check(minutes between 5 and 240),
 capacity int not null check(capacity between 1 and 999), check(starts<ends),
 unique(clinic_id,weekday,starts)
);
create table clinic_closures (
 clinic_id uuid references clinics, closed_on date, reason varchar(200) not null,primary key(clinic_id,closed_on)
);
create table clinic_enrolments (
 id uuid primary key default gen_random_uuid(), clinic_id uuid not null references clinics, patient_id uuid not null references patients,
 number bigint generated always as identity unique, registered_by uuid not null references app_users,
 registered_at timestamptz not null default now(), unique(clinic_id,patient_id)
);
alter table appointments add column clinic_id uuid references clinics,
 add column clinic_session_id uuid references clinic_sessions,
 add column clinic_minutes int, add column clinic_token text,
 add column clinic_vitals jsonb, add column clinic_vitals_by uuid references app_users,
 add column clinic_vitals_at timestamptz,
 add foreign key(clinic_id,patient_id) references clinic_enrolments(clinic_id,patient_id);
create index clinic_schedule on appointments(clinic_id,scheduled_at) where clinic_id is not null;
create index clinic_doctor_schedule on appointments(hospital_id,doctor_id,scheduled_at);
create unique index clinic_token_unique on appointments(clinic_id,((scheduled_at at time zone 'Asia/Colombo')::date),clinic_token);
create index clinic_ckd_by_visit on ai_assessments(encounter_id,created_at desc) where encounter_id is not null;
create table clinic_tasks (
 id uuid primary key default gen_random_uuid(), appointment_id uuid not null references appointments,
 kind text not null check(kind in ('Referral','Follow-up','Repeat tests','CKD reassessment')),
 due date not null, target_id uuid not null references clinics, assigned_to uuid not null references app_users,
 note varchar(2000) not null, state text not null default 'Pending' check(state in ('Pending','Accepted','Completed','Cancelled')),
 created_by uuid not null references app_users, created_at timestamptz not null default now(), updated_at timestamptz not null default now()
);
create index clinic_due on clinic_tasks(target_id, due, state);
create index clinic_task_source on clinic_tasks(appointment_id);
create table clinic_revisions (
 consultation_id uuid references consultations, revision bigint generated always as identity,
 recorded_at timestamptz not null default now(), author uuid references app_users, snapshot jsonb not null,
 primary key(consultation_id,revision)
);
create function clinic_revision() returns trigger language plpgsql as $$
begin
 if exists(select 1 from visits v join appointments a on a.id=v.appointment_id
           where v.id=new.visit_id and a.clinic_id is not null) then
  insert into clinic_revisions(consultation_id,author,snapshot) values(new.id,new.updated_by,to_jsonb(new));
  if new.workflow_status='completed' then
    update appointments set workflow_status='completed',status='completed',updated_by=new.updated_by
    where id=(select appointment_id from visits where id=new.visit_id);
  end if;
 end if;
 return new;
end $$;
create trigger clinic_note_history after insert or update on consultations for each row execute function clinic_revision();

-- Serialize competing bookings across both the general and clinic appointment entry points.
create function clinic_slot_guard() returns trigger language plpgsql as $$
begin
 if new.workflow_status in ('cancelled','no_show','completed') then return new; end if;
 perform pg_advisory_xact_lock(hashtext('clinic-slots:'||new.hospital_id));
 if exists(select 1 from appointments a where a.hospital_id=new.hospital_id and a.id<>new.id
   and (a.clinic_id is not null or new.clinic_id is not null)
   and a.workflow_status not in ('cancelled','no_show','completed')
   and (a.doctor_id=new.doctor_id or a.patient_id=new.patient_id)
   and a.scheduled_at < new.scheduled_at + make_interval(mins=>coalesce(new.clinic_minutes,1))
   and a.scheduled_at + make_interval(mins=>coalesce(a.clinic_minutes,1)) > new.scheduled_at)
 then raise exception 'Clinic booking overlap' using errcode='23505'; end if;
 return new;
end $$;
create trigger clinic_booking_guard before insert or update of doctor_id,scheduled_at,workflow_status on appointments
for each row execute function clinic_slot_guard();
