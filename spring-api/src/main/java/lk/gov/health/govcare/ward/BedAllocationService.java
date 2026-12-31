package lk.gov.health.govcare.ward;

import lk.gov.health.govcare.common.ApiException;
import lk.gov.health.govcare.common.SqlSupport;
import lk.gov.health.govcare.security.GovCarePrincipal;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;

import static lk.gov.health.govcare.ward.WardDtos.*;

@Service
public class BedAllocationService {
    private final SqlSupport sql;
    private final WardWorkflowSupport support;

    public BedAllocationService(SqlSupport sql, WardWorkflowSupport support) {
        this.sql = sql;
        this.support = support;
    }

    public List<Map<String,Object>> suggestions(GovCarePrincipal actor, UUID admissionId, BedSuggestionRequest input) {
        var admission = eligible(actor,admissionId,false,false);
        support.expireReservations(support.uuid(admission.get("hospital_id")));
        return candidates(admission,input,null);
    }

    private Map<String,Object> eligible(GovCarePrincipal actor, UUID id, boolean lock, boolean transfer) {
        var row=admission(id,lock);
        UUID hospital=support.uuid(row.get("hospital_id"));
        support.requireHospitalAccess(actor,hospital);
        support.hospital(hospital);
        if(sql.one("select id from mortuary_cases where admission_id=:id and clinical='CONFIRMED'",Map.of("id",id)).isPresent())
            throw ApiException.conflict("Routine bed allocation is closed for this admission.");
        if (!"active".equals(row.get("status")) || row.get("discharged_at")!=null)
            throw ApiException.conflict("This admission is no longer active.");
        if (!"active".equals(row.get("patient_status")) || (!hospital.equals(row.get("patient_hospital")) && !Boolean.TRUE.equals(row.get("received"))))
            throw ApiException.conflict("This patient is inactive or belongs to another hospital.");
        var assignment=sql.one("""
                select admission_id,patient_id,bed_id,ward_id,hospital_id from patient_bed_assignments
                where (admission_id=:id or patient_id=:patient) and active
                """,Map.of("id",id,"patient",row.get("patient_id")));
        if (!transfer && (row.get("bed_id")!=null || assignment.isPresent()))
            throw ApiException.conflict("This admission already has a bed. Use Internal Transfers to move the patient.");
        if (transfer && assignment.filter(x -> id.equals(x.get("admission_id"))
                && row.get("patient_id").equals(x.get("patient_id")) && hospital.equals(x.get("hospital_id"))
                && x.get("bed_id").equals(row.get("bed_id")) && x.get("ward_id").equals(row.get("ward_id"))).isEmpty())
            throw ApiException.conflict("The active bed assignment has changed.");
        return row;
    }

