-- Keep the existing stock, prescriptions and receipts as the source of truth.
create table if not exists pharmacy_movements(
 id uuid primary key default gen_random_uuid(),
 hospital_id uuid not null references hospitals,
 medicine_id uuid not null references medicines,
 stock_id uuid references pharmacy_stock,
 operation text not null check(operation in ('receive','adjust','issue','transfer','return')),
 quantity numeric(12,2) not null check(quantity<>0),
 destination uuid references pharmacy_stock,
 receipt_id uuid references pharmacy_receipts,
 line_id uuid references prescription_items,
 request_id uuid unique,
 reason text,
 actor_id uuid not null references app_users,
 created_at timestamptz not null default now()
);
create index if not exists pharmacy_move_history on pharmacy_movements(hospital_id,created_at desc);
create index if not exists pharmacy_return_history on pharmacy_movements(receipt_id,line_id);
create index if not exists pharmacy_receipt_history on pharmacy_receipts(hospital_id,prescription_id);
create index if not exists pharmacy_item_index on prescription_items(prescription_id);
create index if not exists pharmacy_review_history on pharmacy_verifications(hospital_id,prescription_id);
create index if not exists pharmacy_token_lookup on opd_queue(visit_id,created_at desc);

-- Count legacy receipts too. No backfill or changes to historical receipts.
create or replace view pharmacy_line_balance as
select r.hospital_id,i.prescription_id,i.id,i.medicine_id,i.medicine_name,i.status,
 i.quantity,coalesce(d.issued,0) issued,
 case when i.status='active' then i.quantity-coalesce(d.issued,0) else 0 end remaining
from prescription_items i join prescriptions r on r.id=i.prescription_id
left join lateral (
 select sum((e->>'issuedQuantity')::numeric) issued
 from pharmacy_receipts b cross join lateral jsonb_array_elements(b.issued_items) e
 where b.prescription_id=i.prescription_id and b.hospital_id=r.hospital_id
 and b.status='completed' and e->>'prescriptionItemUuid'=i.id::text
) d on true where i.status<>'deleted';

create or replace view pharmacy_context as
select r.id,r.hospital_id,r.patient_id,r.prescription_no,r.doctor_id,case when r.status='cancelled' or r.workflow_status='cancelled' then 'cancelled' else r.pharmacy_status end pharmacy_status,r.priority,
 r.created_at,r.updated_at,r.sent_to_pharmacy_at,r.dispensed_at,r.pharmacy_verified_at,r.pharmacy_verified_by,
 coalesce(r.sent_to_pharmacy_at,r.created_at) queued_at,
 p.patient_no,p.full_name patient_name,u.full_name doctor_name,
 d.id department_id,d.name department,w.name ward,ad.admission_no,q.token_no,
 nullif(btrim(r.digital_signature),'') is not null signed,
 coalesce(p.allergies::text not in ('[]','{}','null',''),false) allergy_flag,r.status record_state
from prescriptions r join patients p on p.id=r.patient_id and p.hospital_id=r.hospital_id and p.status<>'deleted'
join app_users u on u.id=r.doctor_id
left join visits v on v.id=r.visit_id and v.patient_id=r.patient_id and v.hospital_id=r.hospital_id
left join lateral(select token_no from opd_queue where visit_id=v.id and hospital_id=r.hospital_id
 and patient_id=r.patient_id order by created_at desc limit 1) q on true
left join lateral(select ward_id,admission_no from admissions where patient_id=r.patient_id and hospital_id=r.hospital_id
 and (visit_id=v.id or (r.visit_id is null and admitted_at<=r.created_at and (discharged_at is null or discharged_at>=r.created_at)))
 and status<>'deleted' order by admitted_at desc limit 1) ad on true
left join wards w on w.id=ad.ward_id and w.hospital_id=r.hospital_id
left join departments d on d.id=coalesce(v.department_id,w.department_id,u.department_id) and d.hospital_id=r.hospital_id
where r.status in ('active','completed','cancelled') and r.pharmacy_status not in ('draft','signed') and r.workflow_status not in ('draft','signed');

-- Aggregate reports are hospital records. They have no patient document or patient owner.
create table if not exists pharmacy_reports(
 id uuid primary key,hospital_id uuid not null references hospitals,actor_id uuid not null references app_users,
 actor_role text not null,department_id uuid,generated_at timestamptz not null default now(),
 start_date date not null,end_date date not null,storage_key text not null,checksum text not null,file_size bigint not null
);
create index if not exists pharmacy_report_owner on pharmacy_reports(hospital_id,actor_id,generated_at desc);
