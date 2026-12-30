package lk.gov.health.govcare.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ResearchScorePresentationTest {
    private final ObjectMapper json=new ObjectMapper();
    @Test void percentageScaleRetainsTheRawScoreAndDoesNotCreateAnEventProbability(){
        var score=json.valueToTree(.0691742990165768);var original=score.deepCopy();
        var display=ResearchScorePresentation.contract(score);
        assertEquals(6.91742990165768,display.path("percent").asDouble(),1e-12);
        assertEquals("6.92%",ResearchScorePresentation.formatPercent(score));
        assertEquals(original,score);assertTrue(display.path("eventProbability").isNull());
        assertEquals("RESEARCH_SCORE_PERCENT",display.path("outputType").asText());
        assertTrue(display.path("meaning").asText().contains("not a calibrated patient event probability"));
    }
    @Test void missingInvalidAndBoundaryValuesDoNotBecomeFabricatedPercentages(){
        for(var value:new Object[]{null,"0.5",Double.NaN,Double.POSITIVE_INFINITY,-.1,1.1}){
            var node=json.valueToTree(value);assertNull(ResearchScorePresentation.percent(node));
            assertEquals("Unavailable",ResearchScorePresentation.formatPercent(node));
        }
        assertEquals("0.00%",ResearchScorePresentation.formatPercent(json.valueToTree(0)));
        assertEquals("100.00%",ResearchScorePresentation.formatPercent(json.valueToTree(1)));
        assertEquals("<0.01%",ResearchScorePresentation.formatPercent(json.valueToTree(.00001)));
        assertEquals(">99.99%",ResearchScorePresentation.formatPercent(json.valueToTree(.999999)));
    }
}
