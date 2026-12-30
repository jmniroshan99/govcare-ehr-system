package lk.gov.health.govcare.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.MissingNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** Presentation-only views over saved report evidence. Never changes a snapshot or clinical result. */
final class ClinicalPdfData {
    private static final ObjectMapper JSON = new ObjectMapper();

    private ClinicalPdfData() {}

    /**
     * The saved contract includes current measurements in featuresUsed and again in the dated
     * trend. Collapse only completely equal rows, including every provenance field. Equal values
     * at another time, from another source, or carrying another specimen remain separate evidence.
     */
    static List<JsonNode> distinctEvidence(JsonNode rows) {
        if (rows == null || !rows.isArray()) return List.of();
        var seen = new LinkedHashSet<JsonNode>();
        var result = new ArrayList<JsonNode>();
        for (JsonNode row : rows) {
            if (row.isObject() && seen.add(row)) result.add(row.deepCopy());
        }
        return List.copyOf(result);
    }

    /**
     * Review decoration retains the full append-only review at module.clinicianReview, while
     * clinicalAssessment.review contains only a subset. Resolve the full record for the PDF,
     * preserving the legacy assessment review where a full record was not stored.
     *
     * Normalized aliases: status, version, note, reason, modifiedInterpretation, actorId, reviewedAt.
     * Raw stored fields are also retained. An explicitly empty latest note never revives an older note.
     */
    static JsonNode review(JsonNode snapshot, String key, JsonNode clinicalAssessment) {
        JsonNode module = snapshot == null ? MissingNode.getInstance() : snapshot.path(key);
        JsonNode fallback = clinicalAssessment == null ? MissingNode.getInstance() : clinicalAssessment.path("review");
        ObjectNode result = fallback.isObject() ? fallback.deepCopy() : JSON.createObjectNode();
        JsonNode saved = module.path("clinicianReview");

        // These are the decorated review state/version rather than legacy prediction reviews.
        copyFirst(result, "status", module, "moduleReviewState");
        copyFirst(result, "version", module, "moduleReviewVersion");
        if (saved.isObject()) {
            saved.fields().forEachRemaining(entry -> result.set(entry.getKey(), entry.getValue().deepCopy()));
            copyFirst(result, "status", saved, "action", "status");
            copyFirst(result, "version", saved, "review_version", "version");
            copyFirst(result, "note", saved, "clinical_note", "note");
            copyFirst(result, "reason", saved, "reason");
            copyFirst(result, "modifiedInterpretation", saved, "modified_interpretation", "modifiedInterpretation");
            copyFirst(result, "actorId", saved, "actor_id", "actorId", "reviewed_by", "reviewedBy");
            copyFirst(result, "reviewedAt", saved, "created_at", "reviewed_at", "reviewedAt");
        }

        // Support earlier snapshots that stored the complete record directly in assessment.review.
        if (!result.has("note")) copyFirst(result, "note", result, "clinical_note");
        if (!result.has("modifiedInterpretation")) copyFirst(result, "modifiedInterpretation", result, "modified_interpretation");
        if (!result.has("actorId")) copyFirst(result, "actorId", result, "actor_id", "reviewed_by", "reviewedBy");
        if (!result.has("reviewedAt")) copyFirst(result, "reviewedAt", result, "created_at", "reviewed_at");
        if (!result.has("status")) copyFirst(result, "status", result, "action");
        if (!result.has("version")) copyFirst(result, "version", result, "review_version");
        return result;
    }

    private static void copyFirst(ObjectNode target, String alias, JsonNode source, String... fields) {
        for (String field : fields) {
            if (source.has(field)) {
                target.set(alias, source.get(field).deepCopy());
                return;
            }
        }
    }
}
