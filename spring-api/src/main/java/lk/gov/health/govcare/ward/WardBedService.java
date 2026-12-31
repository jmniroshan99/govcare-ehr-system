package lk.gov.health.govcare.ward;

import lk.gov.health.govcare.common.ApiException;
import lk.gov.health.govcare.common.SqlSupport;
import lk.gov.health.govcare.security.GovCarePrincipal;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

import static lk.gov.health.govcare.ward.WardDtos.*;

@Service
public class WardBedService {
    private static final Set<String> WARD_STATUSES = Set.of("ACTIVE","INACTIVE","TEMPORARILY_CLOSED","FULL","QUARANTINED","MAINTENANCE");
    private static final Set<String> BED_STATUSES = Set.of("AVAILABLE","RESERVED","OCCUPIED","CLEANING","BLOCKED","MAINTENANCE","OUT_OF_SERVICE","INFECTION_CONTROL","PENDING_DISCHARGE");
    private static final Set<String> BED_TYPES = Set.of("STANDARD","PAEDIATRIC","MATERNITY","ICU","HDU","ISOLATION","BARIATRIC","OBSERVATION","EMERGENCY","COT");

    private final SqlSupport sql;
    private final WardWorkflowSupport support;

    public WardBedService(SqlSupport sql, WardWorkflowSupport support) {
        this.sql = sql;
        this.support = support;
    }

    public Map<String,Object> dashboard(GovCarePrincipal actor, UUID hospitalId) {
        UUID hospital = support.scopedHospital(actor, hospitalId);
        support.expireReservations(hospital);
        Map<String,Object> summary = sql.required("""
            select count(*) "totalBeds",
                   (select count(*) from admissions adm where adm.hospital_id=:hospital and adm.status='active'
                    and adm.discharged_at is null and not exists (select 1 from mortuary_cases m
                    where m.admission_id=adm.id and m.clinical='CONFIRMED')) "clinicalCensus",
                   count(*) filter(where %s) "availableBeds",
                   count(*) filter(where b.status='OCCUPIED') "occupiedBeds",
                   count(*) filter(where b.status='RESERVED') "reservedBeds",
                   count(*) filter(where b.status='CLEANING') "cleaningBeds",
                   count(*) filter(where b.status in ('BLOCKED','INFECTION_CONTROL','OUT_OF_SERVICE')) "blockedBeds",
                   count(*) filter(where b.status='MAINTENANCE') "maintenanceBeds",
                   case when count(*)=0 then 0 else round(100.0*count(*) filter(where b.status='OCCUPIED')/count(*),1) end "occupancyPercent"
            from beds b join wards w on w.id=b.ward_id where b.hospital_id=:hospital
            """.formatted(WardWorkflowSupport.AVAILABLE), Map.of("hospital", hospital), "Unable to load bed summary.");
        return Map.of("hospitalId", hospital.toString(), "summary", summary, "wards", listWards(actor, hospital));
    }

    public List<Map<String,Object>> listWards(GovCarePrincipal actor, UUID hospitalId) {
        UUID hospital = support.scopedHospital(actor, hospitalId);
        support.expireReservations(hospital);
        return sql.list("""
            select w.id::text id,w.hospital_id::text "hospitalId",h.name "hospitalName",
                   w.department_id::text "departmentId",d.name "departmentName",
                   w.ward_code "wardCode",w.name "wardName",w.ward_type "wardType",w.category,
                   w.building,w.floor,w.gender_restriction "genderRestriction",w.age_restriction "ageRestriction",
                   w.isolation_capable "isolationCapable",w.nurse_station "nurseStation",w.phone,
                   w.operational_status status,
                   count(b.id) "totalBeds",
                   count(b.id) filter(where %1$s) "availableBeds",
                   count(b.id) filter(where b.status='OCCUPIED') "occupiedBeds",
                   count(b.id) filter(where b.status='RESERVED') "reservedBeds",
                   count(b.id) filter(where b.status='CLEANING') "cleaningBeds",
                   count(b.id) filter(where b.status in ('BLOCKED','INFECTION_CONTROL','OUT_OF_SERVICE')) "blockedBeds",
                   count(b.id) filter(where b.status='MAINTENANCE') "maintenanceBeds",
                   count(b.id) filter(where (b.isolation_support or w.isolation_capable) and %1$s) "isolationBeds",
                   case when count(b.id)=0 then 0 else round(100.0*count(b.id) filter(where b.status='OCCUPIED')/count(b.id),1) end "occupancyPercent"
            from wards w join hospitals h on h.id=w.hospital_id
              left join departments d on d.id=w.department_id left join beds b on b.ward_id=w.id
            where w.hospital_id=:hospital
            group by w.id,h.name,d.name order by w.name
            """.formatted(WardWorkflowSupport.AVAILABLE), Map.of("hospital", hospital));
    }

