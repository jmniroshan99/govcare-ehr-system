package lk.gov.health.govcare.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ClinicalPdfDataTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static ObjectNode measurement() {
        return JSON.createObjectNode().put("key", "hemoglobin").put("label", "Hemoglobin")
                .put("value", 10.5).put("unit", "g/dL").put("observedAt", "2026-10-23T01:16:03.706Z")
                .put("source", "CKD_ASSESSMENT").put("sourceId", "synthetic-assessment")
                .put("specimenId", "synthetic-specimen");
    }

    @Test void identicalCurrentMeasurementRepeatedInTrendIsPresentedOnceWithoutMutatingSnapshot() {
        var current = measurement();
        var rows = JSON.createArrayNode().add(current).add(current.deepCopy());
        JsonNode before = rows.deepCopy();

        var result = ClinicalPdfData.distinctEvidence(rows);

        assertEquals(1, result.size());
        assertEquals(before, rows);
        ((ObjectNode) result.getFirst()).put("value", 99);
        assertEquals(10.5, rows.get(0).path("value").asDouble());
    }

    @Test void sameValueAtDifferentTimesAndSourcesOrWithDifferentProvenanceIsRetained() {
        var original = measurement();
        var differentTime = original.deepCopy().put("observedAt", "2026-10-22T19:16:03.525Z");
        var differentSource = original.deepCopy().put("sourceId", "another-source");
        var differentSpecimen = original.deepCopy().put("specimenId", "another-specimen");
        var additionalProvenance = original.deepCopy().put("encounterId", "different-encounter");
        var rows = JSON.createArrayNode().add(original).add(differentTime).add(differentSource)
                .add(differentSpecimen).add(additionalProvenance).add(original.deepCopy());

        var result = ClinicalPdfData.distinctEvidence(rows);

        assertEquals(5, result.size());
        assertEquals(differentTime, result.get(1));
        assertEquals(additionalProvenance, result.get(4));
    }

    @Test void nonEvidenceAndMissingListsDoNotBecomeBlankObservationRows() {
        assertTrue(ClinicalPdfData.distinctEvidence(null).isEmpty());
        assertTrue(ClinicalPdfData.distinctEvidence(JSON.createObjectNode()).isEmpty());
        assertTrue(ClinicalPdfData.distinctEvidence(JSON.createArrayNode().addNull().add("invalid")).isEmpty());
    }

    @Test void fullSavedReviewRestoresReasonRevisedInterpretationActorAndTime() {
        var snapshot = JSON.createObjectNode();
        var module = snapshot.putObject("anemia").put("moduleReviewState", "MODIFY").put("moduleReviewVersion", 3);
        var clinical = module.putObject("clinicalAssessment");
        clinical.putObject("review").put("status", "AWAITING_REVIEW").put("version", 0)
                .put("priority", "CLINICAL_REVIEW").put("note", "old note");
        module.putObject("clinicianReview").put("action", "MODIFY").put("review_version", 3)
                .put("reason", "Synthetic source reconciled").put("clinical_note", "Synthetic note")
                .put("modified_interpretation", "Synthetic revised interpretation")
                .put("actor_id", "synthetic-clinician").put("created_at", "2026-10-28T09:30:00Z");
        JsonNode before = snapshot.deepCopy();

        JsonNode review = ClinicalPdfData.review(snapshot, "anemia", clinical);

        assertEquals("MODIFY", review.path("status").asText());
        assertEquals(3, review.path("version").asInt());
        assertEquals("Synthetic source reconciled", review.path("reason").asText());
        assertEquals("Synthetic revised interpretation", review.path("modifiedInterpretation").asText());
        assertEquals("Synthetic note", review.path("note").asText());
        assertEquals("synthetic-clinician", review.path("actorId").asText());
        assertEquals("2026-10-28T09:30:00Z", review.path("reviewedAt").asText());
        assertEquals("CLINICAL_REVIEW", review.path("priority").asText());
        assertEquals(before, snapshot);
    }

    @Test void explicitEmptyLatestNoteAndNullInterpretationDoNotReviveFallbackText() {
        var snapshot = JSON.createObjectNode();
        var module = snapshot.putObject("anemia");
        var clinical = module.putObject("clinicalAssessment");
        clinical.putObject("review").put("note", "old note").put("modifiedInterpretation", "old interpretation");
        module.putObject("clinicianReview").put("action", "ACCEPT").put("clinical_note", "")
                .putNull("modified_interpretation");

        JsonNode review = ClinicalPdfData.review(snapshot, "anemia", clinical);

        assertEquals("", review.path("note").asText());
        assertTrue(review.path("modifiedInterpretation").isNull());
    }

    @Test void earlierSavedAssessmentReviewAndMissingReviewRemainExplicit() {
        var clinical = JSON.createObjectNode();
        clinical.putObject("review").put("action", "DEFER").put("review_version", 2)
                .put("clinical_note", "Synthetic historical note").put("actor_id", "historical-clinician")
                .put("created_at", "2026-10-22T08:00:00Z");

        JsonNode review = ClinicalPdfData.review(JSON.createObjectNode(), "anemia", clinical);

        assertEquals("DEFER", review.path("status").asText());
        assertEquals(2, review.path("version").asInt());
        assertEquals("Synthetic historical note", review.path("note").asText());
        assertEquals("historical-clinician", review.path("actorId").asText());
        assertEquals("2026-10-22T08:00:00Z", review.path("reviewedAt").asText());
        assertTrue(ClinicalPdfData.review(null, "anemia", null).isObject());
        assertTrue(ClinicalPdfData.review(null, "anemia", null).isEmpty());
    }
}
