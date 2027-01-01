-- Disposable verification cluster only. Requires the independent clinicqa PostgreSQL role.
\set ON_ERROR_STOP on
\getenv clinic_password CLINIC_TEST_PASSWORD
do $$
begin
 if current_user <> 'clinicqa' or inet_server_port() <> 56784 or
    exists(select 1 from appointments where clinic_id is not null) then
   raise exception 'Use a fresh isolated clinic QA database';
 end if;
end $$;

insert into app_users(hospital_id,role_id,full_name,email,role,password_hash,must_change_password,department_id,status)
select h.id,r.id,'Test '||r.code,r.code||'@clinic.test',r.code::user_role,crypt(:'clinic_password',gen_salt('bf')),false,d.id,'active'
from hospitals h join departments d on d.hospital_id=h.id and d.code='OPD' cross join roles r
where h.code='NHSL' and r.code in ('super_admin','doctor','nurse','receptionist','hospital_admin','pharmacist','lab_technician','pathologist');

insert into patients(hospital_id,patient_no,full_name,date_of_birth,gender,risk_flags)
select id,'SYNTH-ENHANCE-11361115','SYNTHETIC SOFTWARE QA CKD ENHANCEMENT','1980-01-01','male',
'["SYNTHETIC_RESEARCH_DEMONSTRATION","NOT_A_REAL_PATIENT"]'::jsonb from hospitals where code='NHSL';


insert into pharmacy_stock(hospital_id,medicine_id,batch_no,quantity,expiry_date)
select hospital_id,id,'TEST-ONLY',100,current_date+365 from medicines;
