package lk.gov.health.govcare.workflow;

import lk.gov.health.govcare.audit.AuditService;
import lk.gov.health.govcare.common.ApiException;
import lk.gov.health.govcare.common.JsonSupport;
import lk.gov.health.govcare.common.SequenceService;
import lk.gov.health.govcare.common.SqlSupport;
import lk.gov.health.govcare.security.GovCarePrincipal;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.*;

@Service
public class PrescriptionService {
    private final SqlSupport sql; private final SequenceService sequences; private final JsonSupport json; private final AuditService audit;
    public PrescriptionService(SqlSupport sql,SequenceService sequences,JsonSupport json,AuditService audit){this.sql=sql;this.sequences=sequences;this.json=json;this.audit=audit;}

    public static final String SELECT="""
      select rx.id::text,rx.prescription_no,rx.patient_id::text,rx.visit_id::text,rx.consultation_id::text,rx.doctor_id::text,rx.diagnosis,rx.priority::text,
      rx.digital_signature,rx.workflow_status,rx.pharmacy_status,rx.signed_at,rx.sent_to_pharmacy_at,rx.pharmacy_verified_by::text,rx.pharmacy_verified_at,
      rx.pharmacy_verification_notes,rx.dispensed_by::text,rx.dispensed_at,rx.created_at,rx.updated_at,p.patient_no,p.full_name as patient_name,p.nic,
      p.date_of_birth,govcare_patient_age_years(p.date_of_birth) as age_years,p.gender::text,p.blood_group,p.phone,p.allergies,u.full_name as doctor_name,ph.full_name as pharmacist_name,
      coalesce(jsonb_agg(jsonb_build_object('id',pi.id::text,'medicineId',pi.medicine_id::text,'medicineName',pi.medicine_name,'genericName',pi.generic_name,
      'strength',pi.strength,'dosage',pi.dosage,'route',pi.route,'frequency',pi.frequency,'duration',pi.duration,'quantity',pi.quantity,'instructions',pi.instructions,
      'substitutionAllowed',pi.substitution_allowed,'notes',pi.notes,'status',pi.status::text) order by pi.id) filter(where pi.id is not null),'[]'::jsonb) as lines
      from prescriptions rx join patients p on p.id=rx.patient_id join app_users u on u.id=rx.doctor_id left join app_users ph on ph.id=rx.pharmacy_verified_by
      left join prescription_items pi on pi.prescription_id=rx.id
      """;

    public List<Map<String,Object>> medicines(GovCarePrincipal a){return sql.list("""
      select m.id::text,m.name,m.generic_name,m.category,m.dosage_form,m.strength,m.reorder_level,coalesce(sum(ps.quantity),0)::numeric as available_stock
      from medicines m left join pharmacy_stock ps on ps.medicine_id=m.id and ps.hospital_id=m.hospital_id and ps.status='active' and ps.expiry_date>=(now() at time zone 'Asia/Colombo')::date
      where m.hospital_id=:hospital and m.status='active' group by m.id order by m.name
    """,Map.of("hospital",a.hospitalId()));}

    public List<Map<String,Object>> list(GovCarePrincipal a,String status,String patient,String pharmacy){
        StringBuilder q=new StringBuilder(SELECT+" where rx.hospital_id=:hospital and rx.status<>'deleted'");
        Map<String,Object>p=new HashMap<>();p.put("hospital",a.hospitalId());
        if (Set.of("patient","guardian").contains(a.role())) {
            if (a.patientId()==null) return List.of();
            q.append(" and rx.patient_id=:selfPatient and rx.workflow_status<>'draft'");
            p.put("selfPatient",a.patientId());
        } else if(clean(patient)!=null){
            q.append(" and rx.patient_id=cast(:patient as uuid)");p.put("patient",patient);
        }
        if("pharmacy".equals(pharmacy)||a.role().equals("pharmacist")){
            p.putAll(PharmacyScope.params(a));
            q.append(" and exists(select 1 from pharmacy_context c where c.id=rx.id "+PharmacyScope.scope(a)+")");
        }
        if(clean(status)!=null){q.append(" and rx.pharmacy_status=:status");p.put("status",status);}
        if(a.role().equals("doctor")){q.append(" and rx.doctor_id=:doctor");p.put("doctor",a.id());}
        q.append(" group by rx.id,p.id,u.id,ph.id order by rx.created_at desc limit 250");
        return sql.list(q.toString(),p);
    }
    public Map<String,Object> get(GovCarePrincipal a,String id){
        StringBuilder q=new StringBuilder(SELECT+" where rx.id=cast(:id as uuid) and rx.hospital_id=:hospital and rx.status<>'deleted'");
        Map<String,Object>p=new HashMap<>();p.put("id",id);p.put("hospital",a.hospitalId());
        if(Set.of("patient","guardian").contains(a.role())){
            if(a.patientId()==null) throw ApiException.notFound("Prescription not found.");
            q.append(" and rx.patient_id=:selfPatient and rx.workflow_status<>'draft'");p.put("selfPatient",a.patientId());
        }
        if(a.role().equals("pharmacist")){
            p.putAll(PharmacyScope.params(a));
            q.append(" and exists(select 1 from pharmacy_context c where c.id=rx.id "+PharmacyScope.scope(a)+")");
        }
        q.append(" group by rx.id,p.id,u.id,ph.id limit 1");
        return sql.required(q.toString(),p,"Prescription not found.");
    }

