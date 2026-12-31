-- R__zz_mortuary creates the operational tables before this repeatable migration.
create table if not exists mortuary_policy_history(
 revision bigint generated always as identity primary key,
 hospital_id uuid not null references hospitals, operation text not null, snapshot jsonb not null,
 recorded_at timestamptz not null default clock_timestamp(), recorded_by text not null default current_user
);
create index if not exists mortuary_policy_versions on mortuary_policy_history(hospital_id,revision desc);
insert into mortuary_policy_history(hospital_id,operation,snapshot)
 select p.hospital_id,'BASELINE',to_jsonb(p) from mortuary_policy p where not exists
 (select 1 from mortuary_policy_history v where v.hospital_id=p.hospital_id);
create or replace function mortuary_capture_policy() returns trigger language plpgsql as $$
begin
 if tg_op='UPDATE' and new.hospital_id<>old.hospital_id then raise exception 'Cannot move a hospital policy'; end if;
 insert into mortuary_policy_history(hospital_id,operation,snapshot)
 values(case when tg_op='DELETE' then old.hospital_id else new.hospital_id end,tg_op,
        case when tg_op='DELETE' then to_jsonb(old) else to_jsonb(new) end);
 return null;
end $$;
create or replace trigger mortuary_capture after insert or update or delete on mortuary_policy
 for each row execute function mortuary_capture_policy();
create or replace trigger protect_mortuary_versions before update or delete or truncate on mortuary_policy_history
 for each statement execute function mortuary_immutable();
-- Append-only routing revisions affect new tasks only, never legal authority.
create table if not exists mortuary_routing(
 revision bigint generated always as identity primary key, hospital_id uuid not null references hospitals,
 created_by uuid not null references app_users, created_at timestamptz not null default clock_timestamp(),
 officer uuid references app_users, records uuid references app_users, reminders boolean not null,
 reason text not null, request_id uuid unique not null
);
create index if not exists mortuary_routing_versions on mortuary_routing(hospital_id,revision desc);
create or replace trigger protect_mortuary_routing before update or delete or truncate on mortuary_routing
 for each statement execute function mortuary_immutable();
alter table mortuary_tasks add column if not exists reminded_at timestamptz;
create index if not exists mortuary_task_queue on mortuary_tasks(owner_role,owner_id,due_at) where completed_at is null;
create index if not exists mortuary_history on mortuary_events(hospital_id,created_at desc);
create index if not exists mortuary_tag_lookup on mortuary_cases(replace(tag::text,'-',''));
create index if not exists mortuary_dept_report on mortuary_cases(department_id,reported_at desc);