    public Map<String,Object> wardDetail(GovCarePrincipal actor, UUID wardId) {
        Map<String,Object> ward = support.ward(wardId);
        support.requireHospitalAccess(actor, support.uuid(ward.get("hospital_id")));
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("ward", sql.required("""
            select w.id::text id,w.hospital_id::text "hospitalId",w.department_id::text "departmentId",
              w.ward_code "wardCode",w.name "wardName",w.ward_type "wardType",w.category,w.building,w.floor,
              w.gender_restriction "genderRestriction",w.age_restriction "ageRestriction",w.isolation_capable "isolationCapable",
              w.nurse_station "nurseStation",w.ward_manager_id::text "wardManagerId",
              w.responsible_consultant_id::text "responsibleConsultantId",w.phone,w.operational_status status,
              w.created_at "createdAt",w.updated_at "updatedAt"
            from wards w where w.id=:id
            """, Map.of("id", wardId), "Ward not found."));
        result.put("rooms", listRooms(actor, wardId));
        result.put("beds", listBeds(actor, support.uuid(ward.get("hospital_id")), wardId, null, null, null, false));
        return result;
    }

    @Transactional
    public Map<String,Object> createWard(GovCarePrincipal actor, WardRequest input) {
        UUID hospital = support.scopedHospital(actor, input.hospitalId());
        validateDepartment(input.departmentId(),hospital);
        String status = wardStatus(input.status());
        UUID id = UUID.randomUUID();
        Map<String,Object> p = new HashMap<>();
        p.put("id",id); p.put("hospital",hospital); p.put("department",input.departmentId());
        p.put("code",input.wardCode().trim().toUpperCase(Locale.ROOT)); p.put("name",input.wardName().trim());
        p.put("type",support.upper(input.wardType(),"GENERAL_MEDICAL_WARD")); p.put("category",category(input.wardType(), input.genderRestriction()));
        p.put("building",support.clean(input.building())); p.put("floor",support.clean(input.floor()));
        p.put("gender",support.upper(input.genderRestriction(),"ANY")); p.put("age",support.upper(input.ageRestriction(),"ANY"));
        p.put("isolation",input.isolationCapable()); p.put("station",support.clean(input.nurseStation()));
        p.put("manager",input.wardManagerId()); p.put("consultant",input.responsibleConsultantId()); p.put("phone",support.clean(input.phone()));
        p.put("status",status); p.put("actor",actor.id());
        sql.update("""
            insert into wards(id,hospital_id,department_id,ward_no,ward_code,name,ward_type,category,building,floor,
              gender_restriction,age_restriction,isolation_capable,nurse_station,ward_manager_id,responsible_consultant_id,
              phone,status,operational_status,created_by,updated_by)
            values(:id,:hospital,:department,:code,:code,:name,:type,:category,:building,:floor,:gender,:age,:isolation,
              :station,:manager,:consultant,:phone,case when :status='ACTIVE' then 'active'::record_status else 'inactive'::record_status end,:status,:actor,:actor)
            """, p);
        support.audit(actor,"WARD_CREATED","wards",id,null,p);
        return wardDetail(actor,id);
    }

    @Transactional
    public Map<String,Object> updateWard(GovCarePrincipal actor, UUID wardId, WardRequest input) {
        Map<String,Object> existing = support.ward(wardId);
        UUID hospital = support.uuid(existing.get("hospital_id"));
        support.requireHospitalAccess(actor,hospital);
        validateDepartment(input.departmentId(),hospital);
        Map<String,Object> p = new HashMap<>();
        p.put("id",wardId); p.put("department",input.departmentId()); p.put("code",input.wardCode().trim().toUpperCase(Locale.ROOT));
        p.put("name",input.wardName().trim()); p.put("type",support.upper(input.wardType(),"GENERAL_MEDICAL_WARD"));
        p.put("category",category(input.wardType(), input.genderRestriction())); p.put("building",support.clean(input.building()));
        p.put("floor",support.clean(input.floor())); p.put("gender",support.upper(input.genderRestriction(),"ANY"));
        p.put("age",support.upper(input.ageRestriction(),"ANY")); p.put("isolation",input.isolationCapable());
        p.put("station",support.clean(input.nurseStation())); p.put("manager",input.wardManagerId());
        p.put("consultant",input.responsibleConsultantId()); p.put("phone",support.clean(input.phone()));
        p.put("status",wardStatus(input.status())); p.put("actor",actor.id());
        sql.update("""
            update wards set department_id=:department,ward_no=:code,ward_code=:code,name=:name,ward_type=:type,
              category=:category,building=:building,floor=:floor,gender_restriction=:gender,age_restriction=:age,
              isolation_capable=:isolation,nurse_station=:station,ward_manager_id=:manager,
              responsible_consultant_id=:consultant,phone=:phone,
              status=case when :status='ACTIVE' then 'active'::record_status else 'inactive'::record_status end,operational_status=:status,updated_by=:actor
            where id=:id
            """, p);
        support.audit(actor,"WARD_UPDATED","wards",wardId,existing,p);
        return wardDetail(actor,wardId);
    }