    private List<Map<String,Object>> candidates(Map<String,Object> admission, BedSuggestionRequest input, UUID bedId) {
        UUID hospital=support.uuid(admission.get("hospital_id"));
        var params=new HashMap<String,Object>();
        params.put("hospital",hospital);
        params.put("admission",admission.get("id"));
        params.put("patient",admission.get("patient_id"));
        params.put("bed",bedId);
        List<Map<String,Object>> candidates=sql.list("""
            select b.id::text id,b.bed_code "bedCode",b.bed_no "bedNumber",b.bed_type "bedType",b.status,
              b.gender_restriction "genderRestriction",b.age_restriction "ageRestriction",
              (b.isolation_support or w.isolation_capable) "isolationSupport",
              b.oxygen_support "oxygenSupport",b.ventilator_support "ventilatorSupport",b.accessible_bed "accessibleBed",
              w.id::text "wardId",w.name "wardName",w.ward_type "wardType",w.department_id::text "departmentId",
              w.gender_restriction "wardGender",w.age_restriction "wardAge",r.gender_restriction "roomGender",
              r.id::text "roomId",r.room_number "roomNumber",br.id::text "reservationId",br.expires_at "reservedUntil"
            from beds b join wards w on w.id=b.ward_id left join ward_rooms r on r.id=b.room_id
            left join bed_reservations br on br.bed_id=b.id and br.status='ACTIVE'
            where b.hospital_id=:hospital and (cast(:bed as uuid) is null or b.id=:bed)
            and (%s) and ((b.status='AVAILABLE' and br.id is null and b.reserved_patient_id is null and b.reserved_until is null)
              or (b.status='RESERVED' and b.reserved_patient_id=:patient and br.patient_id=:patient
                  and br.hospital_id=:hospital and br.admission_request_id=:admission
                  and br.expires_at>clock_timestamp() and b.reserved_until>clock_timestamp()))
            order by w.name,r.room_number,b.bed_no
            """.formatted(WardWorkflowSupport.OPEN_LOCATION),params);
        if (input==null) input=new BedSuggestionRequest(null,null,null,false,false,false,false);
        String requiredWard=support.upper(input.requiredWardType(),null);
        String gender=Objects.toString(admission.get("patient_gender"),"UNKNOWN");
        String age=ageRestriction(admission.get("date_of_birth"));
        List<Map<String,Object>> ranked=new ArrayList<>();
        for(Map<String,Object> row:candidates){
            int score=100; List<String> reasons=new ArrayList<>(); List<String> warnings=new ArrayList<>();
            String wardType=Objects.toString(row.get("wardType"),"");
            if(requiredWard!=null){if(requiredWard.equals(wardType)){score+=40;reasons.add("Matches required ward type");}else{score-=20;warnings.add("Different ward type");}}
            if(compatible(Objects.toString(row.get("genderRestriction"),"ANY"),gender)
                    && compatible(Objects.toString(row.get("wardGender"),"ANY"),gender)
                    && compatible(Objects.toString(row.get("roomGender"),"ANY"),gender)){score+=20;reasons.add("Gender-compatible ward");}else{score-=100;warnings.add("Gender restriction mismatch");}
            if(compatible(Objects.toString(row.get("ageRestriction"),"ANY"),age)
                    && compatible(Objects.toString(row.get("wardAge"),"ANY"),age)){score+=15;reasons.add("Age-compatible bed");}else{score-=100;warnings.add("Age restriction mismatch");}
            score=facility(score,input.isolationRequired() || Boolean.TRUE.equals(admission.get("isolation_required")),Boolean.TRUE.equals(row.get("isolationSupport")),"Isolation support",reasons,warnings);
            score=facility(score,input.oxygenRequired(),Boolean.TRUE.equals(row.get("oxygenSupport")),"Oxygen support",reasons,warnings);
            score=facility(score,input.ventilatorRequired(),Boolean.TRUE.equals(row.get("ventilatorSupport")),"Ventilator support",reasons,warnings);
            score=facility(score,input.accessibleRequired(),Boolean.TRUE.equals(row.get("accessibleBed")),"Accessible bed",reasons,warnings);
            Map<String,Object> item=new LinkedHashMap<>(row);item.put("score",score);item.put("suitable",score>=70&&warnings.isEmpty());item.put("reasons",reasons);item.put("warnings",warnings);ranked.add(item);
        }
        ranked.sort(Comparator.<Map<String,Object>,Boolean>comparing(x->x.get("reservationId")==null)
                .thenComparingInt(x->-((Number)x.get("score")).intValue()));
        return ranked;
    }

    @Transactional
    public Map<String,Object> reserve(GovCarePrincipal actor, UUID admissionId, ReserveBedRequest input) {
        return reserve(actor,admissionId,input,false);
    }

