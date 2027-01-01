-- Local NHSL demo only, after V54. Installs the demo or upgrades the original
-- ten unedited, unbooked demo clinics. Never run as a production migration.
do $demo$
declare
    site uuid;
    local_doctor uuid;
    doctor_role uuid;
    lead_id uuid;
    clinic_key uuid;
    item record;
    upgrading boolean;
    total integer := 0;
begin
    select id into strict site from hospitals where code='NHSL' and status='active';
    perform pg_advisory_xact_lock(hashtext('clinic-setup:' || site::text));
    perform pg_advisory_xact_lock(hashtext('clinic-slots:' || site::text));
    select id,role_id into strict local_doctor,doctor_role from app_users
    where hospital_id=site and role='doctor' and status='active' and email='doctor.local@govcare.test';

    select exists(select 1 from clinics where hospital_id=site) into upgrading;
    if upgrading then
        perform 1 from clinics where hospital_id=site for update;
        if (select count(*) from clinics where hospital_id=site) <> 10
            or exists (select 1 from clinics where hospital_id=site and
                (version<>1 or not active or consultant_id<>local_doctor or code<>'DEMO-'||prefix
                 or location<>'Demo outpatient room '||prefix)) then
            raise notice 'NHSL is already configured. Existing settings retained.';
            return;
        end if;
        if exists (select 1 from appointments a join clinics c on c.id=a.clinic_id where c.hospital_id=site) then
            raise exception 'Existing bookings require manual scheduling. No changes made.';
        end if;
    end if;

    for item in
        select plan.*, d.id as dept_id, k.id as cat_id
        from (values
            ('NEPH','Nephrology Clinic',             'Nephrology / Renal',          'MED', true),
            ('CKD', 'Chronic Kidney Disease Clinic', 'Chronic Kidney Disease (CKD)','MED', true),
            ('CKDU','CKDu Clinic',                   'CKDu',                        'MED', true),
            ('DIAL','Dialysis Follow-up Clinic',     'Dialysis Follow-up',          'MED', true),
            ('RTX', 'Renal Transplant Clinic',       'Renal Transplant Follow-up',  'MED', true),
            ('DM',  'Diabetes Clinic',               'Diabetic',                    'MED', true),
            ('HTN', 'Hypertension Clinic',           'Hypertension',                'MED', true),
            ('CARD','Cardiology Clinic',             'Cardiology',                  'MED', false),
            ('URO', 'Urology Clinic',                'Urology',                     'SURG',false),
            ('GEN', 'General Medical Clinic',        'General Medical',             'MED', false)
        ) plan(prefix, title, category, dept, renal)
        join departments d on d.hospital_id=site and d.code=plan.dept and d.status='active'
        join clinic_categories k on k.hospital_id is null and k.name=plan.category
        where not exists (select 1 from clinic_category_settings s
                          where s.hospital_id=site and s.category_id=k.id and not s.enabled)
    loop
        lead_id := local_doctor;
        if item.prefix <> 'NEPH' then
            -- No usable password is distributed. The other nine physicians are
            -- synthetic scheduling identities with non-deliverable addresses.
            insert into app_users(hospital_id,department_id,role_id,role,full_name,email,
                                  password_hash,must_change_password,status)
            values(site,item.dept_id,doctor_role,'doctor','Demo Doctor · '||item.title,
                   'nhsl-'||lower(item.prefix)||'@example.invalid',
                   crypt(encode(gen_random_bytes(32),'hex'),gen_salt('bf',10)),true,'active')
            returning id into lead_id;
            insert into audit_logs(hospital_id,module,action,entity_type,entity_id,after_state)
            values(site,'clinics','demo_doctor_created','app_user',lead_id,
                   jsonb_build_object('hospitalId',site,'role','doctor'));
        end if;

        if upgrading then
            select id into strict clinic_key from clinics where hospital_id=site
              and code='DEMO-'||item.prefix and name=item.title and category_id=item.cat_id
              and department_id=item.dept_id and ckd=item.renal;
            update clinics set consultant_id=lead_id, version=version+1 where id=clinic_key;
            if lead_id<>local_doctor then
                update clinic_staff set staff_id=lead_id
                where clinic_id=clinic_key and staff_id=local_doctor;
                if not found then raise exception 'Demo doctor assignment missing.'; end if;
            end if;
            update clinic_sessions set starts=time '08:00',ends=time '12:00',minutes=30,capacity=8
            where clinic_id=clinic_key;
        else
            insert into clinics(hospital_id,department_id,category_id,code,name,location,
                                consultant_id,prefix,active,walk_in,ckd)
            values(site,item.dept_id,item.cat_id,'DEMO-' || item.prefix,item.title,
                   'Demo outpatient room ' || item.prefix,lead_id,item.prefix,true,false,item.renal)
            returning id into clinic_key;
            insert into clinic_staff(clinic_id,staff_id)
            select clinic_key,id from app_users where hospital_id=site and status='active' and
                (id=lead_id or (role='nurse' and email='nurse.local@govcare.test'));
        end if;

        insert into clinic_sessions(clinic_id,weekday,starts,ends,minutes,capacity)
        select clinic_key,day_no,time '08:00',time '12:00',30,8 from generate_series(1,7) as days(day_no)
        on conflict (clinic_id,weekday,starts) do nothing;

        insert into audit_logs(hospital_id,module,action,entity_type,entity_id,after_state)
        values(site,'clinics','clinic_configured','clinic',clinic_key,
               jsonb_build_object('clinicId',clinic_key,'hospitalId',site,'source','seed-nhsl-demo-clinics'));
        total := total + 1;
    end loop;

    if total <> 10 then
        raise exception 'Expected 10 enabled categories and active departments. No changes made.';
    end if;
    if exists (
        select f.staff_id from clinic_staff f join clinics c on c.id=f.clinic_id
        join app_users u on u.id=f.staff_id where c.hospital_id=site and u.role='doctor'
        group by f.staff_id having count(*) > 1
    ) then
        raise exception 'Overlapping demo doctor assignments. No changes made.';
    end if;
end
$demo$;