    public List<Map<String,Object>> listRooms(GovCarePrincipal actor, UUID wardId) {
        Map<String,Object> ward = support.ward(wardId);
        support.requireHospitalAccess(actor,support.uuid(ward.get("hospital_id")));
        support.expireReservations(support.uuid(ward.get("hospital_id")));
        return sql.list("""
            select r.id::text id,r.ward_id::text "wardId",r.room_number "roomNumber",r.room_name "roomName",
              r.room_type "roomType",r.floor,r.maximum_beds "maximumBeds",r.gender_restriction "genderRestriction",
              r.isolation_room "isolationRoom",r.negative_pressure_room "negativePressureRoom",
              r.oxygen_available "oxygenAvailable",r.ventilator_support "ventilatorSupport",
              r.bathroom_available "bathroomAvailable",r.status,
              count(b.id) "bedCount",count(b.id) filter(where %1$s) "availableBeds"
            from ward_rooms r join wards w on w.id=r.ward_id left join beds b on b.room_id=r.id and b.ward_id=w.id where r.ward_id=:ward
            group by r.id order by r.room_number
            """.formatted(WardWorkflowSupport.AVAILABLE), Map.of("ward",wardId));
    }

    @Transactional
    public Map<String,Object> createRoom(GovCarePrincipal actor, UUID wardId, RoomRequest input) {
        Map<String,Object> ward = support.ward(wardId);
        support.requireHospitalAccess(actor,support.uuid(ward.get("hospital_id")));
        UUID id=UUID.randomUUID();
        Map<String,Object> p=roomParams(id,wardId,input,actor.id());
        sql.update("""
            insert into ward_rooms(id,ward_id,room_number,room_name,room_type,floor,maximum_beds,gender_restriction,
              isolation_room,negative_pressure_room,oxygen_available,ventilator_support,bathroom_available,status,created_by,updated_by)
            values(:id,:ward,:number,:name,:type,:floor,:maxBeds,:gender,:isolation,:negativePressure,:oxygen,:ventilator,:bathroom,:status,:actor,:actor)
            """,p);
        support.audit(actor,"ROOM_CREATED","ward_rooms",id,null,p);
        return sql.required("select id::text id,ward_id::text \"wardId\",room_number \"roomNumber\",room_name \"roomName\",room_type \"roomType\",status from ward_rooms where id=:id",Map.of("id",id),"Room not found.");
    }

    @Transactional
    public Map<String,Object> updateRoom(GovCarePrincipal actor, UUID wardId, UUID roomId, RoomRequest input) {
        Map<String,Object> ward=support.ward(wardId); support.requireHospitalAccess(actor,support.uuid(ward.get("hospital_id")));
        Map<String,Object> p=roomParams(roomId,wardId,input,actor.id());
        int changed=sql.update("""
            update ward_rooms set room_number=:number,room_name=:name,room_type=:type,floor=:floor,maximum_beds=:maxBeds,
              gender_restriction=:gender,isolation_room=:isolation,negative_pressure_room=:negativePressure,
              oxygen_available=:oxygen,ventilator_support=:ventilator,bathroom_available=:bathroom,status=:status,updated_by=:actor
            where id=:id and ward_id=:ward
            """,p);
        if(changed==0) throw ApiException.notFound("Room not found in this ward.");
        support.audit(actor,"ROOM_UPDATED","ward_rooms",roomId,null,p);
        return sql.required("select id::text id,ward_id::text \"wardId\",room_number \"roomNumber\",room_name \"roomName\",room_type \"roomType\",status from ward_rooms where id=:id",Map.of("id",roomId),"Room not found.");
    }