    Map<String,Object> reserve(GovCarePrincipal actor, UUID admissionId, ReserveBedRequest input, boolean transfer) {
        var admission=eligible(actor,admissionId,true,transfer);
        UUID patient=support.uuid(admission.get("patient_id"));
        UUID hospital=support.uuid(admission.get("hospital_id"));
        support.expireReservations(hospital);
        checkedBed(admission,input.bedId(),input.requirements(),null,false);
        if (sql.one("select id from bed_reservations where admission_request_id=:id and status='ACTIVE'",
                Map.of("id",admissionId)).isPresent())
            throw ApiException.conflict("This admission already has a reservation. Confirm it or wait for expiry.");
        int minutes=input.reservationMinutes()==null?30:input.reservationMinutes(); OffsetDateTime expires=OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(minutes); UUID id=UUID.randomUUID();
        Map<String,Object> p=new HashMap<>();p.put("id",id);p.put("hospital",hospital);p.put("patient",patient);p.put("admission",admissionId);p.put("bed",input.bedId());p.put("priority",priority(input.priority()));p.put("actor",actor.id());p.put("expires",expires);p.put("override",support.clean(input.overrideReason()));
        sql.update("""
            insert into bed_reservations(id,hospital_id,patient_id,admission_request_id,bed_id,priority,status,reserved_by,expires_at,override_reason)
            values(:id,:hospital,:patient,:admission,:bed,:priority,'ACTIVE',:actor,:expires,:override)
            """,p);
        sql.update("update beds set status='RESERVED',reserved_patient_id=:patient,reserved_until=:expires,updated_by=:actor,version=version+1 where id=:bed",p);
        support.audit(actor,"BED_RESERVED","bed_reservations",id,null,p);
        support.notifyRole(hospital,"nurse","Bed reserved","A bed has been reserved for an admission.","/admissions/bed-allocation",actor);
        return reservation(id);
    }

    @Transactional
    public Map<String,Object> allocate(GovCarePrincipal actor, UUID admissionId, AllocateBedRequest input) {
        var admission=eligible(actor,admissionId,true,false);
        UUID patient=support.uuid(admission.get("patient_id"));
        UUID hospital=support.uuid(admission.get("hospital_id"));
        support.expireReservations(hospital);
        var bed=checkedBed(admission,input.bedId(),input.requirements(),input.reservationId(),true);
        if (sql.one("select id from bed_reservations where admission_request_id=:id and bed_id<>:bed and status='ACTIVE'",
                Map.of("id",admissionId,"bed",input.bedId())).isPresent())
            throw ApiException.conflict("Confirm the reservation for this admission or wait for it to expire.");
        UUID ward=support.uuid(bed.get("ward_id")); UUID room=support.uuid(bed.get("room_id")); UUID assignmentId=UUID.randomUUID();
        Map<String,Object> p=new HashMap<>();p.put("id",assignmentId);p.put("hospital",hospital);p.put("patient",patient);p.put("admission",admissionId);p.put("ward",ward);p.put("room",room);p.put("bed",input.bedId());p.put("actor",actor.id());
        sql.update("""
            insert into patient_bed_assignments(id,hospital_id,patient_id,admission_id,ward_id,room_id,bed_id,assigned_by,active)
            values(:id,:hospital,:patient,:admission,:ward,:room,:bed,:actor,true)
            """,p);
        sql.update("update beds set status='OCCUPIED',current_patient_id=:patient,current_admission_id=:admission,reserved_patient_id=null,reserved_until=null,updated_by=:actor,version=version+1 where id=:bed",p);
        sql.update("update admissions set ward_id=:ward,bed_id=:bed,updated_by=:actor,updated_at=now() where id=:admission",p);
        sql.update("update bed_reservations set status='CONFIRMED',confirmed_at=now() where bed_id=:bed and patient_id=:patient and admission_request_id=:admission and status='ACTIVE'",p);
        support.movement(patient,admissionId,null,"BED_ALLOCATED",hospital,hospital,null,ward,null,input.bedId(),actor,"Admission bed allocation confirmed.");
        support.audit(actor,"BED_ALLOCATED","patient_bed_assignments",assignmentId,null,p);
        support.notifyRole(hospital,"nurse","New ward admission","A patient has been allocated to a ward bed.","/wards/bed-board",actor);
        return assignment(actor, admissionId);
    }

    public Map<String,Object> assignment(GovCarePrincipal actor, UUID admissionId) {
        Map<String,Object> admission=admission(admissionId,false); support.requireHospitalAccess(actor,support.uuid(admission.get("hospital_id")));
        return sql.required("""
            select x.id::text id,x.hospital_id::text "hospitalId",x.patient_id::text "patientId",x.admission_id::text "admissionId",
              x.ward_id::text "wardId",w.name "wardName",x.room_id::text "roomId",r.room_number "roomNumber",
              x.bed_id::text "bedId",b.bed_code "bedCode",b.bed_no "bedNumber",x.assigned_at "assignedAt",x.active,
              p.patient_no "patientNumber",p.full_name "patientName",a.admission_no "admissionNumber"
            from patient_bed_assignments x join beds b on b.id=x.bed_id join wards w on w.id=x.ward_id
              left join ward_rooms r on r.id=x.room_id join patients p on p.id=x.patient_id join admissions a on a.id=x.admission_id
            where x.admission_id=:admission and x.active=true
            """,Map.of("admission",admissionId),"No active bed assignment was found for this admission.");
    }

