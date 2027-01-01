package lk.gov.health.govcare.workflow;

import ca.uhn.fhir.context.FhirContext;
import lk.gov.health.govcare.security.*;
import lk.gov.health.govcare.common.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.*;
import java.util.*;
import java.time.*;
import static lk.gov.health.govcare.workflow.ClinicService.*;

/** Local R4 collection for an authorized encounter. Does not publish to an external server. */
@RestController
@RequestMapping("/api/clinics")
public class ClinicExchange {
    private final ClinicService clinics;
    private final CurrentUser current;
    private final ClinicalPatientAccess access;
    private final SqlSupport db;
    private final JsonSupport json;
    public ClinicExchange(ClinicService clinics,CurrentUser current,ClinicalPatientAccess access,SqlSupport db,JsonSupport json){
        this.clinics=clinics;this.current=current;this.access=access;this.db=db;this.json=json;
    }

    @PostMapping("/output/{purpose}")
    public Object record(@PathVariable String purpose,@RequestParam(required=false) UUID hospital,@RequestBody Map<String,Object> body){
        var a=clinics.scope(current.get(),hospital);
        var key=id(body.get("id"));
        if(Set.of("attendance","csv").contains(purpose)){
            require(key.equals(a.hospitalId()));clinics.log(a,"clinic_"+purpose+"_requested",key,key);
        }else if(purpose.equals("card")){
            var p=clinics.params(a);p.put("id",key);
            var r=db.required("select c.id from clinics c join clinic_enrolments e on e.clinic_id=c.id where "+SCOPE+
              " and e.id=:id and (not :doctor or exists(select 1 from appointments where clinic_id=c.id and patient_id=e.patient_id and doctor_id=:u))",p,"Card unavailable.");
            clinics.log(a,"clinic_card_print",key,(UUID)r.get("id"));
        }else if(purpose.equals("letter")){
            var r=clinics.tasks(a,null).stream().filter(x->x.get("id").equals(key)&&x.get("note")!=null).findFirst().orElseThrow(()->ApiException.notFound("Letter unavailable."));
            clinics.log(a,"clinic_letter_print",key,(UUID)r.get("target_id"));
        }else{
            require(purpose.equals("slip")||purpose.equals("consultation")&&clinics.doctor(a));
            var r=clinics.appointment(a,key,false);clinics.log(a,"clinic_"+purpose+"_print",key,(UUID)r.get("clinic_id"));
        }
        return Map.of("ok",true);
    }