    public List<Map<String,Object>> listBeds(GovCarePrincipal actor, UUID hospitalId, UUID wardId, UUID roomId,
                                             String status, String bedType, boolean availableOnly) {
        UUID hospital=support.scopedHospital(actor,hospitalId);
        support.expireReservations(hospital);
        Map<String,Object> p=new HashMap<>(); p.put("hospital",hospital); p.put("ward",wardId); p.put("room",roomId);
        p.put("status",status==null?null:support.upper(status,null)); p.put("type",bedType==null?null:support.upper(bedType,null));
        p.put("custodyAdmin",Set.of("super_admin","hospital_admin").contains(actor.role()));
        p.put("staff",actor.id());p.put("dept",actor.departmentId());
        StringBuilder q=new StringBuilder("""
            select b.id::text id,b.hospital_id::text "hospitalId",b.ward_id::text "wardId",b.room_id::text "roomId",
              (select m.id from mortuary_cases m where m.admission_id=b.current_admission_id and m.clinical='CONFIRMED'
                and m.custody='WARD' and (:custodyAdmin or m.clinician_id=:staff or m.department_id=:dept)) "transferCase",
              b.bed_no "bedNumber",b.bed_code "bedCode",b.bed_type "bedType",b.status,
              b.gender_restriction "genderRestriction",b.age_restriction "ageRestriction",
              (b.isolation_support or w.isolation_capable) "isolationSupport",b.oxygen_support "oxygenSupport",b.ventilator_support "ventilatorSupport",
              b.monitor_support "monitorSupport",b.electric_bed "electricBed",b.accessible_bed "accessibleBed",
              b.current_patient_id::text "currentPatientId",b.current_admission_id::text "currentAdmissionId",
              b.reserved_patient_id::text "reservedPatientId",b.reserved_until "reservedUntil",b.blocked_reason "blockedReason",
              w.name "wardName",w.ward_code "wardCode",r.room_number "roomNumber",r.room_name "roomName",
              p.patient_no "patientNumber",p.full_name "patientName",p.gender::text "patientGender",p.date_of_birth "patientDateOfBirth",
              a.admission_no "admissionNumber",a.admitted_at "admittedAt",u.full_name "responsibleDoctor",
              (%s) "allocatable"
            from beds b join wards w on w.id=b.ward_id left join ward_rooms r on r.id=b.room_id
              left join patients p on p.id=b.current_patient_id left join admissions a on a.id=b.current_admission_id
              left join app_users u on u.id=a.consultant_id
            where b.hospital_id=:hospital
            """.formatted(WardWorkflowSupport.AVAILABLE));
        if(wardId!=null) q.append(" and b.ward_id=:ward");
        if(roomId!=null) q.append(" and b.room_id=:room");
        if(status!=null&&!status.isBlank()) q.append(" and b.status=:status");
        if(bedType!=null&&!bedType.isBlank()) q.append(" and b.bed_type=:type");
        if(availableOnly || "AVAILABLE".equals(p.get("status"))) q.append(" and ").append(WardWorkflowSupport.AVAILABLE);
        q.append(" order by w.name,r.room_number,b.bed_no");
        return sql.list(q.toString(),p);
    }

    public List<Map<String,Object>> availableBedsForWard(GovCarePrincipal actor, UUID wardId, String bedType, boolean isolationRequired) {
        Map<String,Object> ward=support.ward(wardId);
        UUID hospital=support.uuid(ward.get("hospital_id"));
        support.requireHospitalAccess(actor,hospital);
        support.expireReservations(hospital);
        Map<String,Object> params=new HashMap<>();
        params.put("hospital",hospital);
        params.put("ward",wardId);
        params.put("type",bedType==null||bedType.isBlank()?null:support.upper(bedType,null));
        params.put("isolation",isolationRequired);
        StringBuilder query=new StringBuilder("""
            select b.id::text id,b.hospital_id::text "hospitalId",b.ward_id::text "wardId",b.room_id::text "roomId",
              b.bed_no "bedNumber",b.bed_code "bedCode",b.bed_type "bedType",b.status,
              b.gender_restriction "genderRestriction",b.age_restriction "ageRestriction",
              (b.isolation_support or w.isolation_capable) "isolationSupport",b.oxygen_support "oxygenSupport",b.ventilator_support "ventilatorSupport",
              b.monitor_support "monitorSupport",b.electric_bed "electricBed",b.accessible_bed "accessibleBed",
              w.name "wardName",w.ward_code "wardCode",r.room_number "roomNumber",r.room_name "roomName"
            from beds b join wards w on w.id=b.ward_id left join ward_rooms r on r.id=b.room_id
            where b.hospital_id=:hospital and b.ward_id=:ward and %s
            """.formatted(WardWorkflowSupport.AVAILABLE));
        if(bedType!=null&&!bedType.isBlank()) query.append(" and b.bed_type=:type");
        if(isolationRequired) query.append(" and (b.isolation_support=true or w.isolation_capable=true)");
        query.append(" order by r.room_number,b.bed_no");
        return sql.list(query.toString(),params);
    }

