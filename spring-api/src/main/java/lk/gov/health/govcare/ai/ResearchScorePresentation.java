package lk.gov.health.govcare.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Locale;

/** A display scale, not probability calibration. Canonical model/FHIR probability semantics are unchanged. */
final class ResearchScorePresentation {
    private static final ObjectMapper JSON=new ObjectMapper();
    static final String MEANING="Uncalibrated research score displayed as a percentage; not a calibrated patient event probability.";
    private ResearchScorePresentation(){}
    static Double percent(JsonNode score){
        if(score==null||!score.isNumber())return null;
        double raw=score.asDouble();return Double.isFinite(raw)&&raw>=0&&raw<=1?raw*100:null;
    }
    static String formatPercent(JsonNode score){
        Double value=percent(score);if(value==null)return "Unavailable";
        if(value>0&&value<.01)return "<0.01%";
        if(value>99.99&&value<100)return ">99.99%";
        return String.format(Locale.ROOT,"%.2f%%",value);
    }
    static ObjectNode contract(JsonNode score){
        var r=JSON.createObjectNode().put("outputType","RESEARCH_SCORE_PERCENT").put("label","Research score (%)")
                .put("unit","%").put("formula","raw research score * 100").put("meaning",MEANING)
                .put("calibrationStatus","NOT_ESTABLISHED_FOR_CLINICAL_PROBABILITY");
        r.put("percent",percent(score));r.putNull("eventProbability");return r;
    }
}
