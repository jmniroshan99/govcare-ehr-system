-- Both supported release histories already have V27. Leave V51/V52 and exported versions intact.
alter table generated_reports
    add column if not exists ckd_request_id uuid,
    add column if not exists ckd_snapshot jsonb;
create unique index if not exists generated_ckd_request
    on generated_reports (generated_by, ckd_request_id) where ckd_request_id is not null;
create index if not exists generated_ckd_history
    on generated_reports (hospital_id, patient_id, generated_at desc, id desc)
    where report_type='CKD_AI_PDF';