    @SuppressWarnings("unchecked")
    @Transactional
    public Map<String,Object> create(GovCarePrincipal a,Map<String,Object> in){String patient=req(in,"patientUuid"),diagnosis=req(in,"diagnosis");if(sql.one("select id from patients where id=cast(:id as uuid) and hospital_id=:hospital and status<>'deleted'",Map.of("id",patient,"hospital",a.hospitalId())).isEmpty())throw ApiException.notFound("Patient not found.");String visit=clean(in.get("visitUuid")),consultation=clean(in.get("consultationUuid"));
        ClinicService.requireOrderAccess(sql,a,patient,visit,consultation);
        if(visit!=null&&sql.one("select id from visits where id=cast(:id as uuid) and patient_id=cast(:patient as uuid) and hospital_id=:hospital",map("id",visit,"patient",patient,"hospital",a.hospitalId())).isEmpty())throw ApiException.conflict("Visit does not belong to the selected patient.");if(consultation!=null&&sql.one("select id from consultations where id=cast(:id as uuid) and patient_id=cast(:patient as uuid) and hospital_id=:hospital",map("id",consultation,"patient",patient,"hospital",a.hospitalId())).isEmpty())throw ApiException.conflict("Consultation does not belong to the selected patient.");Object linesObj=in.get("lines");if(!(linesObj instanceof List<?> raw)||raw.isEmpty())throw ApiException.badRequest("At least one medicine is required.");List<Map<String,Object>>lines=(List<Map<String,Object>>)(List<?>)raw;for(Map<String,Object>line:lines){if(clean(line.get("medicineName"))==null||clean(line.get("dosage"))==null||clean(line.get("frequency"))==null||clean(line.get("duration"))==null)throw ApiException.badRequest("Every medicine requires name, dosage, frequency and duration.");String medicine=clean(line.get("medicineId"));if(medicine!=null&&sql.one("select id from medicines where id=cast(:id as uuid) and hospital_id=:hospital and status='active'",Map.of("id",medicine,"hospital",a.hospitalId())).isEmpty())throw ApiException.notFound("Medicine "+line.get("medicineName")+" was not found.");}
        sequences.lock("govcare:"+a.hospitalId()+":prescriptions");String no=sequences.daily(a.hospitalId(),"prescriptions","prescription_no","RX-");String signature=clean(in.get("digitalSignature"));boolean submit=Boolean.parseBoolean(String.valueOf(in.getOrDefault("submitToPharmacy",true)));boolean signed=signature!=null;boolean sent=submit&&signed;String workflow=sent?"sent_to_pharmacy":signed?"signed":"draft",pharmacyStatus=sent?"pending":"draft";String priority=String.valueOf(in.getOrDefault("priority","routine"));if(priority.equals("stat"))priority="critical";Map<String,Object>p=map("hospital",a.hospitalId(),"patient",patient,"visit",visit,"consultation",consultation,"doctor",a.id(),"no",no,"diagnosis",diagnosis,"priority",priority,"signature",signature,"qr",json.write(Map.of("prescriptionNo",no,"patientUuid",patient)),"workflow",workflow,"pharmacy",pharmacyStatus);Map<String,Object>rx=sql.required("""
          insert into prescriptions(hospital_id,patient_id,visit_id,consultation_id,doctor_id,prescription_no,diagnosis,priority,digital_signature,qr_payload,workflow_status,pharmacy_status,signed_at,sent_to_pharmacy_at,release_status,status,created_by,updated_by)
          values(:hospital,cast(:patient as uuid),cast(:visit as uuid),cast(:consultation as uuid),:doctor,:no,:diagnosis,cast(:priority as priority_level),:signature,:qr,:workflow,:pharmacy,case when :signature is not null then now() else null end,case when :workflow='sent_to_pharmacy' then now() else null end,'internal','active',:doctor,:doctor) returning id::text
        """,p,"Unable to create prescription.");String rxId=String.valueOf(rx.get("id"));for(Map<String,Object>line:lines){Map<String,Object>lp=map("rx",rxId,"medicine",clean(line.get("medicineId")),"name",req(line,"medicineName"),"generic",value(line,"genericName",line.get("medicineName")),"strength",clean(line.get("strength")),"dosage",req(line,"dosage"),"route",value(line,"route","oral"),"frequency",req(line,"frequency"),"duration",req(line,"duration"),"quantity",number(line.get("quantity")),"instructions",clean(line.get("instructions")),"substitution",!Boolean.FALSE.equals(line.get("substitutionAllowed")),"notes",clean(line.get("notes")));sql.update("""
            insert into prescription_items(prescription_id,medicine_id,medicine_name,generic_name,strength,dosage,route,frequency,duration,quantity,instructions,substitution_allowed,notes,status)
            values(cast(:rx as uuid),cast(:medicine as uuid),:name,:generic,:strength,:dosage,:route,:frequency,:duration,:quantity,:instructions,:substitution,:notes,'active')
          """,lp);}Map<String,Object>out=get(a,rxId);audit.record(a,"prescriptions","prescription_created","prescriptions",UUID.fromString(rxId),null,out);return out;}

