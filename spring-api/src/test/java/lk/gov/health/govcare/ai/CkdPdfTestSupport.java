package lk.gov.health.govcare.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import java.io.IOException;
import static org.junit.jupiter.api.Assertions.*;

/** Verifies the concise printed report separately from its server-side source. */
final class CkdPdfTestSupport {
    private static final ObjectMapper JSON=new ObjectMapper()
        .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS,DeserializationFeature.USE_BIG_INTEGER_FOR_INTS);
    private CkdPdfTestSupport(){}

    static String text(PDDocument pdf)throws IOException{
        return new PDFTextStripper().getText(pdf).replaceAll("\\s+"," ");
    }

    static String concise(PDDocument pdf)throws IOException{
        assertEquals(2,pdf.getNumberOfPages());
        assertTrue(pdf.getDocumentCatalog().getNames()==null || pdf.getDocumentCatalog().getNames().getEmbeddedFiles()==null);
        for(var page:pdf.getPages()){
            assertEquals(595,page.getMediaBox().getWidth(),1);
            assertEquals(842,page.getMediaBox().getHeight(),1);
        }
        String text=text(pdf);
        for(String heading:new String[]{"CHRONIC KIDNEY DISEASE - CLINICAL ASSESSMENT","Measurements and trends","PREDICTIVE INTELLIGENCE AND CLINICAL REVIEW","Page 1 of 2","Page 2 of 2"})
            assertTrue(text.contains(heading),"Missing concise clinical section: "+heading);
        assertFalse(text.contains("\ufffd"),"Report text remains selectable without replacement glyphs");
        return text;
    }

    /** Compare the JSON wire content with exact numeric values, independent of node width or decimal scale. */
    static void assertSourceEquals(JsonNode expected,JsonNode actual)throws IOException{
        assertNotNull(expected,"Expected source is a JSON node");
        assertNotNull(actual,"Stored source is a JSON node");
        assertEquals(expected.isMissingNode(),actual.isMissingNode(),"Saved source field presence is preserved");
        if(expected.isMissingNode())return;
        JsonNode canonicalExpected=JSON.readTree(JSON.writeValueAsBytes(expected));
        JsonNode canonicalActual=JSON.readTree(JSON.writeValueAsBytes(actual));
        String difference=firstDifference(canonicalExpected,canonicalActual,"");
        assertNull(difference,()->"Saved source differs at "+difference);
    }

    private static String firstDifference(JsonNode expected,JsonNode actual,String path){
        if(expected.equals(actual))return null;
        if(expected.isNumber()&&actual.isNumber()&&expected.decimalValue().compareTo(actual.decimalValue())==0)return null;
        if(expected.isObject()&&actual.isObject()){
            var fields=expected.fieldNames();
            while(fields.hasNext()){
                String name=fields.next();
                String child=path+"/"+name.replace("~","~0").replace("/","~1");
                if(!actual.has(name))return child+" (missing field)";
                String difference=firstDifference(expected.get(name),actual.get(name),child);
                if(difference!=null)return difference;
            }
            var actualFields=actual.fieldNames();
            while(actualFields.hasNext()){
                String name=actualFields.next();
                if(!expected.has(name))return path+"/"+name.replace("~","~0").replace("/","~1")+" (unexpected field)";
            }
            return null;
        }else if(expected.isArray()&&actual.isArray()){
            if(expected.size()!=actual.size())return path+" (array size "+expected.size()+" versus "+actual.size()+")";
            for(int i=0;i<expected.size();i++){
                String difference=firstDifference(expected.get(i),actual.get(i),path+"/"+i);
                if(difference!=null)return difference;
            }
            return null;
        }
        return (path.isEmpty()?"/":path)+" ("+describe(expected)+" versus "+describe(actual)+")";
    }

    private static String describe(JsonNode node){
        String value=node.isContainerNode()?"":node.toString();
        if(value.length()>80)value=value.substring(0,77)+"...";
        return node.getClass().getSimpleName()+(value.isEmpty()?"":" "+value);
    }

}
