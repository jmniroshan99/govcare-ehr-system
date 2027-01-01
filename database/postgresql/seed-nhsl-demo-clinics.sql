-- Optional local demo data for the existing NHSL test accounts, after migration V54.
-- These rooms and recurring hours are synthetic. Never install as a production migration.
-- One transaction, no changes to existing clinics, accounts, enrolments or appointments.
do $demo$
declare
    site uuid;
    lead_id uuid;
    new_id uuid;
    item record;
    total integer := 0;
begin
    select id into strict site from hospitals where code='NHSL' and status='active';
    perform pg_advisory_xact_lock(hashtext('clinic-setup:' || site::text));
    if exists (select 1 from clinics where hospital_id=site) then
        raise notice 'NHSL already has clinics. Existing settings retained.';
        return;
    end if;

    select id into strict lead_id from app_users
    where hospital_id=site and role='doctor' and status='active' and email='doctor.local@govcare.test';

    -- ISO weekdays, start hour in Sri Lanka time. Each session has six 20-minute slots.
    for item in
        select plan.*, d.id as dept_id, k.id as cat_id
        from (values
            ('NEPH','Nephrology Clinic',             'Nephrology / Renal',          'MED', true,  1,5, 8),
            ('CKD', 'Chronic Kidney Disease Clinic', 'Chronic Kidney Disease (CKD)','MED', true,  1,1,10),
            ('CKDU','CKDu Clinic',                   'CKDu',                        'MED', true,  2,2,10),
            ('DIAL','Dialysis Follow-up Clinic',     'Dialysis Follow-up',          'MED', true,  3,3,10),
            ('RTX', 'Renal Transplant Clinic',       'Renal Transplant Follow-up',  'MED', true,  4,4,10),
            ('DM',  'Diabetes Clinic',               'Diabetic',                    'MED', true,  5,5,10),
            ('HTN', 'Hypertension Clinic',           'Hypertension',                'MED', true,  1,1,13),
            ('CARD','Cardiology Clinic',             'Cardiology',                  'MED', false, 2,2,13),
            ('URO', 'Urology Clinic',                'Urology',                     'SURG',false, 3,3,13),
            ('GEN', 'General Medical Clinic',        'General Medical',             'MED', false, 4,5,13)
        ) plan(prefix, title, category, dept, renal, first_day, last_day, start_hour)
        join departments d on d.hospital_id=site and d.code=plan.dept and d.status='active'
        join clinic_categories k on k.hospital_id is null and k.name=plan.category
        where not exists (select 1 from clinic_category_settings s
                          where s.hospital_id=site and s.category_id=k.id and not s.enabled)
    loop
        insert into clinics(hospital_id,department_id,category_id,code,name,location,
                            consultant_id,prefix,active,walk_in,ckd)
        values(site,item.dept_id,item.cat_id,'DEMO-' || item.prefix,item.title,
               'Demo outpatient room ' || item.prefix,lead_id,item.prefix,true,false,item.renal)
        returning id into new_id;

        insert into clinic_staff(clinic_id,staff_id)
        select new_id,id from app_users where hospital_id=site and status='active' and
            (id=lead_id or (role='nurse' and email='nurse.local@govcare.test'));

        insert into clinic_sessions(clinic_id,weekday,starts,ends,minutes,capacity)
        select new_id,day_no,make_time(item.start_hour,0,0),make_time(item.start_hour+2,0,0),20,6
        from generate_series(item.first_day,item.last_day) as days(day_no);

        insert into audit_logs(hospital_id,module,action,entity_type,entity_id,after_state)
        values(site,'clinics','clinic_configured','clinic',new_id,
               jsonb_build_object('clinicId',new_id,'hospitalId',site,'source','seed-nhsl-demo-clinics'));
        total := total + 1;
    end loop;

    if total <> 10 then
        raise exception 'Expected 10 enabled categories and active departments. No clinics added.';
    end if;
    if exists (
        select 1 from clinics c join clinic_sessions s on s.clinic_id=c.id
        join clinic_sessions t on t.id<>s.id and t.weekday=s.weekday and t.starts<s.ends and s.starts<t.ends
        join clinics other on other.id=t.clinic_id and other.consultant_id=c.consultant_id
        where c.hospital_id=site and other.active
    ) then
        raise exception 'Overlapping demo sessions. No clinics added.';
    end if;
end
$demo$;
