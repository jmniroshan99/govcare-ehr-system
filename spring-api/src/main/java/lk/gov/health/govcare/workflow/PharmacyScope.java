package lk.gov.health.govcare.workflow;

import lk.gov.health.govcare.common.ApiException;
import lk.gov.health.govcare.security.GovCarePrincipal;
import java.util.*;

public final class PharmacyScope {
    private PharmacyScope() {}
    static boolean clinician(GovCarePrincipal a) {
        return Set.of("doctor","surgeon","anesthetist").contains(a.role());
    }
    static boolean pharmacy(GovCarePrincipal a) {
        return Set.of("pharmacist","super_admin","hospital_admin").contains(a.role());
    }
    static boolean queue(GovCarePrincipal a) {
        return (pharmacy(a) || clinician(a)) && has(a,"PRESCRIPTION_VIEW");
    }
    static boolean inventory(GovCarePrincipal a) {
        return (pharmacy(a) && queue(a)) || (a.role().equals("inventory_officer") && has(a,"INVENTORY_VIEW"));
    }
    static boolean has(GovCarePrincipal a,String permission) {
        return a.active() && !a.mustChangePassword() && a.hospitalId()!=null && a.permissions().contains(permission);
    }
    static boolean verify(GovCarePrincipal a){return pharmacy(a)&&queue(a)&&has(a,"PRESCRIPTION_VERIFY");}
    static boolean dispense(GovCarePrincipal a){return pharmacy(a)&&queue(a)&&has(a,"PRESCRIPTION_DISPENSE");}
    static boolean manage(GovCarePrincipal a){return inventory(a)&&has(a,"INVENTORY_MANAGE");}
    static void require(boolean allowed) {
        if(!allowed) throw ApiException.forbidden("Pharmacy permission required.");
    }

    // A pharmacy department serves all prescribers at its facility. Other assigned units
    // see their own department. Prescribers see only prescriptions they authored.
    public static void checkPdf(lk.gov.health.govcare.common.SqlSupport sql,GovCarePrincipal a,String id){
        if(!a.role().equals("pharmacist"))return;
        var p=params(a);p.put("id",sql.uuid(id,"id"));
        sql.required("select c.id from pharmacy_context c where c.hospital_id=:hospital and c.id=:id "+scope(a),p,"Prescription not found.");
    }
    static String scope(GovCarePrincipal a) {
        require(queue(a));
        if(clinician(a)) return " and c.doctor_id=:actor";
        if(a.departmentId()==null || !a.role().equals("pharmacist")) return "";
        return """
            and (c.department_id=:dept or exists(select 1 from departments d
              where d.id=:dept and d.hospital_id=:hospital and d.status='active'
              and (lower(d.type::text)='pharmacy' or (lower(d.type::text)='support' and lower(trim(d.name)) in ('pharmacy','main pharmacy','hospital pharmacy')))))
            """;
    }
    static Map<String,Object> params(GovCarePrincipal a){
        var p=new HashMap<String,Object>();
        p.put("hospital",a.hospitalId()); p.put("actor",a.id()); p.put("dept",a.departmentId());
        return p;
    }
}