    @Transactional
    public Map<String,Object> release(GovCarePrincipal actor, UUID admissionId, ReleaseBedRequest input) {
        Map<String,Object> admission=admission(admissionId,true); UUID hospital=support.uuid(admission.get("hospital_id")); support.requireHospitalAccess(actor,hospital);
        Map<String,Object> current=sql.required("select * from patient_bed_assignments where admission_id=:admission and active=true for update",Map.of("admission",admissionId),"No active bed assignment was found.");
        UUID bedId=support.uuid(current.get("bed_id")); Map<String,Object> bed=support.bed(bedId,true); UUID patient=support.uuid(current.get("patient_id"));
        support.requireNoTransfer(admissionId);
        support.requireSource(admissionId,patient,bedId,support.uuid(current.get("ward_id")));
        if (!"active".equals(admission.get("status")) || admission.get("discharged_at")!=null
                || !patient.equals(admission.get("patient_id")) || !bedId.equals(admission.get("bed_id")))
            throw ApiException.conflict("The admission is closed or the assignment has changed.");
        Map<String,Object> p=new HashMap<>();p.put("admission",admissionId);p.put("bed",bedId);p.put("actor",actor.id());p.put("reason",support.clean(input.reason()));
        sql.update("update patient_bed_assignments set active=false,released_by=:actor,released_at=now(),release_reason=:reason where admission_id=:admission and active=true",p);
        sql.update("update beds set status='CLEANING',current_patient_id=null,current_admission_id=null,reserved_patient_id=null,reserved_until=null,updated_by=:actor,version=version+1 where id=:bed",p);
        if(input.discharge()) sql.update("update admissions set bed_id=null,ward_id=null,status='completed',discharged_at=coalesce(discharged_at,now()),updated_by=:actor,updated_at=now() where id=:admission",p);
        else sql.update("update admissions set bed_id=null,updated_by=:actor,updated_at=now() where id=:admission",p);
        support.movement(patient,admissionId,null,input.discharge()?"DISCHARGED":"BED_RELEASED",hospital,hospital,support.uuid(current.get("ward_id")),null,bedId,null,actor,input.reason());
        support.audit(actor,"BED_RELEASED","beds",bedId,bed,Map.of("status","CLEANING","reason",Objects.toString(input.reason(),"")));
        return Map.of("admissionId",admissionId.toString(),"bedId",bedId.toString(),"bedStatus","CLEANING","released",true);
    }

    private Map<String,Object> checkedBed(Map<String,Object> admission, UUID bedId, BedSuggestionRequest requirements,
                                          UUID reservationId, boolean allowReserved) {
        var bed=support.bed(bedId,true);
        validateBedHospital(bed,support.uuid(admission.get("hospital_id")));
        sql.required("select id from wards where id=:id for share",Map.of("id",bed.get("ward_id")),"Ward not found.");
        support.lockRoom(bed,admission.get("patient_gender"));
        var candidate=candidates(admission,requirements,bedId).stream().findFirst()
                .orElseThrow(()->ApiException.conflict("Bed unavailable or reservation expired. Refresh available beds."));
        if ((!allowReserved && candidate.get("reservationId")!=null)
                || (reservationId!=null && !reservationId.toString().equals(candidate.get("reservationId"))))
            throw ApiException.conflict("The reservation changed or expired. Refresh available beds.");
        if (!Boolean.TRUE.equals(candidate.get("suitable")))
            throw ApiException.unprocessable("Incompatible bed. " + candidate.get("warnings"));
        return bed;
    }

