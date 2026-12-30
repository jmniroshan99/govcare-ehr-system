package lk.gov.health.govcare.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.*;
import java.util.*;

/** Pure calculations over a saved result. Shared by UI, PDF and FHIR; never runs inference. */
final class ClinicalResultCalculations {
    static final String VERSION="GOVCARE-CLINICAL-CHANGES-1.1";
    private static final ObjectMapper JSON=new ObjectMapper();
    private ClinicalResultCalculations(){}

    static ObjectNode change(Double previous,Double current,String unit){
        var r=JSON.createObjectNode().put("outputType","VALUE_CHANGE").put("unit",unit==null?"":unit);
        for(String field:List.of("previousValue","currentValue","absoluteChange","percentChange","percentagePointChange"))r.putNull(field);
        r.put("ready",previous!=null&&current!=null&&Double.isFinite(previous)&&Double.isFinite(current));
        r.put("formula","((current - previous) / previous) * 100");
        r.put("meaning","Value change only; not event probability, treatment effect or recovery.");
        if(!r.path("ready").asBoolean()){r.put("reason","Two comparable finite values are required.");return r;}
        double delta=current-previous;r.put("previousValue",previous).put("currentValue",current).put("absoluteChange",delta);
        if(previous!=0){double percent=delta/previous*100;if(Double.isFinite(percent))r.put("percentChange",percent);}
        if("%".equals(unit))r.put("percentagePointChange",delta);
        r.put("reason",previous==0?"Percentage unavailable: previous value is zero.":"Calculated from the displayed values.");return r;
    }

    static void attach(ObjectNode root,String key,ObjectNode module,ObjectNode clinical,ObjectNode prediction,JsonNode saved){
        root.put("resultCalculationsVersion",VERSION);
        if(key.equals("dialysisAdequacy"))urrTrend(root,clinical);
        JsonNode trend=clinical.path("trend");
        var measured=change(trend.path("ready").asBoolean()?finite(trend.path("previousValue")):null,
                trend.path("ready").asBoolean()?finite(trend.path("currentValue")):null,trend.path("unit").asText(clinical.path("unit").asText()));
        measured.set("previousAt",trend.path("previousAt").isMissingNode()?JSON.nullNode():trend.path("previousAt"));
        measured.set("currentAt",trend.path("currentAt").isMissingNode()?JSON.nullNode():trend.path("currentAt"));
        measured.set("intervalDays",trend.path("intervalDays").isMissingNode()?JSON.nullNode():trend.path("intervalDays"));
        measured.put("historicalPair",trend.path("snapshotUndated").asBoolean());clinical.set("measuredChange",measured);

        var comparison=change(null,null,prediction.path("unit").asText());
        prediction.set("comparison",comparison);prediction.putNull("originValue");prediction.putNull("originAt");
        prediction.put("calibrationStatus","NOT_ESTABLISHED_FOR_CLINICAL_PROBABILITY");
        prediction.put("validity",module.path("predictionValidity").asText("NOT_RUN"));
        prediction.put("minimumHorizonDays",14).put("maximumHorizonDays",62).put("displayAnchorDays",30);
        prediction.put("percentageMeaning",key.equals("dialysisAdequacy")?"Predicted URR percentage; not a dialysis-success probability.":"Relative change in a predicted measurement; not event probability.");
        if(saved!=null){
            JsonNode outputs=saved.path("outputs");
            if(!key.equals("hyperkalemia")&&outputs.path("unit").isTextual())prediction.set("unit",outputs.path("unit"));
            prediction.set("sourcePredictionId",saved.path("id"));
            prediction.set("originAt",outputs.path("forecast_origin_date"));
            prediction.set("originValue",outputs.path("forecast_origin_value").isMissingNode()?JSON.nullNode():outputs.path("forecast_origin_value"));
            for(String[] pair:List.of(new String[]{"inputFingerprint","input_fingerprint"},new String[]{"sourceEvidence","input_evidence"},new String[]{"artifactHash","artifact_sha256"}))
                prediction.set(pair[0],outputs.path(pair[1]).isMissingNode()?JSON.nullNode():outputs.path(pair[1]));
            prediction.set("savedValue",outputs.path("prediction").isMissingNode()?JSON.nullNode():outputs.path("prediction"));
            prediction.set("savedResearchScore",outputs.path("research_score").isNumber()?outputs.path("research_score"):outputs.path("probability").isMissingNode()?JSON.nullNode():outputs.path("probability"));
            prediction.set("evaluatedAt",saved.path("created_at"));
            if(prediction.path("value").isNumber()&&prediction.path("validity").asText().equals("CURRENT_VERIFIED_INPUTS")){
                comparison=change(finite(outputs.path("forecast_origin_value")),finite(prediction.path("value")),prediction.path("unit").asText());
                comparison.put("meaning","Change from the frozen prediction-origin measurement. Not a causal effect or clinical stability claim.");
                prediction.set("comparison",comparison);
            }
        }
        prediction.set("researchScoreDisplay",ResearchScorePresentation.contract(prediction.path("researchScore")));
        prediction.set("savedResearchScoreDisplay",ResearchScorePresentation.contract(prediction.path("savedResearchScore")));
        if(prediction.path("baselineExplanation").asText().contains("Persistence"))
            prediction.put("baselineExplanation","Persistence baseline repeats the latest eligible recorded Hb. A 0% forecast change is a property of this baseline; it does not establish clinical stability or an anemia-event probability.");
        prediction.set("verification",verify(root,module.path("modelKey").asText(),saved));
        var history=prediction.putArray("verificationHistory");
        var candidates=new ArrayList<JsonNode>();
        for(JsonNode p:root.path("predictions"))if(p.path("model_key").asText().equals(module.path("modelKey").asText())&&!module.path("modelKey").asText().isBlank())candidates.add(p);
        candidates.sort(Comparator.comparing((JsonNode p)->p.path("created_at").asText()).reversed());
        for(JsonNode p:candidates.stream().limit(10).toList()){
            var item=history.addObject().put("predictionId",p.path("id").asText()).put("evaluatedAt",p.path("created_at").asText())
                    .put("originAt",p.path("outputs").path("forecast_origin_date").asText());
            item.set("verification",verify(root,module.path("modelKey").asText(),p));
        }
        module.set("measuredChange",measured.deepCopy());
    }

