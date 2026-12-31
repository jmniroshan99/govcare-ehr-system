package lk.gov.health.govcare.workflow;

import lk.gov.health.govcare.audit.*;
import lk.gov.health.govcare.common.*;
import lk.gov.health.govcare.security.GovCarePrincipal;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.io.IOException;
import lk.gov.health.govcare.documents.DocumentStorageService;
import java.time.LocalDate;
import java.util.*;
import static lk.gov.health.govcare.workflow.PharmacyScope.*;
import static lk.gov.health.govcare.workflow.PharmacyInventory.*;

@Service
public class PharmacyWorkspace {
    private final SqlSupport sql;
    private final PrescriptionService prescriptions;
    private final AuditService audit;
    private final DocumentStorageService storage;
    public PharmacyWorkspace(SqlSupport sql,PrescriptionService prescriptions,AuditService audit,DocumentStorageService storage){
        this.storage=storage;
        this.sql=sql;this.prescriptions=prescriptions;this.audit=audit;
    }

    private static final String QUEUE="""
        with visible as (select c.* from pharmacy_context c where c.hospital_id=:hospital %s),
        available as (select b.medicine_id,sum(b.quantity) units from pharmacy_stock b
          join medicines m on m.id=b.medicine_id and m.hospital_id=b.hospital_id and m.status='active'
          where b.hospital_id=:hospital and b.status='active' and b.quantity>0 and b.expiry_date>=:today group by b.medicine_id),
        needs as (select l.prescription_id,l.medicine_id,count(*) lines,
          sum(l.remaining) required,bool_and(l.remaining is not null and l.remaining>0) filter(where l.status='active') valid,
          count(*) filter(where l.status='active') outstanding
          from pharmacy_line_balance l join visible v on v.id=l.prescription_id where l.hospital_id=:hospital
          group by l.prescription_id,l.medicine_id),
        coverage as (select n.prescription_id,sum(n.lines) items,
          bool_and(n.valid and coalesce(a.units,0)>=n.required) filter(where n.outstanding>0) covered
          from needs n left join available a on n.medicine_id=a.medicine_id group by n.prescription_id)
        select v.id,v.record_state,v.prescription_no,v.patient_name,v.patient_no,v.doctor_name,v.department,v.ward,v.token_no,v.admission_no,
          v.pharmacy_status,v.priority,v.queued_at,v.dispensed_at,v.allergy_flag,v.signed,
          extract(epoch from v.updated_at)::text revision,coalesce(s.items,0) items,
          coalesce(s.covered,false) covered,
          v.record_state='active' and v.pharmacy_status='verified' and v.signed and coalesce(s.covered,false) ready
        from visible v left join coverage s on s.prescription_id=v.id order by v.queued_at desc,v.id
        """;
    private Map<String,Object> range(GovCarePrincipal a,Map<String,String> f){
        var p=params(a);
        var today=LocalDate.now(ZONE);
        var start=date(f.getOrDefault("start",today.toString()));
        var end=date(f.getOrDefault("end",today.toString()));
        if(end.isBefore(start))throw ApiException.badRequest("Check the date range.");
        p.put("today",today);p.put("start",start);p.put("end",end);
        return p;
    }
    private boolean reports(GovCarePrincipal a){
        return (queue(a)||inventory(a))&&has(a,"REPORT_VIEW");
    }
    @Transactional(isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> load(GovCarePrincipal a,Map<String,String> f){
        require(queue(a)||inventory(a));
        var p=range(a,f);
        var out=sql.required("""
            select h.name hospital,d.name location from hospitals h left join departments d
              on d.hospital_id=h.id and d.id=:dept where h.id=:hospital
            """,p,"Hospital not found.");
        out.put("today",p.get("today"));
        out.put("access",Map.of("queue",queue(a),"inventory",inventory(a),"verify",verify(a),"dispense",dispense(a),
            "manage",manage(a),"reports",reports(a),"download",has(a,"REPORT_DOWNLOAD"),
            "reply",clinician(a)&&has(a,"PRESCRIPTION_SIGN")));
        out.put("items",queue(a)?sql.list(QUEUE.formatted(scope(a)),p):List.of());
        out.put("stock",inventory(a)?sql.list(STOCK,p):List.of());
        String tab=f.getOrDefault("tab","");
        if(Set.of("movements","returns").contains(tab)){
            require(inventory(a));
            out.put("movements",sql.list(HISTORY+(tab.equals("returns")?" and x.operation='return'":"")+" order by x.created_at desc",p));
        }
        if(tab.equals("reports")){
            require(reports(a));
            out.put("reports",metrics(a,p));
            p.put("role",a.role());
            if(has(a,"REPORT_DOWNLOAD"))out.put("history",sql.list("""
                select id,generated_at,start_date,end_date from pharmacy_reports
                where hospital_id=:hospital and actor_id=:actor and actor_role=:role
                and department_id is not distinct from cast(:dept as uuid) order by generated_at desc limit 12
                """,p));
        }
        return out;
    }

    @Transactional(isolation=Isolation.REPEATABLE_READ)
    public Map<String,Object> detail(GovCarePrincipal a,UUID id){
        var p=params(a);
        p.put("id",id);
        var row=sql.required("""
           select c.*,extract(epoch from c.updated_at)::text revision from pharmacy_context c
           where c.id=:id and c.hospital_id=:hospital
           """+scope(a),p,"Prescription not found.");
        var rx=prescriptions.get(a,id.toString());
        rx.remove("nic");rx.remove("phone");rx.remove("date_of_birth");
        rx.putAll(row);
        rx.put("balances",sql.list("""
            select id,issued,remaining from pharmacy_line_balance where prescription_id=:id and hospital_id=:hospital
            """,p));
        rx.put("events",sql.list("""
            select v.verification_status action,v.verified_at at_time,u.full_name actor,v.notes
            from pharmacy_verifications v join app_users u on u.id=v.pharmacist_id
            where v.hospital_id=:hospital and v.prescription_id=:id order by v.verified_at
            """,p));
        rx.put("receipts",sql.list("""
            select r.id,r.receipt_no,r.created_at,u.full_name actor,r.issued_items,
            (select jsonb_agg(jsonb_build_object('line',x.line_id,'quantity',x.quantity,'operation',x.operation,
              'batch',b.batch_no,'expiry',b.expiry_date,'location',b.location))
              from pharmacy_movements x left join pharmacy_stock b on b.id=x.stock_id
              where x.receipt_id=r.id and x.hospital_id=:hospital) movements
            from pharmacy_receipts r join app_users u on u.id=r.pharmacist_id
            where r.prescription_id=:id and r.hospital_id=:hospital and r.status='completed' order by r.created_at desc
            """,p));
        audit.record(a,"pharmacy","prescription_viewed","prescriptions",id,null,null);
        return rx;
    }
    public void print(GovCarePrincipal a,UUID id,String kind){
        require(queue(a)&&has(a,"REPORT_DOWNLOAD"));
        if(!Set.of("receipt","labels","prescription","pdf").contains(kind))throw ApiException.badRequest("Invalid document.");
        var p=params(a);p.put("id",id);
        sql.required("select id from pharmacy_context c where c.id=:id and c.hospital_id=:hospital "+scope(a),p,"Prescription not found.");
        audit.record(a,"pharmacy",kind.equals("pdf")?"pdf_requested":"print_"+kind+"_requested","prescriptions",id,null,null);
    }

    private List<Map<String,Object>> metrics(GovCarePrincipal a,Map<String,Object> p){
        var rows=new ArrayList<Map<String,Object>>();
        if(queue(a)){
            rows.addAll(sql.list("""
                with visible as (select c.* from pharmacy_context c where c.hospital_id=:hospital %s),
                cohort as (select * from visible where (queued_at at time zone 'Asia/Colombo')::date between :start and :end),
                issues as (select r.*,v.department from pharmacy_receipts r join visible v on v.id=r.prescription_id
                    where r.hospital_id=:hospital and r.status='completed' and (r.created_at at time zone 'Asia/Colombo')::date between :start and :end),
                review as (select v.*,u.full_name from pharmacy_verifications v join visible c on c.id=v.prescription_id
                    join app_users u on u.id=v.pharmacist_id where v.hospital_id=:hospital
                    and (v.verified_at at time zone 'Asia/Colombo')::date between :start and :end)
                select 'Queue status' category,pharmacy_status label,count(*) amount from cohort group by 2
                union all select 'Decisions',verification_status,count(*) from review group by 2
                union all select 'Daily dispensing',(created_at at time zone 'Asia/Colombo')::date::text,count(distinct prescription_id) from issues group by 2
                union all select 'Medicine units',e->>'medicineName',sum((e->>'issuedQuantity')::numeric)
                  from issues cross join lateral jsonb_array_elements(issued_items) e group by 2
                union all select 'Department units',coalesce(department,'Unassigned')||' / '||(e->>'medicineName'),sum((e->>'issuedQuantity')::numeric)
                  from issues cross join lateral jsonb_array_elements(issued_items) e group by 2
                union all select 'Pharmacist workload',full_name||' / reviews',count(*) from review where verification_status<>'pending' group by pharmacist_id,full_name
                union all select 'Pharmacist workload',u.full_name||' / receipts',count(*) from issues i join app_users u on u.id=i.pharmacist_id group by u.id
                union all select 'Waiting time','Average to review (min)',round(avg(extract(epoch from (first_review-queued_at))/60),1)
                  from cohort c join lateral (select min(verified_at) first_review from pharmacy_verifications v
                    where v.prescription_id=c.id and v.hospital_id=:hospital) first_event on true where first_review>=queued_at
                  having count(*)>0 order by 1,2
                """.formatted(scope(a)),p));
        }
        if(inventory(a)){
            rows.addAll(sql.list("""
                select 'Movements' category,operation||' / '||m.name label,sum(x.quantity) amount from pharmacy_movements x
                join medicines m on m.id=x.medicine_id where x.hospital_id=:hospital
                and (x.created_at at time zone 'Asia/Colombo')::date between :start and :end group by 2
                union all select 'Low stock',name,available from (
                """+STOCK+"""
                ) s where available<=coalesce(reorder_level,0)
                union all select case when b.expiry_date<:today then 'Expired' else 'Expiring within 30 days' end,
                m.name||' / '||coalesce(b.batch_no,'—'),b.quantity from pharmacy_stock b join medicines m on m.id=b.medicine_id
                where b.hospital_id=:hospital and m.hospital_id=:hospital and b.status='active' and b.quantity>0
                and b.expiry_date<=cast(:today as date)+30 order by 1,2
                """,p));
        }
        return rows;
    }
    public ResponseEntity<byte[]> saved(GovCarePrincipal a,UUID id)throws IOException {
        require(reports(a)&&has(a,"REPORT_DOWNLOAD"));
        var p=params(a);p.put("role",a.role());p.put("id",id);
        var row=sql.required("""
            select storage_key,checksum,file_size from pharmacy_reports where id=:id and actor_id=:actor
              and hospital_id=:hospital and actor_role=:role and department_id is not distinct from cast(:dept as uuid)
            """,p,"Report not found.");
        var file=storage.verifiedPdf((String)row.get("storage_key"),(String)row.get("checksum"),(long)row.get("file_size"));
        audit.record(a,"pharmacy","report_downloaded","pharmacy_reports",id,null,null);
        return ResponseEntity.ok().header("Content-Disposition","attachment; filename=GovCare-pharmacy-"+id+".pdf")
            .header("Cache-Control","no-store").contentType(org.springframework.http.MediaType.APPLICATION_PDF).body(file.getContentAsByteArray());
    }
    @Transactional(rollbackFor=IOException.class)
    public ResponseEntity<byte[]> export(GovCarePrincipal a,Map<String,String> f)throws IOException{
        require(reports(a)&&has(a,"REPORT_DOWNLOAD"));
        var p=range(a,f);
        var report=UUID.randomUUID();
        String site=sql.required("select name from hospitals where id=:hospital",p,"Hospital not found.").get("name").toString();
        var file=AuditReport.pharmacy(a,Map.of("start",p.get("start").toString(),"end",p.get("end").toString(),
            "format",field(f,"format")),metrics(a,p),report,site);
        if("pdf".equals(f.get("format"))){
            var stored=storage.storePharmacySummary(a.hospitalId(),report,file.getBody());
            p.put("role",a.role());p.put("id",report);p.put("key",stored.storageKey());p.put("hash",stored.checksum());p.put("size",stored.size());
            sql.update("""
               insert into pharmacy_reports(id,hospital_id,actor_id,actor_role,department_id,start_date,end_date,storage_key,checksum,file_size)
               values(:id,:hospital,:actor,:role,:dept,:start,:end,:key,:hash,:size)
               """,p);
        }
        audit.record(a,"pharmacy","print".equals(f.get("action"))?"report_print_requested":"report_exported","pharmacy_reports",report,null,null);
        return file;
    }
}
