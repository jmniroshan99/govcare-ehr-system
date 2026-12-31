package lk.gov.health.govcare.workflow;

import lk.gov.health.govcare.audit.AuditService;
import lk.gov.health.govcare.common.*;
import lk.gov.health.govcare.security.GovCarePrincipal;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static lk.gov.health.govcare.workflow.PharmacyScope.*;

@Service
public class PharmacyInventory {
    private final SqlSupport sql;
    private final SequenceService sequences;
    private final AuditService audit;
    public PharmacyInventory(SqlSupport sql,SequenceService sequences,AuditService audit){
        this.sql=sql;this.sequences=sequences;this.audit=audit;
    }
    static final ZoneId ZONE=ZoneId.of("Asia/Colombo");
    static final String STOCK="""
        select m.id,m.name,m.generic_name,m.strength,m.dosage_form,m.supplier,m.reorder_level,
          coalesce(sum(b.quantity) filter(where b.expiry_date >= :today and b.quantity>0),0) available,
          coalesce(jsonb_agg(jsonb_build_object('id',b.id,'batch',b.batch_no,'expiry',b.expiry_date,
          'location',b.location,'supplier',b.supplier,'quantity',b.quantity,'received',b.received_date,
          'revision',extract(epoch from b.updated_at)::text) order by b.expiry_date,b.received_date,b.id)
          filter(where b.id is not null),'[]'::jsonb) batches
        from medicines m left join pharmacy_stock b on m.id=b.medicine_id and m.hospital_id=b.hospital_id and b.status='active'
        where m.hospital_id=:hospital and m.status='active' group by m.id order by m.name,m.id
        """;
    static final String HISTORY="""
        select x.id,x.created_at,x.operation,x.quantity,m.name,b.batch_no,b.location,d.location destination,
          u.full_name actor,x.reason,r.receipt_no from pharmacy_movements x
        join medicines m on m.id=x.medicine_id join app_users u on u.id=x.actor_id
        left join pharmacy_stock b on b.id=x.stock_id left join pharmacy_stock d on d.id=x.destination
        left join pharmacy_receipts r on r.id=x.receipt_id
        where x.hospital_id=:hospital and (x.created_at at time zone 'Asia/Colombo')::date between :start and :end
        """;
    static String field(Map<String,String> in,String key){
        String value=in.getOrDefault(key,"");
        if(value==null || value.isBlank() || value.length()>500)throw ApiException.badRequest("Check "+key+".");
        return value.trim();
    }
    static LocalDate date(String value){
        try{return LocalDate.parse(value);}catch(DateTimeException ex){throw ApiException.badRequest("Invalid date.");}
    }
    @Transactional
    public void change(GovCarePrincipal a,Map<String,String> in){
        String op=field(in,"operation");
        boolean returned=op.equals("return");
        require(returned?dispense(a):manage(a));
        if(!Set.of("receive","transfer","adjust","return").contains(op))throw ApiException.badRequest("Unknown movement.");
        var p=params(a);
        var request=sql.uuid(field(in,"request"),"request");
        p.put("request",request);p.put("operation",op);p.put("reason",field(in,"reason"));
        BigDecimal qty;
        try{qty=new BigDecimal(field(in,"quantity"));}catch(NumberFormatException e){throw ApiException.badRequest("Invalid quantity.");}
        if(qty.abs().compareTo(new BigDecimal("9999999999.99"))>0||qty.signum()==0||qty.scale()>2||qty.signum()<0&&!op.equals("adjust"))
            throw ApiException.badRequest("Check movement quantity.");
        p.put("qty",qty);
        p.put("source",null);p.put("dest",null);p.put("receipt",null);p.put("line",null);
        sequences.lock("pharmacy-stock:"+a.hospitalId());
        if(sql.one("select id from pharmacy_movements where request_id=:request",p).isPresent())
            throw ApiException.conflict("Movement already recorded. Refresh stock.");
        if(returned){
            p.put("receipt",sql.uuid(field(in,"receipt"),"receipt"));
            p.put("line",sql.uuid(field(in,"line"),"line"));
            var row=sql.required("""
                select i.medicine_id,(e->>'issuedQuantity')::numeric-coalesce((select sum(quantity)
                    from pharmacy_movements where operation='return' and line_id=:line and receipt_id=:receipt),0) returnable
                from pharmacy_receipts r join pharmacy_context c on c.id=r.prescription_id and c.hospital_id=r.hospital_id
                join prescription_items i on i.prescription_id=r.prescription_id and i.id=:line
                cross join lateral jsonb_array_elements(r.issued_items) e
                where r.id=:receipt and r.status='completed' and r.hospital_id=:hospital and i.medicine_id is not null
                and e->>'prescriptionItemUuid'=i.id::text
                """+scope(a),p,"Receipt line not found.");
            if(qty.compareTo((BigDecimal)row.get("returnable"))>0) throw ApiException.conflict("Return exceeds the outstanding receipt quantity.");
            p.put("medicine",row.get("medicine_id"));
            // Quarantine only. Do not restore stock or reopen the prescription.
        }else if(op.equals("receive")){
            p.put("medicine",sql.uuid(field(in,"medicine"),"medicine"));
            sql.required("select id from medicines where id=:medicine and hospital_id=:hospital and status='active'",p,"Medicine not found.");
            var expiry=date(field(in,"expiry"));
            if(expiry.isBefore(LocalDate.now(ZONE))) throw ApiException.conflict("Cannot receive expired stock.");
            p.put("expiry",expiry);p.put("batch",field(in,"batch"));p.put("location",field(in,"location"));p.put("supplier",field(in,"supplier"));
            p.put("source",addBatch(p));
        }else{
            p.put("source",sql.uuid(field(in,"batchId"),"batch"));
            var row=sql.required("""
                select medicine_id,batch_no,location,supplier,expiry_date,extract(epoch from updated_at)::text revision
                from pharmacy_stock where id=:source and hospital_id=:hospital and status='active' for update
                """,p,"Batch not found.");
            if(!field(in,"revision").equals(row.get("revision")))throw ApiException.conflict("Stock has changed. Refresh and retry.");
            p.put("medicine",row.get("medicine_id"));
            if(op.equals("transfer")){
                p.put("batch",row.get("batch_no"));p.put("expiry",row.get("expiry_date"));p.put("supplier",row.get("supplier"));
                String dest=field(in,"location");
                if(dest.equalsIgnoreCase(Objects.toString(row.get("location"),"").trim())||p.get("batch")==null||p.get("expiry")==null)
                    throw ApiException.conflict("A different location and a traceable batch are required.");
                p.put("location",dest);p.put("dest",addBatch(p));
            }
            p.put("delta",op.equals("transfer")?qty.negate():qty);
            if(sql.update("""
                update pharmacy_stock set quantity=quantity+:delta,updated_by=:actor
                where id=:source and hospital_id=:hospital and quantity+:delta>=0
                """,p)!=1) throw ApiException.conflict("Insufficient stock in this batch.");
        }
        var move=sql.required("""
            insert into pharmacy_movements(hospital_id,medicine_id,stock_id,destination,operation,quantity,actor_id,receipt_id,line_id,reason,request_id)
            values(:hospital,:medicine,:source,:dest,:operation,:qty,:actor,:receipt,:line,:reason,:request) returning id
            """,p,"Movement unavailable.");
        audit.record(a,"pharmacy","stock_"+op,"pharmacy_movements",(UUID)move.get("id"),null,Map.of("quantity",qty));
    }
    private Object addBatch(Map<String,Object> p){
        var matches=sql.list("""
            select id,expiry_date=:expiry same_expiry from pharmacy_stock where hospital_id=:hospital and medicine_id=:medicine
              and lower(trim(batch_no))=lower(:batch) and lower(trim(location))=lower(:location) and status='active' for update
            """,p);
        if(matches.isEmpty())return sql.required("""
            insert into pharmacy_stock(hospital_id,medicine_id,batch_no,location,quantity,expiry_date,supplier,received_date,created_by,updated_by)
            values(:hospital,:medicine,:batch,:location,:qty,:expiry,:supplier,(now() at time zone 'Asia/Colombo')::date,:actor,:actor) returning id
            """,p,"Unable to receive stock.").get("id");
        if(matches.size()!=1||!Boolean.TRUE.equals(matches.getFirst().get("same_expiry")))
            throw ApiException.conflict("Resolve the conflicting batch details first.");
        p.put("existing",matches.getFirst().get("id"));
        sql.update("update pharmacy_stock set quantity=quantity+:qty,updated_by=:actor where id=:existing and hospital_id=:hospital",p);
        return p.get("existing");
    }
}