    private static void urrTrend(ObjectNode root,ObjectNode clinical){
        var valid=new ArrayList<JsonNode>();for(JsonNode row:root.path("observations")){
            var result=UreaReductionRatio.evaluate(root.path("patientId").asText(),row);
            if(result.path("value").isNumber()){
                var p=JSON.createObjectNode().put("value",result.path("value").asDouble()).put("observedAt",result.path("postCollectedAt").asText())
                        .put("available",true).put("sourceId",row.path("id").asText()).put("unit","%");valid.add(p);
            }
        }
        valid.sort(Comparator.comparing(p->Instant.parse(p.path("observedAt").asText())));
        if(valid.size()<2)return;JsonNode current=valid.getLast(),previous=null;
        for(JsonNode p:valid)if(Instant.parse(p.path("observedAt").asText()).isBefore(Instant.parse(current.path("observedAt").asText())))previous=p;
        if(previous==null||!clinical.path("currentAt").equals(current.path("observedAt")))return;
        var t=change(finite(previous.path("value")),finite(current.path("value")),"%");
        t.put("message","Verified URR observations from separate sessions; prescription and sampling comparability require review.");
        t.set("previousAt",previous.path("observedAt"));t.set("currentAt",current.path("observedAt"));
        t.put("intervalDays",days(previous.path("observedAt").asText(),current.path("observedAt").asText()));
        t.set("points",JSON.valueToTree(valid));clinical.set("trend",t);
    }

