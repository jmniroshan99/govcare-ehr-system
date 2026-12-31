package lk.gov.health.govcare.ai;

import lk.gov.health.govcare.common.JsonSupport;
import lk.gov.health.govcare.common.SqlSupport;
import lk.gov.health.govcare.documents.*;
import lk.gov.health.govcare.security.ClinicalPatientAccess;
import lk.gov.health.govcare.security.CurrentUser;
import lk.gov.health.govcare.security.GovCarePrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ClinicalPdfSavedSourcesTest {
    @Test
    void savedSourcesApplyDocumentAndTestPatientPolicies() throws Exception {
        var hospital = UUID.randomUUID();
        var patient = UUID.randomUUID();
        var actor = new GovCarePrincipal(UUID.randomUUID(), hospital, null, null,
                "staff@example.test", "Test doctor", "doctor", Set.of("DOCUMENT_VIEW"), true, false, 1);
        var current = mock(CurrentUser.class);
        when(current.get()).thenReturn(actor);
        var sql = mock(SqlSupport.class);
        var clinical = mock(ClinicalPatientAccess.class);
        when(clinical.clinicalScope(actor, patient, false)).thenReturn(actor);
        when(sql.one(contains("risk_flags @>"), anyMap())).thenReturn(Optional.of(Map.of("synthetic", true)));

        // Nonempty lists are essential here. Empty results skip the document policy entirely.
        var audit = mock(DocumentAuditService.class);
        var access = spy(new DocumentAccessService(sql, audit, clinical));
        when(clinical.scopeToPatient(actor, patient)).thenReturn(actor);
        var allowed = UUID.randomUUID();
        var restricted = UUID.randomUUID();
        Map<String,Object> pdf = Map.of("id", allowed, "patientId", patient, "hospitalId", hospital,
                "mimeType", "application/pdf", "documentType", "LABORATORY_RESULT",
                "createdBy", actor.id(), "storageKey", "private");
        Map<String,Object> hidden = Map.of("id", restricted, "patientId", patient, "hospitalId", hospital,
                "mimeType", "application/pdf", "documentType", "PATIENT_REGISTRATION");
        doReturn(List.of(pdf, hidden)).when(access).candidateDocuments(actor, patient);
        doReturn(pdf).when(access).requireDocument(actor, patient, allowed);
        doReturn(hidden).when(access).requireDocument(actor, patient, restricted);
        var documents = new PatientDocumentService(sql, access, mock(DocumentStorageService.class),
                mock(DocumentPdfService.class), audit);
        var persistence = mock(ClinicalPersistenceService.class);
        when(persistence.reports(actor, patient)).thenReturn(List.of(
                Map.of("documentId", allowed), Map.of("documentId", restricted)));
        var imports = new ClinicalPdfImportService(sql, mock(JsonSupport.class), clinical,
                mock(ClinicalPdfExtractionService.class), documents, persistence);
        var mvc = MockMvcBuilders.standaloneSetup(
                new PatientDocumentController(documents, mock(DepartmentSharingService.class), current,
                        mock(LocalPdfExtractionService.class)),
                new ClinicalPdfWorkflowController(imports, mock(ClinicalPdfVerificationService.class), current),
                new ClinicalPdfExtractionController(imports, current)).build();
        mvc.perform(get("/api/patients/{id}/documents", patient))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(allowed.toString()))
                .andExpect(jsonPath("$[0].storageKey").doesNotExist());
        mvc.perform(get("/api/ai-cdss/pdf/patients/{id}/reports", patient))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].documentId").value(allowed.toString()));
        mvc.perform(get("/api/ai-cdss/pdf/patients/{id}/context", patient))
                .andExpect(status().isOk()).andExpect(jsonPath("$.patientId").value(patient.toString()))
                .andExpect(jsonPath("$.syntheticPatient").value(true));
    }
}