    private static Map<String,Object> ref(String type,Object id){return Map.of("reference",type+"/"+id);}
    private static Map<String,Object> period(Instant from,Instant until){return Map.of("start",from.toString(),"end",until.toString());}
    private static void add(List<Object> entries,String type,Object id,Map<String,Object> fields){
        var resource=new LinkedHashMap<>(fields);
        resource.put("resourceType",type);resource.put("id",id.toString());
        entries.add(Map.of("fullUrl","https://govcare.invalid/fhir/"+type+"/"+id,"resource",resource));
    }
    @GetMapping("/visits/{key}/fhir")
    @Transactional
    public ResponseEntity<String> bundle(@PathVariable UUID key){
        var a=current.get();staff(a);require(clinics.doctor(a)&&has(a,"CONSULTATION_VIEW"));
        var row=clinics.appointment(a,key,false);
        var pid=(UUID)row.get("patient_id");var cid=(UUID)row.get("clinic_id");var visit=row.get("visit_id");
        access.requireClinical(a,pid);check(visit!=null,"Check in before exporting a visit.");
        var p=args("h",a.hospitalId(),"p",pid,"a",key,"v",visit);
        var detail=db.required("""
          select a.clinic_minutes,s.starts,s.ends,coalesce((select resource_id from fhir_resource where
            patient_id=a.patient_id and hospital_id=a.hospital_id and resource_type='Patient' order by created_date limit 1),
            'patient-'||a.patient_id::text) patient from appointments a left join clinic_sessions s on s.id=a.clinic_session_id where a.id=:a
          """,p,"Booking unavailable.");
        var patient=ref("Patient",detail.get("patient"));
        var entries=new ArrayList<Object>();
        add(entries,"HealthcareService",cid,args("name",row.get("clinic_name")));
        Instant from=((java.sql.Timestamp)row.get("scheduled_at")).toInstant();
        Instant end=from.plusSeconds(60L*(int)detail.get("clinic_minutes"));
        UUID schedule=UUID.nameUUIDFromBytes((key+"-schedule").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        add(entries,"Schedule",schedule,args("actor",List.of(ref("HealthcareService",cid)),"planningHorizon",period(from,end)));
        add(entries,"Slot",key,args("schedule",ref("Schedule",schedule),"status","busy","start",from.toString(),"end",end.toString()));
        String state=value(row,"state");
        String status=switch(state){case "completed"->"fulfilled";case "no_show"->"noshow";case "cancelled"->"cancelled";default->"checked-in";};
        add(entries,"Appointment",key,args("status",status,"start",from.toString(),"end",end.toString(),"slot",List.of(ref("Slot",key)),
             "participant",List.of(args("actor",patient,"status","accepted"),args("actor",ref("Practitioner",a.id()),"status","accepted"))));
        add(entries,"Encounter",visit,args("status",switch(state){case "completed"->"finished";case "cancelled","no_show"->"cancelled";case "in-consultation"->"in-progress";default->"arrived";},
            "class",args("system","http://terminology.hl7.org/CodeSystem/v3-ActCode","code","AMB"),"subject",patient,"appointment",List.of(ref("Appointment",key))));
        for(var task:db.list("select * from clinic_tasks where appointment_id=:a",p)){
            boolean referral=task.get("kind").equals("Referral");
            boolean completed=task.get("state").equals("Completed"),cancelled=task.get("state").equals("Cancelled");
            if(referral)add(entries,"ServiceRequest",task.get("id"),args("status",completed?"completed":cancelled?"revoked":"active","intent","order",
                "code",args("text","Clinic referral"),"subject",patient,"encounter",ref("Encounter",visit),"occurrenceDateTime",task.get("due").toString()));
            var data=args("status",completed?"completed":cancelled?"cancelled":task.get("state").equals("Accepted")?"accepted":"requested",
              "intent","order","description",task.get("kind"),"for",patient,"owner",ref("Practitioner",task.get("assigned_to")),"encounter",ref("Encounter",visit));
            if(referral)data.put("focus",ref("ServiceRequest",task.get("id")));
            add(entries,"Task",task.get("id"),data);
        }
        for(var f:db.list("""
          select distinct f.resource_type,f.resource_id,f.json_data from fhir_resource f where f.hospital_id=:h and f.patient_id=:p
          and exists(select 1 from ai_assessments x where x.hospital_id=:h and x.patient_id=:p and x.encounter_id=:v and (
            (f.resource_type='RiskAssessment' and f.resource_id='ckd-risk-'||x.id::text)
            or (f.resource_type='DocumentReference' and exists(select 1 from generated_reports g where g.assessment_id=x.id and g.hospital_id=:h and g.patient_id=:p and f.resource_id='ckd-document-'||g.id::text))
            or (f.resource_type='Observation' and exists(select 1 from ai_assessment_inputs i where i.assessment_id=x.id and f.resource_id=i.observation_id::text))))
          """,p)){
            if(f.get("json_data") instanceof Map<?,?> raw){
                var data=new LinkedHashMap<String,Object>();raw.forEach((k,v)->data.put(String.valueOf(k),v));
                if(f.get("resource_type").equals("RiskAssessment"))data.put("encounter",ref("Encounter",visit));
                add(entries,value(f,"resource_type"),f.get("resource_id"),data);
            }
        }
        var parser=FhirContext.forR4Cached().newJsonParser();
        var bundle=parser.parseResource(json.write(args("resourceType","Bundle","type","collection","entry",entries)));
        clinics.log(a,"clinic_fhir_export",key,cid);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType("application/fhir+json")).body(parser.encodeResourceToString(bundle));
    }
}