    public List<Map<String,Object>> admittedPatients(GovCarePrincipal actor, UUID wardId) {
        Map<String,Object> ward=support.ward(wardId);
        UUID hospital=support.uuid(ward.get("hospital_id"));
        support.requireHospitalAccess(actor,hospital);
        return sql.list("""
            select p.id::text id,p.patient_no "patientNumber",p.full_name "patientName",p.profile_photo_url "profilePhotoUrl",
              p.date_of_birth "dateOfBirth",govcare_patient_age_years(p.date_of_birth) "ageYears",p.gender::text gender,
              p.blood_group "bloodGroup",p.allergies,p.risk_flags "riskFlags",p.chronic_diseases "chronicDiseases",
              a.id::text "admissionId",a.admission_no "admissionNumber",a.admitted_at "admittedAt",a.priority::text priority,
              a.reason "admissionReason",a.provisional_diagnosis "provisionalDiagnosis",a.isolation_required "isolationRequired",
              w.id::text "wardId",w.ward_code "wardCode",w.name "wardName",
              b.id::text "bedId",b.bed_code "bedCode",b.bed_no "bedNumber",r.room_number "roomNumber",
              coalesce(doc.full_name,creator.full_name) "responsibleDoctor",
              case when c.vital_signs is null or c.vital_signs='{}'::jsonb then 'No vitals recorded' else 'Vitals recorded' end "latestVitalStatus",
              c.vital_signs "latestVitals"
            from admissions a join patients p on p.id=a.patient_id join wards w on w.id=a.ward_id
              join patient_bed_assignments x on x.admission_id=a.id and x.active=true
              join beds b on b.id=x.bed_id left join ward_rooms r on r.id=x.room_id
              left join app_users doc on doc.id=a.consultant_id left join app_users creator on creator.id=a.created_by
              left join lateral (
                select con.vital_signs from consultations con
                where con.patient_id=p.id and con.hospital_id=a.hospital_id
                order by con.updated_at desc limit 1
              ) c on true
            where a.hospital_id=:hospital and a.ward_id=:ward and a.status='active' and a.discharged_at is null
            and not exists(select 1 from mortuary_cases m where m.admission_id=a.id and m.clinical='CONFIRMED')
            order by b.bed_no,p.full_name
            """,Map.of("hospital",hospital,"ward",wardId));
    }

    @Transactional
    public Map<String,Object> createBed(GovCarePrincipal actor, UUID wardId, BedRequest input) {
        Map<String,Object> ward=support.ward(wardId); UUID hospital=support.uuid(ward.get("hospital_id")); support.requireHospitalAccess(actor,hospital);
        if(input.roomId()!=null) validateRoom(input.roomId(),wardId);
        UUID id=UUID.randomUUID(); String code=input.bedCode()==null||input.bedCode().isBlank()?"BED-"+id.toString().substring(0,8).toUpperCase(Locale.ROOT):input.bedCode().trim().toUpperCase(Locale.ROOT);
        String type=support.upper(input.bedType(),"STANDARD"); if(!BED_TYPES.contains(type)) throw ApiException.badRequest("Unsupported bed type.");
        Map<String,Object> p=new HashMap<>(); p.put("id",id);p.put("hospital",hospital);p.put("ward",wardId);p.put("room",input.roomId());
        p.put("number",input.bedNumber().trim());p.put("code",code);p.put("type",type);p.put("gender",support.upper(input.genderRestriction(),"ANY"));
        p.put("age",support.upper(input.ageRestriction(),"ANY"));p.put("isolation",input.isolationSupport());p.put("oxygen",input.oxygenSupport());
        p.put("ventilator",input.ventilatorSupport());p.put("monitor",input.monitorSupport());p.put("electric",input.electricBed());p.put("accessible",input.accessibleBed());p.put("actor",actor.id());
        sql.update("""
            insert into beds(id,hospital_id,ward_id,room_id,bed_no,bed_code,bed_type,status,gender_restriction,age_restriction,
              isolation_support,oxygen_support,ventilator_support,monitor_support,electric_bed,accessible_bed,created_by,updated_by)
            values(:id,:hospital,:ward,:room,:number,:code,:type,'AVAILABLE',:gender,:age,:isolation,:oxygen,:ventilator,:monitor,:electric,:accessible,:actor,:actor)
            """,p);
        support.audit(actor,"BED_CREATED","beds",id,null,p);
        return bedDetail(actor,id);
    }