    private static ObjectNode verify(ObjectNode root,String model,JsonNode saved){
        var r=JSON.createObjectNode().put("status","NOT_AVAILABLE").put("meaning","One forecast/outcome comparison; not model accuracy or clinical validation.");
        for(String field:List.of("predictedValue","actualValue","signedError","absoluteError","actualAt","elapsedDays","observedEvent","researchScore"))r.putNull(field);
        if(saved==null||!saved.path("status").asText().equals("AVAILABLE")){r.put("reason","An available saved prediction is required.");return r;}
        var out=saved.path("outputs");Instant origin=parse(out.path("forecast_origin_date").asText());
        if(origin==null||!out.hasNonNull("input_fingerprint")){r.put("reason","Frozen prediction source identity is unavailable; run a new prediction.");return r;}
        var sources=new ArrayList<SriLankanRenalIntelligenceService.ObservationView>();
        try{
            for(JsonNode n:root.path("observations"))sources.add(row(n));
            if(!out.path("input_fingerprint").asText().equals(RenalPredictionEvidence.fingerprint(model,RenalPredictionEvidence.atOrigin(sources,origin)))){
                r.put("status","SOURCE_CHANGED").put("reason","Prediction-origin evidence was corrected or replaced; comparison withheld.");return r;
            }
        }catch(Exception invalid){r.put("reason","Prediction-origin evidence cannot be verified.");return r;}
        String target=model.equals("hyperkalemia")?"potassium_pre":model;
        var next=new ArrayList<JsonNode>();for(JsonNode n:root.path("observations")){
            Instant at=parse(n.path("observed_at").asText());if(at!=null&&at.isAfter(origin)&&
                    (n.path("measurements").has(target)||model.equals("urr")&&(n.path("measurements").has("urea_pre")||n.path("measurements").has("urea_post"))))next.add(n);
        }
        next.sort(Comparator.comparing(n->parse(n.path("observed_at").asText())));
        if(next.isEmpty()){r.put("status","AWAITING_NEXT_RESULT").put("reason","No later target observation has been recorded.");return r;}
        var n=next.getFirst();double elapsed=days(origin.toString(),n.path("observed_at").asText());
        r.put("elapsedDays",elapsed).put("actualAt",n.path("observed_at").asText());
        if(elapsed<14||elapsed>62||!n.path("maintenance_hemodialysis_verified").asBoolean()){
            r.put("status","NOT_COMPARABLE").put("reason","The immediate next target observation is outside the 14-62 day support or lacks verified maintenance-HD context.");return r;
        }
        Double actual=model.equals("urr")?finite(UreaReductionRatio.evaluate(root.path("patientId").asText(),n).path("value")):finite(n.path("measurements").path(target));
        if(actual==null){r.put("status","NOT_COMPARABLE").put("reason","The next target observation lacks valid comparable evidence; no later result is substituted.");return r;}
        Instant created=parse(saved.path("created_at").asText());
        r.put("comparisonMode",created!=null&&parse(n.path("observed_at").asText()).isAfter(created)?"POST_PREDICTION_COLLECTION":"RETROSPECTIVE_COMPARISON");
        r.put("status","COMPARED").put("actualValue",actual).put("unit",model.equals("hyperkalemia")?"mmol/L":out.path("unit").asText());
        if(model.equals("hyperkalemia")){
            r.put("observedEvent",actual>=5.5);r.set("researchScore",out.path("research_score").isNumber()?out.path("research_score"):out.path("probability"));
            r.set("researchScoreDisplay",ResearchScorePresentation.contract(r.path("researchScore")));
            r.put("reason","Observed next pre-HD potassium >=5.5 mmol/L outcome. Raw score is uncalibrated; no patient probability or accuracy percentage.");
        }else{
            Double forecast=finite(out.path("prediction"));if(forecast==null){r.put("status","NOT_AVAILABLE").put("reason","A finite stored forecast is required.");return r;}
            r.put("predictedValue",forecast).put("signedError",forecast-actual).put("absoluteError",Math.abs(forecast-actual));
            r.put("errorUnit",model.equals("urr")?"percentage points":out.path("unit").asText());r.put("reason","Signed error = saved forecast - next measured result.");
        }return r;
    }
    private static SriLankanRenalIntelligenceService.ObservationView row(JsonNode n){
        Map<String,Double> values=new TreeMap<>();n.path("measurements").fields().forEachRemaining(e->{if(e.getValue().isNumber())values.put(e.getKey(),e.getValue().asDouble());});
        Map<String,String> units=new TreeMap<>();n.path("units").fields().forEachRemaining(e->units.put(e.getKey(),e.getValue().asText()));
        Map<String,Object> context=JSON.convertValue(n.path("sampling_context"),new com.fasterxml.jackson.core.type.TypeReference<Map<String,Object>>(){});
        return new SriLankanRenalIntelligenceService.ObservationView(UUID.fromString(n.path("id").asText()),parse(n.path("observed_at").asText()),n.path("maintenance_hemodialysis_verified").asBoolean(),values,units,n.path("source_note").asText(),List.of(),context);
    }
    private static Instant parse(String value){try{return Instant.parse(value);}catch(Exception invalid){return null;}}
    private static double days(String a,String b){return Duration.between(Instant.parse(a),Instant.parse(b)).toMillis()/86_400_000.0;}
    private static Double finite(JsonNode n){return n.isNumber()&&Double.isFinite(n.asDouble())?n.asDouble():null;}
}
