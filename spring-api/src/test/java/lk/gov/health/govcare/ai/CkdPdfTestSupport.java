package lk.gov.health.govcare.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import java.io.IOException;
import static org.junit.jupiter.api.Assertions.*;

/** Verifies the concise printed report separately from its lossless source attachment. */
final class CkdPdfTestSupport {
    private static final ObjectMapper JSON=new ObjectMapper()
        .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS,DeserializationFeature.USE_BIG_INTEGER_FOR_INTS);
    private CkdPdfTestSupport(){}

    static String text(PDDocument pdf)throws IOException{
        return new PDFTextStripper().getText(pdf).replaceAll("\\s+"," ");
    }

    static String concise(PDDocument pdf)throws IOException{
        assertTrue(pdf.getNumberOfPages()>0&&pdf.getNumberOfPages()<=4,"Every production report is limited to four pages");
        String text=text(pdf);
        for(String heading:new String[]{"CKD CLINICAL SUMMARY","MEASUREMENTS AND TRENDS","SAVED PREDICTIONS","CLINICIAN REVIEW AND FOLLOW-UP"})
            assertTrue(text.contains(heading),"Missing concise clinical section: "+heading);
        assertFalse(text.contains("\ufffd"),"Report text remains selectable without replacement glyphs");
        return text;
    }

    /** Compare the JSON wire content with exact numeric values, independent of node width or decimal scale. */
    static void assertSourceEquals(JsonNode expected,JsonNode actual)throws IOException{
        assertNotNull(expected,"Expected source is a JSON node");
        assertNotNull(actual,"Attached source is a JSON node");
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

    static JsonNode source(PDDocument pdf)throws IOException{
        var catalog=pdf.getDocumentCatalog().getNames();assertNotNull(catalog,"The report retains a source attachment");
        var tree=catalog.getEmbeddedFiles();assertNotNull(tree,"The report retains a source attachment");
        var names=tree.getNames();assertNotNull(names,"Source attachment names are present");
        var spec=names.get("saved-clinical-snapshot.json");
        if(spec==null)spec=names.values().stream().filter(s->"saved-clinical-snapshot.json".equals(s.getFile())).findFirst().orElse(null);
        assertNotNull(spec,"Full saved evidence remains attached");
        var file=spec.getEmbeddedFile();if(file==null)file=spec.getEmbeddedFileUnicode();
        assertNotNull(file,"The source attachment has content");
        return JSON.readTree(file.toByteArray());
    }
}