    @Transactional
    public Map<String,Object> createBeds(GovCarePrincipal actor, UUID wardId, BulkBedRequest input) {
        Map<String,Object> ward=support.ward(wardId);
        UUID hospital=support.uuid(ward.get("hospital_id"));
        support.requireHospitalAccess(actor,hospital);
        if(input.roomId()!=null) validateRoom(input.roomId(),wardId);
        String type=support.upper(input.bedType(),"STANDARD");
        if(!BED_TYPES.contains(type)) throw ApiException.badRequest("Unsupported bed type.");

        String numberPrefix=input.numberPrefix().trim().toUpperCase(Locale.ROOT);
        String requestedCodePrefix=support.clean(input.codePrefix());
        String wardCode=Objects.toString(ward.get("ward_code"),"WARD").trim().toUpperCase(Locale.ROOT);
        String codePrefix=(requestedCodePrefix==null?wardCode+"-"+numberPrefix:requestedCodePrefix.toUpperCase(Locale.ROOT));
        if(!codePrefix.matches("[A-Z0-9][A-Z0-9_-]{0,23}")) throw ApiException.badRequest("Invalid bed code prefix.");

        Map<String,Object> p=new HashMap<>();
        p.put("hospital",hospital);p.put("ward",wardId);p.put("room",input.roomId());
        p.put("numberPrefix",numberPrefix);p.put("codePrefix",codePrefix);p.put("start",input.startNumber());
        p.put("count",input.count());p.put("padding",input.padding());p.put("type",type);
        p.put("gender",support.upper(input.genderRestriction(),"ANY"));p.put("age",support.upper(input.ageRestriction(),"ANY"));
        p.put("isolation",input.isolationSupport());p.put("oxygen",input.oxygenSupport());
        p.put("ventilator",input.ventilatorSupport());p.put("monitor",input.monitorSupport());
        p.put("electric",input.electricBed());p.put("accessible",input.accessibleBed());p.put("actor",actor.id());

        if(input.roomId()!=null) {
            Map<String,Object> capacity=sql.required("""
                    select r.maximum_beds "maximumBeds",count(b.id)::int "currentBeds"
                    from ward_rooms r left join beds b on b.room_id=r.id
                    where r.id=:room and r.ward_id=:ward group by r.id
                    """,p,"Room not found in this ward.");
            int maximum=((Number)capacity.get("maximumBeds")).intValue();
            int current=((Number)capacity.get("currentBeds")).intValue();
            if(current+input.count()>maximum) throw ApiException.conflict("This batch exceeds the selected room's maximum bed capacity.");
        }

        Map<String,Object> duplicate=sql.required("""
                with generated as (
                  select :numberPrefix||lpad((:start+s)::text,:padding,'0') bed_number,
                         :codePrefix||lpad((:start+s)::text,:padding,'0') bed_code
                  from generate_series(0,:count-1) s
                )
                select count(*)::int duplicates from beds b join generated g
                  on (b.ward_id=:ward and b.bed_no=g.bed_number)
                  or (b.hospital_id=:hospital and b.bed_code=g.bed_code)
                """,p,"Unable to validate bed numbers.");
        if(((Number)duplicate.get("duplicates")).intValue()>0) throw ApiException.conflict("One or more generated bed numbers or codes already exist.");

        List<Map<String,Object>> created=sql.list("""
                with generated as (
                  select :numberPrefix||lpad((:start+s)::text,:padding,'0') bed_number,
                         :codePrefix||lpad((:start+s)::text,:padding,'0') bed_code
                  from generate_series(0,:count-1) s
                ), inserted as (
                  insert into beds(id,hospital_id,ward_id,room_id,bed_no,bed_code,bed_type,status,
                    gender_restriction,age_restriction,isolation_support,oxygen_support,ventilator_support,
                    monitor_support,electric_bed,accessible_bed,created_by,updated_by)
                  select gen_random_uuid(),:hospital,:ward,:room,g.bed_number,g.bed_code,:type,'AVAILABLE',
                    :gender,:age,:isolation,:oxygen,:ventilator,:monitor,:electric,:accessible,:actor,:actor
                  from generated g
                  returning id,bed_no,bed_code,bed_type,status
                )
                select id::text,bed_no "bedNumber",bed_code "bedCode",bed_type "bedType",status
                from inserted order by bed_no
                """,p);
        sql.update("update wards set capacity=(select count(*) from beds where ward_id=:ward),updated_by=:actor where id=:ward",p);
        support.audit(actor,"BEDS_BULK_CREATED","wards",wardId,null,Map.of(
                "count",created.size(),"numberPrefix",numberPrefix,"codePrefix",codePrefix,
                "startNumber",input.startNumber(),"bedType",type
        ));
        return Map.of("wardId",wardId.toString(),"createdCount",created.size(),"items",created);
    }

