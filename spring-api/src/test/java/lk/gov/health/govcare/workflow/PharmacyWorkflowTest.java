package lk.gov.health.govcare.workflow;

import com.fasterxml.jackson.databind.ObjectMapper;
import lk.gov.health.govcare.audit.AuditService;
import lk.gov.health.govcare.common.*;
import lk.gov.health.govcare.security.GovCarePrincipal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class PharmacyWorkflowTest {
    private final UUID hospital=UUID.randomUUID();
    private GovCarePrincipal user(String role,String... permissions){
        return new GovCarePrincipal(UUID.randomUUID(),hospital,null,null,"test@example.invalid",role,role,
            Set.of(permissions),true,false,1);
    }
    @Test void permissionAndRoleAreBothRequired(){
        var admin=user("hospital_admin","PRESCRIPTION_VIEW");
        assertTrue(PharmacyScope.queue(admin));
        assertFalse(PharmacyScope.verify(admin));
        assertFalse(PharmacyScope.dispense(admin));
        var inventory=user("inventory_officer","INVENTORY_VIEW","INVENTORY_MANAGE","PRESCRIPTION_VIEW","PRESCRIPTION_VERIFY");
        assertTrue(PharmacyScope.manage(inventory));
        assertFalse(PharmacyScope.queue(inventory));
        assertFalse(PharmacyScope.verify(inventory));
        assertThrows(ApiException.class,()->PharmacyScope.scope(user("patient","PRESCRIPTION_VIEW")));
        assertTrue(PharmacyScope.scope(user("doctor","PRESCRIPTION_VIEW")).contains("doctor_id=:actor"));
    }
    @Test void viewPermissionAloneDoesNotAllowWrites(){
        var a=user("pharmacist","PRESCRIPTION_VIEW");
        var service=new PrescriptionService(null,null,null,null);
        assertThrows(ApiException.class,()->service.verify(a,"invalid",Map.of("status","verified")));
        assertThrows(ApiException.class,()->service.dispense(a,"invalid",Map.of()));
        assertThrows(ApiException.class,()->new PharmacyInventory(null,null,null).change(a,Map.of("operation","receive")));
    }

    @Test @EnabledIfSystemProperty(named="govcare.pharmacy.qaPort",matches="[0-9]+")
    void partialIssuesAreCumulativeAndUseOnlyEligibleBatches(){
        var source=new DriverManagerDataSource("jdbc:postgresql://127.0.0.1:"+System.getProperty("govcare.pharmacy.qaPort")
            +"/pharmacy_qa_test","postgres",System.getenv("GOVCARE_QA_PASSWORD"));
        var jdbc=new NamedParameterJdbcTemplate(source);
        assertEquals("DISPOSABLE",jdbc.getJdbcTemplate().queryForObject("select purpose from qa.pharmacy_marker",String.class));
        var mapper=new ObjectMapper().findAndRegisterModules();
        var sql=new SqlSupport(jdbc,mapper);
        var audit=new AuditService(jdbc,mapper,new MockHttpServletRequest());
        var service=new PrescriptionService(sql,new SequenceService(jdbc.getJdbcTemplate()),new JsonSupport(mapper),audit);
        var workspace=new PharmacyWorkspace(sql,service,audit,null);
        var a=user("pharmacist","PRESCRIPTION_VIEW","PRESCRIPTION_VERIFY","PRESCRIPTION_DISPENSE");
        var rx=UUID.randomUUID();
        var line=UUID.randomUUID();
        var p=Map.of("h",hospital,"actor",a.id(),"patient",UUID.randomUUID(),"rx",rx,"line",line,"medicine",UUID.randomUUID());
        new TransactionTemplate(new DataSourceTransactionManager(source)).executeWithoutResult(tx->{
            tx.setRollbackOnly();
            sql.update("insert into hospitals(id,name,code) values(:h,'Test',:h::text)",p);
            sql.update("insert into app_users(id,hospital_id,full_name,role,email) values(:actor,:h,'Test','pharmacist',:actor::text||'@example.invalid')",p);
            sql.update("insert into patients(id,hospital_id,patient_no,full_name,date_of_birth) values(:patient,:h,:patient::text,'Test','1970-01-01')",p);
            sql.update("insert into medicines(id,hospital_id,name) values(:medicine,:h,'Test item')",p);
            sql.update("""
                insert into pharmacy_stock(hospital_id,medicine_id,batch_no,quantity,expiry_date)
                select :h,:medicine,n::text,5,current_date+n from unnest(array[-3,3,6]) n
                """,p);
            sql.update("""
                insert into prescriptions(id,hospital_id,patient_id,doctor_id,prescription_no,workflow_status,pharmacy_status,digital_signature)
                values(:rx,:h,:patient,:actor,:rx::text,'sent_to_pharmacy','pending','Test')
                """,p);
            sql.update("""
                insert into prescription_items(id,prescription_id,medicine_id,medicine_name,dosage,frequency,duration,quantity)
                values(:line,:rx,:medicine,'Test','Test','Test','Test',9)
                """,p);
            var before=workspace.detail(a,rx).get("revision");
            var verify=Map.<String,Object>of("status","verified","revision",before);
            assertThrows(ApiException.class,()->service.verify(a,rx.toString(),Map.of("status","rejected","revision",before)));
            service.verify(a,rx.toString(),verify);
            assertThrows(ApiException.class,()->service.verify(a,rx.toString(),verify));
            var issue=Map.<String,Object>of("revision",workspace.detail(a,rx).get("revision"),
                "items",List.of(Map.of("prescriptionItemUuid",line,"quantity",6)));
            service.dispense(a,rx.toString(),issue);
            assertEquals("partially_dispensed",workspace.detail(a,rx).get("pharmacy_status"));
            assertThrows(ApiException.class,()->service.dispense(a,rx.toString(),issue));
            assertThrows(ApiException.class,()->service.dispense(a,rx.toString(),Map.of("revision",workspace.detail(a,rx).get("revision"),
                "items",List.of(Map.of("prescriptionItemUuid",line,"quantity",4)))));
            service.dispense(a,rx.toString(),Map.of("revision",workspace.detail(a,rx).get("revision"),
                "items",List.of(Map.of("prescriptionItemUuid",line,"quantity",3))));
            assertEquals("dispensed",workspace.detail(a,rx).get("pharmacy_status"));
            assertEquals(List.of(5,0,1),jdbc.queryForList("select quantity::int from pharmacy_stock where hospital_id=:h order by expiry_date",p,Integer.class));
            assertEquals(2,jdbc.queryForObject("select count(*) from pharmacy_receipts where hospital_id=:h",p,Integer.class));
        });
    }
}