    @Transactional public Map<String,Object> sign(GovCarePrincipal a,String id,Map<String,Object>in){String signature=req(in,"digitalSignature");int n=sql.update("update prescriptions set digital_signature=:signature,signed_at=now(),workflow_status='signed',updated_by=:actor where id=cast(:id as uuid) and hospital_id=:hospital and doctor_id=:actor and workflow_status in ('draft','signed') and status='active'",map("signature",signature,"actor",a.id(),"id",id,"hospital",a.hospitalId()));if(n==0)throw ApiException.notFound("Prescription not found.");return get(a,id);}
    @Transactional
    public Map<String,Object> send(GovCarePrincipal a,String id){
        int n=sql.update("""
            update prescriptions set workflow_status='sent_to_pharmacy',pharmacy_status='pending',
              sent_to_pharmacy_at=now(),updated_by=:actor where id=cast(:id as uuid)
              and hospital_id=:hospital and doctor_id=:actor and status='active'
              and workflow_status='signed' and nullif(trim(digital_signature),'') is not null
            """,map("actor",a.id(),"id",id,"hospital",a.hospitalId()));
        if(n!=1) throw ApiException.conflict("Only your signed, unsent prescription can be submitted.");
        return get(a,id);
    }

    private Map<String,Object> lockPrescription(GovCarePrincipal a,String id,Map<String,Object> in) {
        var p=PharmacyScope.params(a);
        p.put("id",sql.uuid(id,"prescription"));
        var rx=sql.required("""
            select r.patient_id,r.pharmacy_status,r.doctor_id,c.signed,
              extract(epoch from r.updated_at)::text revision
            from prescriptions r join pharmacy_context c on c.id=r.id
            where c.hospital_id=:hospital and c.id=:id and r.status='active' and c.pharmacy_status<>'cancelled'
            """+PharmacyScope.scope(a)+" for update of r",p,"Prescription not found.");
        if(!Boolean.TRUE.equals(rx.get("signed"))) throw ApiException.conflict("A signed prescription is required.");
        if(!Objects.equals(req(in,"revision"),rx.get("revision")))
            throw ApiException.conflict("This prescription changed. Refresh and review it again.");
        return rx;
    }

    @Transactional public Map<String,Object> pharmacyStatus(GovCarePrincipal a,String id,Map<String,Object>in){
        return verify(a,id,in);
    }

