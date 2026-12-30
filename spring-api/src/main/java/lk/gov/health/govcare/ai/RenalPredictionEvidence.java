package lk.gov.health.govcare.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

/** Identity of the verified source series, including corrections at unchanged collection times. */
final class RenalPredictionEvidence {
    static final String VERSION="GOVCARE-RENAL-EVIDENCE-1";
    private static final ObjectMapper JSON=new ObjectMapper();
    private RenalPredictionEvidence(){}
    static ArrayNode sources(List<SriLankanRenalIntelligenceService.ObservationView> rows){
        var out=JSON.createArrayNode();
        RenalClinicalModules.canonical(rows,Instant.MAX,new ArrayList<>()).stream().sorted(Comparator.comparing(SriLankanRenalIntelligenceService.ObservationView::observedAt)
                .thenComparing(r->r.id().toString())).forEach(r->{
            var n=out.addObject().put("id",r.id().toString()).put("observedAt",r.observedAt().toString())
                    .put("maintenanceHemodialysisVerified",r.maintenanceHemodialysisVerified());
            n.set("measurements",JSON.valueToTree(new TreeMap<>(r.measurements())));
            n.set("units",JSON.valueToTree(new TreeMap<>(r.units())));
            n.set("samplingContext",JSON.valueToTree(new TreeMap<>(r.samplingContext()==null?Map.of():r.samplingContext())));
        });return out;
    }
    static String fingerprint(String model,List<SriLankanRenalIntelligenceService.ObservationView> rows){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(
                (VERSION+"|"+model+"|"+sources(rows)).getBytes(StandardCharsets.UTF_8)));}
        catch(Exception error){throw new IllegalStateException("Cannot identify renal prediction evidence",error);}
    }
    static List<SriLankanRenalIntelligenceService.ObservationView> atOrigin(
            List<SriLankanRenalIntelligenceService.ObservationView> rows,Instant origin){
        return rows.stream().filter(r->!r.observedAt().isAfter(origin)).toList();
    }
}
