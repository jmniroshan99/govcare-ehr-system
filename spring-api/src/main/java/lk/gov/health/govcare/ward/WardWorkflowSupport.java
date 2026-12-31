package lk.gov.health.govcare.ward;

import lk.gov.health.govcare.audit.AuditService;
import lk.gov.health.govcare.common.ApiException;
import lk.gov.health.govcare.common.SqlSupport;
import lk.gov.health.govcare.security.GovCarePrincipal;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

@Component
public class WardWorkflowSupport {
    private final SqlSupport sql;
    private final AuditService audit;

    public WardWorkflowSupport(SqlSupport sql, AuditService audit) {
        this.sql = sql;
        this.audit = audit;
    }

    // Use the same predicate for lists, counts and the final check under the bed lock.
    public static final String OPEN_LOCATION = """
            w.hospital_id=b.hospital_id and w.status='active' and w.operational_status='ACTIVE'
            and (b.room_id is null or exists (select 1 from ward_rooms room
                where room.id=b.room_id and room.ward_id=w.id and room.status='ACTIVE'))
            and b.current_patient_id is null and b.current_admission_id is null
            and not exists (select 1 from patient_bed_assignments x where x.bed_id=b.id and x.active)
            """;
    public static final String AVAILABLE = OPEN_LOCATION + """
            and b.status='AVAILABLE' and b.reserved_patient_id is null and b.reserved_until is null
            and not exists (select 1 from bed_reservations br where br.bed_id=b.id and br.status='ACTIVE')
            """;

    // Read-only reporting can run before the next transactional expiry sweep.
    public static final String REPORT_AVAILABLE = "((" + AVAILABLE + ") or (" + OPEN_LOCATION + """
            and b.status='RESERVED' and exists (select 1 from bed_reservations br where br.bed_id=b.id
                and br.hospital_id=b.hospital_id and br.patient_id=b.reserved_patient_id
                and br.status='ACTIVE' and br.expires_at<=now())))
            """;

    @Transactional
    public void expireReservations(UUID hospital) {
        // Lock beds before reservations, just as confirmation and cancellation do.
        sql.update("""
            with due as (
                select b.id,r.id reservation_id from beds b join bed_reservations r on r.bed_id=b.id
                where b.hospital_id=:hospital and r.hospital_id=:hospital and b.status='RESERVED'
                  and b.reserved_patient_id=r.patient_id and r.status='ACTIVE' and r.expires_at<=clock_timestamp()
                  and b.current_patient_id is null and b.current_admission_id is null
                order by b.id for update of b skip locked
            ), expired as (
                update bed_reservations r set status='EXPIRED',cancelled_at=now(),cancellation_reason='Reservation expired'
                from due where r.id=due.reservation_id and r.status='ACTIVE' returning r.bed_id
            )
            update beds b set status='AVAILABLE',reserved_patient_id=null,reserved_until=null,version=version+1
            from expired where b.id=expired.bed_id and b.status='RESERVED'
            """, Map.of("hospital",hospital));
    }

    public void requireSource(UUID admission, UUID patient, UUID bedId, UUID ward) {
        Map<String,Object> bed = bed(bedId,true);
        if (!admission.equals(bed.get("current_admission_id")) || !patient.equals(bed.get("current_patient_id"))
                || !ward.equals(bed.get("ward_id")) || !Set.of("OCCUPIED","PENDING_DISCHARGE").contains(bed.get("status"))) {
            throw ApiException.conflict("The bed and admission do not match. Review the current assignment first.");
        }
    }

    public void requireNoTransfer(UUID admission) {
        if(sql.one("select id from mortuary_cases where admission_id=:id and clinical='CONFIRMED' and custody='WARD'",
                Map.of("id",admission)).isPresent())
            throw ApiException.conflict("Awaiting mortuary transfer. Use the custody handover workflow.");
        if (sql.one("""
                select id from internal_transfer_requests where admission_id=:id
                and status not in ('CANCELLED','REJECTED','COMPLETED')
                """, Map.of("id",admission)).isPresent())
            throw ApiException.conflict("Complete or cancel the current internal transfer first.");
        if (sql.one("""
                select id from inter_hospital_transfers where source_admission_id=:id
                and status not in ('CANCELLED','REJECTED','COMPLETED','ADMISSION_CONFIRMED')
                """,Map.of("id",admission)).isPresent())
            throw ApiException.conflict("Complete or cancel the current inter-hospital transfer first.");
    }

    public void lockRoom(Map<String,Object> bed, Object gender) {
        if (bed.get("room_id")==null) return;
        var room = sql.one("""
            select gender_restriction from ward_rooms where id=:id and ward_id=:ward and status='ACTIVE' for share
            """,Map.of("id",bed.get("room_id"),"ward",bed.get("ward_id")))
                .orElseThrow(() -> ApiException.conflict("The room is closed or belongs to a different ward."));
        String restriction=upper(Objects.toString(room.get("gender_restriction"),null),"ANY");
        if (!"ANY".equals(restriction) && !restriction.equalsIgnoreCase(Objects.toString(gender,"")))
            throw ApiException.unprocessable("Room gender restriction mismatch.");
    }