    public Map<String,Object> bedDetail(GovCarePrincipal actor, UUID bedId) {
        Map<String,Object> bed=support.bed(bedId,false); support.requireHospitalAccess(actor,support.uuid(bed.get("hospital_id")));
        return listBeds(actor,support.uuid(bed.get("hospital_id")),support.uuid(bed.get("ward_id")),support.uuid(bed.get("room_id")),null,null,false)
                .stream().filter(x->bedId.toString().equals(x.get("id"))).findFirst().orElseThrow(()->ApiException.notFound("Bed not found."));
    }

    @Transactional
    public Map<String,Object> updateBed(GovCarePrincipal actor, UUID bedId, BedRequest input) {
        Map<String,Object> bed=support.bed(bedId,true); UUID hospital=support.uuid(bed.get("hospital_id")); support.requireHospitalAccess(actor,hospital);
        UUID wardId=support.uuid(bed.get("ward_id")); if(input.roomId()!=null) validateRoom(input.roomId(),wardId);
        String type=support.upper(input.bedType(),"STANDARD"); if(!BED_TYPES.contains(type)) throw ApiException.badRequest("Unsupported bed type.");
        Map<String,Object> p=new HashMap<>();p.put("id",bedId);p.put("room",input.roomId());p.put("number",input.bedNumber().trim());
        p.put("code",input.bedCode()==null||input.bedCode().isBlank()?bed.get("bed_code"):input.bedCode().trim().toUpperCase(Locale.ROOT));p.put("type",type);
        p.put("gender",support.upper(input.genderRestriction(),"ANY"));p.put("age",support.upper(input.ageRestriction(),"ANY"));p.put("isolation",input.isolationSupport());
        p.put("oxygen",input.oxygenSupport());p.put("ventilator",input.ventilatorSupport());p.put("monitor",input.monitorSupport());p.put("electric",input.electricBed());p.put("accessible",input.accessibleBed());p.put("actor",actor.id());
        sql.update("""
            update beds set room_id=:room,bed_no=:number,bed_code=:code,bed_type=:type,gender_restriction=:gender,
              age_restriction=:age,isolation_support=:isolation,oxygen_support=:oxygen,ventilator_support=:ventilator,
              monitor_support=:monitor,electric_bed=:electric,accessible_bed=:accessible,updated_by=:actor,version=version+1
            where id=:id
            """,p);
        support.audit(actor,"BED_UPDATED","beds",bedId,bed,p);
        return bedDetail(actor,bedId);
    }

