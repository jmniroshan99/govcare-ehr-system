package lk.gov.health.govcare.ai;

import lk.gov.health.govcare.common.ApiException;
import lk.gov.health.govcare.common.SqlSupport;
import lk.gov.health.govcare.documents.DocumentStorageService;
import lk.gov.health.govcare.security.ClinicalPatientAccess;
import lk.gov.health.govcare.security.GovCarePrincipal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CkdGeneratedReportsTest {
    private final UUID patient = UUID.randomUUID();
    private final UUID hospital = UUID.randomUUID();
    private final SqlSupport sql = mock(SqlSupport.class);
    private final ClinicalPatientAccess access = mock(ClinicalPatientAccess.class);
    private final DocumentStorageService storage = mock(DocumentStorageService.class);
    private final CkdGeneratedReports archive = new CkdGeneratedReports(sql,access,null,storage);

    private GovCarePrincipal actor(String role, String... permissions) {
        return new GovCarePrincipal(UUID.randomUUID(),hospital,null,patient,"qa@example.invalid","QA",
                role,Set.of(permissions),true,false,1);
    }

    @Test void searchCannotOverwriteTenantAndOnlyUsesBoundValues() {
        var actor = actor("doctor","PATIENT_VIEW_CLINICAL");
        when(access.clinicalScope(actor,patient,false)).thenReturn(actor);
        when(sql.required(anyString(),anyMap(),anyString())).thenReturn(Map.of("total",0,"matched",0));
        var page = archive.history(actor,patient,Map.of("hospital","Ward A","sort","bad order","latest","true"));
        assertEquals(false,page.get("canGenerate"));
        verify(sql).list(argThat(query->query.contains("position=1") && !query.contains("bad order")
                && !query.contains("Ward A") && query.contains("g.hospital_id=:hospital")),
                argThat(p->hospital.equals(p.get("hospital")) && "Ward A".equals(p.get("filter_hospital"))));
    }

    @Test void patientHistoryRequiresExplicitReleaseAndVerificationBeforeCounting() {
        var actor = actor("patient","DOCUMENT_VIEW");
        when(access.scopeToPatient(actor,patient)).thenReturn(actor);
        when(sql.required(anyString(),anyMap(),anyString())).thenReturn(Map.of("total",0,"matched",0));
        var page = archive.history(actor,patient,Map.of());
        assertEquals(false,page.get("canAssess"));
        verify(sql).required(argThat(query->query.contains("d.document_status='VERIFIED'")
                && query.contains("d.patient_release_status='RELEASED_TO_PATIENT'")),anyMap(),anyString());
    }

    @Test void governanceMetadataDoesNotAuthorizeContent() {
        var actor = actor("hospital_admin","DOCUMENT_AUDIT_VIEW");
        when(sql.required(anyString(),anyMap(),anyString())).thenReturn(Map.of("patient_id",patient));
        when(access.scopeToPatient(actor,patient)).thenReturn(actor);
        assertThrows(ApiException.class,()->archive.content(actor,UUID.randomUUID(),CkdGeneratedReports.Purpose.PREVIEW));
        verifyNoInteractions(storage);
    }

    @Test void modifiedOrTruncatedFileCannotBeServed(@TempDir Path root) throws Exception {
        var files = new DocumentStorageService(root.toString(),1024);
        byte[] pdf = "%PDF-SYNTHETIC".getBytes();
        var f = files.storeBytes(hospital,patient,"OTHER_CLINICAL_DOCUMENT",pdf,"qa.pdf","application/pdf");
        assertArrayEquals(pdf,files.verifiedPdf(f.storageKey(),f.checksum(),f.size()).getContentAsByteArray());
        Files.writeString(files.resolveSecure(f.storageKey()),"%PDF-SYNTHETIX");
        assertThrows(ApiException.class,()->files.verifiedPdf(f.storageKey(),f.checksum(),f.size()));
        Files.writeString(files.resolveSecure(f.storageKey()),"%PDF-");
        assertThrows(ApiException.class,()->files.verifiedPdf(f.storageKey(),f.checksum(),f.size()));
    }

    @Test void rollbackRemovesOnlyTheNewFile(@TempDir Path root) throws Exception {
        var files = new DocumentStorageService(root.toString(),1024);
        var original = files.storeBytes(hospital,patient,"OTHER_CLINICAL_DOCUMENT","%PDF-1".getBytes(),"qa.pdf","application/pdf");
        TransactionSynchronizationManager.initSynchronization();
        try {
            var next = files.storeBytes(hospital,patient,"OTHER_CLINICAL_DOCUMENT","%PDF-2".getBytes(),"qa.pdf","application/pdf");
            TransactionSynchronizationManager.getSynchronizations().forEach(hook->
                    hook.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
            assertFalse(Files.exists(files.resolveSecure(next.storageKey())));
            assertTrue(Files.exists(files.resolveSecure(original.storageKey())));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }
}