    @Transactional
    public Map<String,Object> verify(GovCarePrincipal a,String id,Map<String,Object>in){
        String status=req(in,"status").toLowerCase(Locale.ROOT);
        boolean reply=status.equals("pending");
        boolean clarify=status.equals("clarification_requested");
        PharmacyScope.require(reply ? PharmacyScope.clinician(a)&&PharmacyScope.has(a,"PRESCRIPTION_SIGN") : PharmacyScope.verify(a));
        if(!Set.of("verified","rejected","clarification_requested","pending").contains(status))
            throw ApiException.badRequest("Unknown pharmacy review decision.");
        var rx=lockPrescription(a,id,in);
        String current=rx.get("pharmacy_status").toString();
        if(reply?!current.equals("clarification_requested"):!Set.of("pending","pending_verification").contains(current))
            throw ApiException.conflict("This review is no longer available.");
        String notes=clean(in.get("notes"));
        if(!status.equals("verified")&&notes==null) throw ApiException.badRequest("A reason or clarification is required.");
        var p=map("hospital",a.hospitalId(),"id",sql.uuid(id,"id"),"actor",a.id(),"status",status,"notes",notes,
            "review",!reply&&!clarify,"doctor",rx.get("doctor_id"));
        sql.update("""
            update prescriptions set pharmacy_status=:status,workflow_status=case when :status='pending' then 'sent_to_pharmacy' else :status end,
              pharmacy_verified_by=case when :review then :actor else null end,
              pharmacy_verified_at=case when :review then now() else null end,
              pharmacy_verification_notes=:notes,updated_by=:actor where id=:id and hospital_id=:hospital
            """,p);
        sql.update("""
            insert into pharmacy_verifications(hospital_id,prescription_id,pharmacist_id,verification_status,notes)
            values(:hospital,:id,:actor,:status,:notes)
            """,p);
        if(clarify) sql.update("""
            insert into notifications(hospital_id,target_user_id,title,message,module,action_url,created_by)
            values(:hospital,:doctor,'Prescription clarification','Review the pharmacy clarification queue.',
              'pharmacy','/pharmacy?tab=queue&filter=clarification_requested',:actor)
            """,p);
        audit.record(a,"pharmacy",reply?"clarification_answered":"prescription_"+status,"prescriptions",
            UUID.fromString(id),Map.of("status",current),Map.of("status",status));
        return get(a,id);
    }