    @Transactional
    public Map<String,Object> changeBedStatus(GovCarePrincipal actor, UUID bedId, BedStatusRequest input) {
        Map<String,Object> bed=support.bed(bedId,true); support.requireHospitalAccess(actor,support.uuid(bed.get("hospital_id")));
        String next=support.upper(input.status(),null); if(!BED_STATUSES.contains(next)) throw ApiException.badRequest("Unsupported bed status.");
        String current=Objects.toString(bed.get("status"),"");
        if ("CLEANING".equals(current) && !Set.of("CLEANING","AVAILABLE").contains(next)
                && sql.one("select id from mortuary_cases where bed_id=:id and dispatched_at is not null and bed_ready_at is null",Map.of("id",bedId)).isPresent())
            throw ApiException.conflict("Complete cleaning before changing this bed.");
        if ("RESERVED".equals(current) || "RESERVED".equals(next) || "OCCUPIED".equals(next))
            throw ApiException.conflict("Use the reservation and allocation workflow for this bed.");
        boolean assigned=bed.get("current_patient_id")!=null || bed.get("current_admission_id")!=null
                || sql.one("select id from patient_bed_assignments where bed_id=:bed and active",Map.of("bed",bedId)).isPresent();
        if ("PENDING_DISCHARGE".equals(next)) {
            if (!assigned || !"OCCUPIED".equals(current))
                throw ApiException.conflict("Only an occupied bed can be marked pending discharge.");
        } else if (assigned || "OCCUPIED".equals(current) || "PENDING_DISCHARGE".equals(current))
            throw ApiException.conflict("Release or transfer the patient before changing the bed status.");
        Map<String,Object> p=new HashMap<>();p.put("id",bedId);p.put("status",next);p.put("reason",support.clean(input.reason()));p.put("actor",actor.id());
        sql.update("update beds set status=:status,blocked_reason=case when :status in ('BLOCKED','MAINTENANCE','INFECTION_CONTROL','OUT_OF_SERVICE') then :reason else null end,updated_by=:actor,version=version+1 where id=:id",p);
        if ("CLEANING".equals(current) && "AVAILABLE".equals(next)) {
            p.put("dept",actor.departmentId());
            var pending=sql.one("""
                select id,department_id from mortuary_cases where bed_id=:id and dispatched_at is not null and bed_ready_at is null for update
                """,p);
            if(pending.isPresent()){
                if(!"CLEANING_CONFIRMED".equals(input.reason()))throw ApiException.conflict("Confirm cleaning and readiness on the Bed Board.");
                if(!Set.of("ward_manager","nurse").contains(actor.role()) || actor.departmentId()==null
                        || !actor.departmentId().equals(pending.get().get("department_id")))
                    throw ApiException.forbidden("Assigned ward cleaning confirmation required.");
                p.put("case",pending.get().get("id"));
                p.put("role",actor.role());
                p.put("evidence",sql.required("""
                    insert into mortuary_events(case_id,hospital_id,actor,actor_role,request_id,action,details)
                    select id,hospital_id,:actor,cast(:role as user_role),gen_random_uuid(),'BED_CLEANING_COMPLETED','{}'::jsonb
                    from mortuary_cases where id=:case returning id
                    """,p,"Unable to save cleaning evidence.").get("id"));
                sql.update("update mortuary_cases set bed_ready_at=clock_timestamp() where id=:case",p);
                sql.update("update beds set last_cleaned_at=clock_timestamp() where id=:id",p);
                sql.update("""
                    update mortuary_tasks set completed_at=clock_timestamp(),owner_id=:actor,evidence=:evidence
                    where case_id=:case and workflow='Bed cleaning' and completed_at is null
                    """,p);
                support.audit(actor,"BED_CLEANING_COMPLETED","mortuary_cases",(UUID)p.get("case"),null,null);
            }
        }
        String action=switch(next){case "BLOCKED","INFECTION_CONTROL","OUT_OF_SERVICE"->"BED_BLOCKED";case "CLEANING"->"BED_MARKED_CLEANING";case "AVAILABLE"->"BED_MARKED_AVAILABLE";default->"BED_UPDATED";};
        support.audit(actor,action,"beds",bedId,Map.of("status",current),Map.of("status",next,"reason",Objects.toString(input.reason(),"")));
        return bedDetail(actor,bedId);
    }

    private void validateRoom(UUID roomId, UUID wardId) {
        if(sql.one("select id from ward_rooms where id=:id and ward_id=:ward",Map.of("id",roomId,"ward",wardId)).isEmpty()) throw ApiException.badRequest("The selected room does not belong to this ward.");
    }

    private void validateDepartment(UUID departmentId, UUID hospitalId) {
        if(departmentId!=null&&sql.one("select id from departments where id=:id and hospital_id=:hospital and status='active'",Map.of("id",departmentId,"hospital",hospitalId)).isEmpty()) {
            throw ApiException.badRequest("The selected department does not belong to this hospital or is inactive.");
        }
    }

    private Map<String,Object> roomParams(UUID id, UUID wardId, RoomRequest input, UUID actor) {
        Map<String,Object> p=new HashMap<>();p.put("id",id);p.put("ward",wardId);p.put("number",input.roomNumber().trim());p.put("name",support.clean(input.roomName()));
        p.put("type",support.upper(input.roomType(),"GENERAL"));p.put("floor",support.clean(input.floor()));p.put("maxBeds",input.maximumBeds());p.put("gender",support.upper(input.genderRestriction(),"ANY"));
        p.put("isolation",input.isolationRoom());p.put("negativePressure",input.negativePressureRoom());p.put("oxygen",input.oxygenAvailable());p.put("ventilator",input.ventilatorSupport());p.put("bathroom",input.bathroomAvailable());
        p.put("status",support.upper(input.status(),"ACTIVE"));p.put("actor",actor);return p;
    }

    private String wardStatus(String value) {String s=support.upper(value,"ACTIVE");if(!WARD_STATUSES.contains(s)) throw ApiException.badRequest("Unsupported ward status.");return s;}
    private String category(String type,String gender){String t=support.upper(type,"");if(t.contains("ICU"))return "icu";if(t.contains("HDU"))return "hdu";if(t.contains("ISOLATION"))return "isolation";if(t.contains("PAEDIATRIC"))return "children";String g=support.upper(gender,"ANY");return "FEMALE".equals(g)?"female":"MALE".equals(g)?"male":"male";}
}
