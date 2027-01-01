-- A recorded interpretation is distinct from the existing assessment-review acknowledgement.
create table clinic_review_decisions (
 id uuid primary key default gen_random_uuid(),
 assessment_id uuid not null references ai_assessments,
 consultation_id uuid not null references consultations,
 author uuid not null references app_users,
 registration_no text,
 decision text not null check(decision in ('Confirm findings','Request tests','Request correction','Disagree','Approve follow-up','Interpretation')),
 comments varchar(2000) not null,
 next_review date,
 recorded_at timestamptz not null default now()
);
create index clinic_review_history on clinic_review_decisions(assessment_id,recorded_at desc);
-- Notify the assigned consultant on the due day via the existing notification store.
create table clinic_task_reminders (
 task_id uuid primary key references clinic_tasks, sent_at timestamptz not null default now()
);
