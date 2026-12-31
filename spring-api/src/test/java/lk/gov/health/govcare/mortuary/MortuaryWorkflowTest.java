package lk.gov.health.govcare.mortuary;

import com.fasterxml.jackson.databind.ObjectMapper;
import lk.gov.health.govcare.audit.AuditService;
import lk.gov.health.govcare.common.*;
import lk.gov.health.govcare.documents.DocumentStorageService;
import lk.gov.health.govcare.security.GovCarePrincipal;
import lk.gov.health.govcare.ward.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionTemplate;
import java.io.*;
import java.nio.file.Path;
import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class MortuaryWorkflowTest {
    private final UUID hospital=UUID.randomUUID(),dept=UUID.randomUUID(),bed=UUID.randomUUID(),
            admission=UUID.randomUUID(),patient=UUID.randomUUID(),ward=UUID.randomUUID();
    private GovCarePrincipal actor(String role){
        return new GovCarePrincipal(UUID.randomUUID(),hospital,dept,null,role+"-"+hospital+"@example.invalid",role,role,
                Set.of("REPORT_VIEW","REPORT_DOWNLOAD","SETTINGS_MANAGE","DASHBOARD_VIEW","PATIENT_VIEW_CLINICAL","CONSULTATION_UPDATE","BED_MANAGE","WARD_VIEW"),true,false,1);
    }
    private final GovCarePrincipal admin=actor("hospital_admin");
    private final GovCarePrincipal doctor=actor("doctor"),nurse=actor("nurse"),officer=actor("mortuary_officer"),manager=actor("ward_manager");
    private SqlSupport sql;
    private MortuaryService service;
    private WardBedService beds;
    private UUID id;

    @Test void patientsCannotReadRegisterEvenWithAnOverriddenDashboardPermission(){
        var denied=assertThrows(ApiException.class,()->new MortuaryService(null,null,null,null,null).register(actor("patient"),Map.of()));
        assertEquals(403,denied.status().value());
    }

    // Only a disposable loopback database, with an explicit QA marker and synthetic identities, is accepted.
    @Test @EnabledIfSystemProperty(named="govcare.mortuary.qaPort",matches="[0-9]+")
    void custodyAndBedLifecycle(@TempDir Path directory){
        var ds=new DriverManagerDataSource("jdbc:postgresql://127.0.0.1:"+System.getProperty("govcare.mortuary.qaPort")
                +"/mortuary_qa_test","postgres",System.getenv("GOVCARE_QA_PASSWORD"));
        var jdbc=new NamedParameterJdbcTemplate(ds);
        assertEquals("DISPOSABLE",jdbc.getJdbcTemplate().queryForObject("select purpose from qa.mortuary_marker",String.class));
        Flyway.configure().dataSource(ds).locations("classpath:db/migration").load().migrate();
        var mapper=new ObjectMapper().findAndRegisterModules();
        sql=new SqlSupport(jdbc,mapper);
        var audit=new AuditService(jdbc,mapper,new MockHttpServletRequest());
        var support=new WardWorkflowSupport(sql,audit);
        beds=new WardBedService(sql,support);
        service=new MortuaryService(sql,new JsonSupport(mapper),support,audit,
                new MortuaryFiles(new DocumentStorageService(directory.toString(),10_000_000),sql));
        new TransactionTemplate(new DataSourceTransactionManager(ds)).executeWithoutResult(tx->{
            tx.setRollbackOnly();
            seed();
            var routing=command("ROUTING","facility",hospital,"revision",0,"officer",officer.id(),"reason","QA","reminders",true);
            assertThrows(ApiException.class,()->service.routing(nurse,routing));
            service.routing(admin,routing);service.routing(admin,routing);
            assertNotNull(service.register(admin,Map.of("tab","settings")).get("settings"));
            assertThrows(ApiException.class,()->service.register(officer,Map.of("tab","settings")));
            var request=command("REPORT","source","INPATIENT","admission",admission,"place","Synthetic","clinician",doctor.id());
            id=(UUID)save(nurse,request).get("case_id");
            assertEquals(id,save(nurse,request).get("case_id"));
            assertEquals(1L,service.badge(doctor).get("pending"));
            assertEquals(0L,service.badge(nurse).get("pending"));
            var overview=service.register(doctor,Map.of("tab","overview","page","1"));
            for(String key:List.of("alerts","tasks","history"))
                assertFalse(((List<?>)overview.get(key)).isEmpty(),key);
            assertEquals(1L,((Map<?,?>)overview.get("taskCounts")).get("pending"));
            assertTrue(((List<?>)service.register(nurse,Map.of("tab","overview")).get("tasks")).isEmpty());
            assertEquals(1,((List<?>)service.register(admin,Map.of("tab","tasks","queue","attention")).get("tasks")).size());
            assertTrue(((List<?>)service.register(admin,Map.of("tab","overview","facility",UUID.randomUUID().toString())).get("history")).isEmpty());
            var confirm=command("CONFIRM","medicoLegal","NATURAL","deathTime",LocalDateTime.now(ZoneId.of("Asia/Colombo")).minusMinutes(2));
            assertThrows(ApiException.class,()->save(nurse,confirm));
            assertThrows(ApiException.class,()->save(actor("hospital_admin"),confirm));
            save(doctor,confirm);
            assertEquals("OCCUPIED",status());
            assertThrows(ApiException.class,()->support.requireNoTransfer(admission));
            var tag=service.detail(nurse,id).get("tag");
            save(nurse,command("DISPATCH","transport",officer.id(),"removed",true,"destination","QA","condition","QA","tag",tag));
            assertEquals("CLEANING",status());
            assertThrows(ApiException.class,()->beds.changeBedStatus(manager,bed,new WardDtos.BedStatusRequest("AVAILABLE",null)));
            beds.changeBedStatus(manager,bed,new WardDtos.BedStatusRequest("AVAILABLE","CLEANING_CONFIRMED"));
            assertEquals("AVAILABLE",status());
            save(officer,command("RECEIVE","matched",true,"accepted",true,"tag",tag,"condition","QA","arrival",LocalDateTime.now(ZoneId.of("Asia/Colombo"))));
            var slot=save(officer,command("SLOT_CREATE","building","QA","room","A","rack","A","chamber","A","unit","A","slotName","A")).get("slot");
            save(officer,command("STORE","tag",tag,"slot",slot));
            assertThrows(ApiException.class,()->save(officer,command("APPROVE")));
            assertThrows(ApiException.class,()->save(officer,command("DOCUMENTS","checked",true,"propertyReviewed",true)));
            assertTrue(sql.list("select id from mortuary_documents where case_id=:id",Map.of("id",id)).size()>=4);
            assertEquals("STORED",service.detail(officer,id).get("custody"));
            for(String tab:List.of("reports","tasks","history","register")){
                var report=service.register(admin,Map.of("tab",tab,"facility",hospital.toString(),"department","QA","location","QA","status","Stored"));
                assertEquals(1,((List<?>)report.get("items")).size());
                assertFalse(((Map<?,?>)((List<?>)report.get("items")).getFirst()).containsKey("full_name"));
                if(!tab.equals("register"))assertFalse(((List<?>)report.get(tab.equals("reports")?"analytics":tab)).isEmpty());
            }
            assertEquals(1,((List<?>)service.register(officer,Map.of("q",tag.toString().replace("-",""))).get("items")).size());
            assertFalse(((List<?>)service.register(officer,Map.of("tab","tasks","queue","mine")).get("tasks")).isEmpty());
            assertThrows(ApiException.class,()->service.export(nurse,Map.of("format","csv")));
            for(String format:List.of("pdf","csv","xlsx")){
                try{
                    var body=service.export(admin,Map.of("format",format,"ward","QA")).getBody();
                    assertNotNull(body);assertTrue(body.length>100);
                    if(format.equals("pdf"))assertEquals('%',body[0]);
                    if(format.equals("xlsx"))assertEquals('P',body[0]);
                }catch(IOException e){throw new UncheckedIOException(e);}
            }
        });
    }

    private String status(){
        return (String)sql.required("select status from beds where id=:bed",Map.of("bed",bed),"Test bed missing").get("status");
    }
    private Map<String,String> command(String name,Object... pairs){
        var m=new HashMap<String,String>();
        m.put("action",name);m.put("confirmed","true");m.put("requestId",UUID.randomUUID().toString());
        if(id!=null&&!name.startsWith("SLOT")){
            m.put("caseId",id.toString());
            m.put("version",service.detail(officer,id).get("version").toString());
        }
        for(int i=0;i<pairs.length;i+=2)m.put(pairs[i].toString(),pairs[i+1].toString());
        return m;
    }
    private Map<String,Object> save(GovCarePrincipal user,Map<String,String> input){
        try{return service.execute(user,input);}catch(IOException ex){throw new UncheckedIOException(ex);}
    }
    private void seed(){
        var p=Map.of("h",hospital,"d",dept,"p",patient,"a",admission,"b",bed,"w",ward,"u",doctor.id());
        sql.update("insert into hospitals(id,code,name) values(:h,'MORT-QA','QA hospital')",p);
        sql.update("insert into departments(id,hospital_id,code,name) values(:d,:h,'MORT-QA','QA')",p);
        for(var user:List.of(doctor,nurse,officer,manager,admin))
            sql.update("""
                insert into app_users(id,hospital_id,department_id,role,email,full_name,professional_registration_no,password_hash)
                values(:id,:h,:d,cast(:r as user_role),:email,:r,'QA','NO_LOGIN')
                """,Map.of("id",user.id(),"h",hospital,"d",dept,"r",user.role(),"email",user.email()));
        sql.update("insert into wards(id,hospital_id,department_id,ward_code,name,category,ward_type) values(:w,:h,:d,'MORT-QA','QA','GENERAL','GENERAL')",p);
        sql.update("insert into patients(id,hospital_id,patient_no,full_name,date_of_birth) values(:p,:h,'MORT-QA','Synthetic only','1970-01-01')",p);
        sql.update("insert into beds(id,hospital_id,ward_id,bed_no,bed_code) values(:b,:h,:w,'QA','MORT-QA')",p);
        sql.update("insert into admissions(id,hospital_id,patient_id,admission_no,ward_id,bed_id,consultant_id,status,admitted_at) values(:a,:h,:p,'MORT-QA',:w,:b,:u,'active',now()-interval '1 day')",p);
        sql.update("insert into patient_bed_assignments(hospital_id,patient_id,ward_id,bed_id,admission_id,assigned_by) values(:h,:p,:w,:b,:a,:u)",p);
        sql.update("update beds set current_patient_id=:p,current_admission_id=:a,status='OCCUPIED' where id=:b",p);
    }
}