    public Map<String,Object> receivingBed(Map<String,Object> transfer, UUID bedId, boolean reserved) {
        var source=admission(support.uuid(transfer.get("source_admission_id")),true);
        if (!source.get("patient_id").equals(transfer.get("patient_id"))
                || !source.get("hospital_id").equals(transfer.get("source_hospital_id"))
                || !"active".equals(source.get("patient_status")))
            throw ApiException.conflict("Check the sending admission and patient.");
        UUID destination=support.uuid(transfer.get("destination_hospital_id"));
        support.hospital(destination);
        support.expireReservations(destination);
        var requirements=new BedSuggestionRequest(Objects.toString(transfer.get("requested_ward_type"),null),null,null,
                Boolean.TRUE.equals(transfer.get("isolation_required")),Boolean.TRUE.equals(transfer.get("oxygen_required")),
                Boolean.TRUE.equals(transfer.get("ventilator_required")),false);
        var target=new HashMap<>(source);
        target.put("hospital_id",destination);
        var bed=checkedBed(target,bedId,requirements,null,reserved);
        if (reserved && (!"RESERVED".equals(bed.get("status")) || !bed.get("ward_id").equals(transfer.get("destination_ward_id"))))
            throw ApiException.conflict("The receiving bed reservation expired or changed.");
        return bed;
    }

    void checkTransferReservation(GovCarePrincipal actor, Map<String,Object> transfer) {
        var row=eligible(actor,support.uuid(transfer.get("admission_id")),true,true);
        var requirements=new BedSuggestionRequest(null,null,null,Boolean.TRUE.equals(transfer.get("isolation_required")),false,false,false);
        var bed=checkedBed(row,support.uuid(transfer.get("destination_bed_id")),requirements,null,true);
        if (!"RESERVED".equals(bed.get("status")) || !transfer.get("destination_ward_id").equals(bed.get("ward_id"))
                || !transfer.get("source_bed_id").equals(row.get("bed_id")))
            throw ApiException.conflict("The transfer reservation or assignment changed.");
    }

    private Map<String,Object> admission(UUID id, boolean lock){return sql.required("""
        select a.*,exists(select 1 from inter_hospital_transfers t where t.destination_admission_id=a.id
             and t.patient_id=a.patient_id and t.destination_hospital_id=a.hospital_id
             and t.status in ('ADMISSION_CONFIRMED','COMPLETED')) received,p.status::text patient_status,p.hospital_id patient_hospital,p.gender::text patient_gender,p.date_of_birth,p.full_name patient_name,p.patient_no
        from admissions a join patients p on p.id=a.patient_id where a.id=:id
        """+(lock?" for update":""),Map.of("id",id),"Admission not found.");}
    private Map<String,Object> reservation(UUID id){return sql.required("select id::text id,patient_id::text \"patientId\",admission_request_id::text \"admissionId\",bed_id::text \"bedId\",priority,status,reserved_at \"reservedAt\",expires_at \"expiresAt\" from bed_reservations where id=:id",Map.of("id",id),"Reservation not found.");}
    private void validateBedHospital(Map<String,Object> bed, UUID hospital){if(!hospital.equals(support.uuid(bed.get("hospital_id"))))throw ApiException.badRequest("The selected bed belongs to another hospital.");}
    private String priority(String value){String p=support.upper(value,"ROUTINE");return Set.of("ROUTINE","URGENT","EMERGENCY","ICU_PRIORITY","ISOLATION_PRIORITY").contains(p)?p:"ROUTINE";}
    private boolean compatible(String restriction,String value){String r=support.upper(restriction,"ANY");String v=support.upper(value,"ANY");return "ANY".equals(r)||"ANY".equals(v)||r.equals(v);}
    private int facility(int score,boolean required,boolean available,String label,List<String> reasons,List<String> warnings){if(!required)return score;if(available){reasons.add(label+" available");return score+25;}warnings.add(label+" required but unavailable");return score-100;}
    private String ageRestriction(Object dob){if(dob==null)return "ANY";try{java.time.LocalDate date=dob instanceof java.time.LocalDate d?d:java.time.LocalDate.parse(dob.toString());return java.time.Period.between(date,java.time.LocalDate.now(ZoneOffset.UTC)).getYears()<14?"PAEDIATRIC":"ADULT";}catch(Exception e){return "ANY";}}
}