    @Transactional
    public Map<String,Object> dispense(GovCarePrincipal a,String id,Map<String,Object>in){
        PharmacyScope.require(PharmacyScope.dispense(a));
        var rx=lockPrescription(a,id,in);
        if(!Set.of("verified","partially_dispensed").contains(rx.get("pharmacy_status")))
            throw ApiException.conflict("Only verified or partially dispensed prescriptions can be issued.");
        if(!(in.get("items") instanceof List<?> raw)||raw.isEmpty())
            throw ApiException.badRequest("Select at least one medicine.");
        var p=PharmacyScope.params(a);
        p.put("id",sql.uuid(id,"id"));
        p.put("receipt",UUID.randomUUID());
        p.put("patient",rx.get("patient_id"));
        p.put("notes",clean(in.get("notes")));
        var requested=new HashMap<UUID,BigDecimal>();
        for(Object item:raw){
            if(!(item instanceof Map<?,?> entry)) throw ApiException.badRequest("Invalid issue line.");
            UUID line=sql.uuid(entry.get("prescriptionItemUuid"),"line");
            BigDecimal qty=number(entry.get("quantity"));
            if(line==null||qty==null||qty.signum()<=0||qty.scale()>2||requested.put(line,qty)!=null)
                throw ApiException.badRequest("Provide one positive quantity per medicine line, with up to two decimals.");
            if(clean(entry.get("medicineUuid"))!=null) p.put("medicine-"+line,sql.uuid(entry.get("medicineUuid"),"medicine"));
        }
        // Serialize receipts and stock movements within this hospital. Row locks protect
        // stock even if another inventory client is running.
        sequences.lock("pharmacy-stock:"+a.hospitalId());
        var lines=sql.list("""
            select b.*,m.id active_medicine from pharmacy_line_balance b
            left join medicines m on m.id=b.medicine_id and m.hospital_id=b.hospital_id and m.status='active'
            where b.prescription_id=:id and b.hospital_id=:hospital and b.status='active' order by b.id
            """,p);
        boolean partial=false;
        var issued=new ArrayList<Map<String,Object>>();
        var movements=new ArrayList<Map<String,Object>>();
        for(var line:lines){
            var lineId=(UUID)line.get("id");
            var qty=requested.remove(lineId);
            if(qty==null){partial=true;continue;}
            var remaining=number(line.get("remaining"));
            var medicine=line.get("active_medicine");
            if(remaining==null||qty.compareTo(remaining)>0)
                throw ApiException.conflict("The quantity exceeds the outstanding prescription balance or no quantity was prescribed.");
            if(medicine==null||!medicine.equals(p.getOrDefault("medicine-"+lineId,medicine)))
                throw ApiException.conflict("The prescribed medicine must match an active inventory item.");
            p.put("medicine",medicine);
            p.put("line",lineId);
            var batches=sql.list("""
                select id,quantity from pharmacy_stock where hospital_id=:hospital and medicine_id=:medicine
                  and status='active' and quantity>0 and expiry_date >= (now() at time zone 'Asia/Colombo')::date
                order by expiry_date,received_date,id for update
                """,p);
            BigDecimal left=qty;
            for(var batch:batches){
                if(left.signum()==0)break;
                var take=number(batch.get("quantity")).min(left);
                p.put("take",take);
                p.put("batch",batch.get("id"));
                sql.update("update pharmacy_stock set quantity=quantity-:take,updated_by=:actor where id=:batch and hospital_id=:hospital",p);
                movements.add(Map.of("hospital",a.hospitalId(),"medicine",medicine,"batch",batch.get("id"),
                    "take",take,"actor",a.id(),"receipt",p.get("receipt"),"line",lineId));
                left=left.subtract(take);
            }
            if(left.signum()!=0) throw ApiException.conflict("Insufficient eligible stock. Refresh the prescription and review batch availability.");
            if(qty.compareTo(remaining)<0) partial=true;
            else sql.update("update prescription_items set status='completed' where id=:line and prescription_id=:id",p);
            issued.add(map("prescriptionItemUuid",lineId,"medicineUuid",medicine,"medicineName",line.get("medicine_name"),
                "prescribedQuantity",line.get("quantity"),"issuedQuantity",qty));
        }
        if(!requested.isEmpty()) throw ApiException.conflict("A selected line is unavailable or already completed.");
        String receiptNo=sequences.daily(a.hospitalId(),"pharmacy_receipts","receipt_no","PHR-");
        String status=partial?"partially_dispensed":"dispensed";
        p.put("no",receiptNo); p.put("issued",json.write(issued)); p.put("total",issued.size()); p.put("status",status);
        sql.update("""
            insert into pharmacy_receipts(id,hospital_id,prescription_id,patient_id,pharmacist_id,receipt_no,issued_items,total_items,notes,status,created_by,updated_by)
            values(:receipt,:hospital,:id,:patient,:actor,:no,cast(:issued as jsonb),:total,:notes,'completed',:actor,:actor)
            """,p);
        for(var move:movements)sql.update("""
            insert into pharmacy_movements(hospital_id,medicine_id,stock_id,operation,quantity,actor_id,receipt_id,line_id)
            values(:hospital,:medicine,:batch,'issue',-:take,:actor,:receipt,:line)
            """,move);
        sql.update("""
            update prescriptions set pharmacy_status=:status,workflow_status=:status,dispensed_by=:actor,dispensed_at=now(),updated_by=:actor
            where id=:id and hospital_id=:hospital
            """,p);
        audit.record(a,"pharmacy","prescription_"+status,"prescriptions",UUID.fromString(id),null,Map.of("status",status,"receipt",p.get("receipt")));
        return Map.of("prescription",get(a,id),"receipt",Map.of("id",p.get("receipt"),"receiptNo",receiptNo,"issuedItems",issued));
    }
    private static String clean(Object o){if(o==null)return null;String s=String.valueOf(o).trim();return s.isEmpty()||s.equals("null")?null:s;}private static String req(Map<String,Object>m,String k){String s=clean(m.get(k));if(s==null)throw ApiException.badRequest(k+" is required.");return s;}private static String value(Map<String,Object>m,String k,Object d){String s=clean(m.get(k));return s==null?String.valueOf(d):s;}private static BigDecimal number(Object o){if(o==null||String.valueOf(o).isBlank()||String.valueOf(o).equals("null"))return null;try{return new BigDecimal(String.valueOf(o));}catch(Exception e){throw ApiException.badRequest("Invalid numeric value.");}}private static Map<String,Object>map(Object...v){Map<String,Object>m=new HashMap<>();for(int i=0;i<v.length;i+=2)m.put(String.valueOf(v[i]),v[i+1]);return m;}
}