    public boolean isSuper(GovCarePrincipal actor) {
        return "super_admin".equals(actor.role());
    }

    public UUID scopedHospital(GovCarePrincipal actor, UUID requested) {
        if (isSuper(actor)) {
            if (requested != null) {
                hospital(requested);
                return requested;
            }
            if (actor.hospitalId() != null) return actor.hospitalId();
            Map<String, Object> first = sql.required(
                    "select id from hospitals where status='active' order by name limit 1",
                    Map.of(),
                    "No active hospital is configured."
            );
            return uuid(first.get("id"));
        }
        if (actor.hospitalId() == null) throw ApiException.forbidden("The authenticated account is not assigned to a hospital.");
        if (requested != null && !actor.hospitalId().equals(requested)) {
            throw ApiException.forbidden("You cannot manage another hospital's ward or transfer data.");
        }
        return actor.hospitalId();
    }

    public void requireHospitalAccess(GovCarePrincipal actor, UUID hospitalId) {
        if (!isSuper(actor) && !Objects.equals(actor.hospitalId(), hospitalId)) {
            throw ApiException.forbidden("You cannot access this hospital's ward or transfer data.");
        }
    }

    public Map<String, Object> hospital(UUID hospitalId) {
        return sql.required("select id,name,code from hospitals where id=:id and status='active'", Map.of("id", hospitalId), "Hospital not found or inactive.");
    }

    public Map<String, Object> ward(UUID wardId) {
        return sql.required("select id,hospital_id,department_id,ward_code,ward_type,name,status from wards where id=:id", Map.of("id", wardId), "Ward not found.");
    }

    public Map<String, Object> bed(UUID bedId, boolean lock) {
        String suffix = lock ? " for update" : "";
        return sql.required("""
            select b.id,b.hospital_id,b.ward_id,b.room_id,b.bed_no,b.bed_code,b.bed_type,b.status,
                   b.current_patient_id,b.current_admission_id,b.reserved_patient_id,b.reserved_until,
                   b.gender_restriction,b.age_restriction,b.isolation_support,b.oxygen_support,
                   b.ventilator_support,b.accessible_bed,b.version
            from beds b where b.id=:id
            """ + suffix, Map.of("id", bedId), "Bed not found.");
    }

    public void notifyRole(UUID hospitalId, String role, String title, String message, String actionUrl, GovCarePrincipal actor) {
        Map<String, Object> p = new HashMap<>();
        p.put("hospital", hospitalId);
        p.put("role", role);
        p.put("title", title);
        p.put("message", message);
        p.put("url", actionUrl);
        p.put("actor", actor.id());
        sql.update("""
            insert into notifications(hospital_id,target_role,title,message,module,priority,action_url,status,created_by)
            values(:hospital,cast(:role as user_role),:title,:message,'ward_transfer','routine',:url,'active',:actor)
            """, p);
    }

    public void movement(UUID patientId, UUID admissionId, UUID transferId, String type,
                         UUID sourceHospitalId, UUID destinationHospitalId,
                         UUID sourceWardId, UUID destinationWardId,
                         UUID sourceBedId, UUID destinationBedId,
                         GovCarePrincipal actor, String notes) {
        Map<String, Object> p = new HashMap<>();
        p.put("patient", patientId);
        p.put("admission", admissionId);
        p.put("transfer", transferId);
        p.put("type", type);
        p.put("sourceHospital", sourceHospitalId);
        p.put("destinationHospital", destinationHospitalId);
        p.put("sourceWard", sourceWardId);
        p.put("destinationWard", destinationWardId);
        p.put("sourceBed", sourceBedId);
        p.put("destinationBed", destinationBedId);
        p.put("actor", actor.id());
        p.put("notes", notes);
        sql.update("""
            insert into patient_movement_history(patient_id,admission_id,transfer_id,movement_type,
              source_hospital_id,destination_hospital_id,source_ward_id,destination_ward_id,
              source_bed_id,destination_bed_id,moved_by,notes)
            values(:patient,:admission,:transfer,:type,:sourceHospital,:destinationHospital,
              :sourceWard,:destinationWard,:sourceBed,:destinationBed,:actor,:notes)
            """, p);
    }

    public void audit(GovCarePrincipal actor, String action, String entityType, UUID entityId, Object before, Object after) {
        audit.record(actor, "ward_transfer", action, entityType, entityId, before, after);
    }

    public String upper(String value, String fallback) {
        if (value == null || value.isBlank()) return fallback;
        return value.trim().toUpperCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
    }

    public String clean(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    public UUID uuid(Object value) {
        if (value == null) return null;
        if (value instanceof UUID id) return id;
        return UUID.fromString(value.toString());
    }
}
