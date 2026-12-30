package lk.gov.health.govcare.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.lowagie.text.*;
import com.lowagie.text.pdf.*;
import java.awt.Color;
import java.util.List;
import java.util.Locale;

/** Renders stored evidence only. No calculator, clinical assembler or ML dependency. */
final class CkdOutlookReport {
    private static final Color NAVY=new Color(11,37,69), TEAL=new Color(0,137,123);
    private CkdOutlookReport() {}
    static void add(Document d,PdfWriter writer,JsonNode value) throws DocumentException {
        if(value!=null&&!value.isNull())d.newPage();
        CkdPdfLayout.heading(d,writer,"FIVE-YEAR CKD OUTLOOK");
        d.add(text("Future risk, current evidence, and clinical planning",10,Font.NORMAL,TEAL));
        d.add(text("RESEARCH PREVIEW | Local clinical validation: NOT COMPLETED",9,Font.BOLD,NAVY));
        if(value==null||value.isNull()) {
            d.add(text("No long-term outlook assessment has been stored. Open the authorized 5-Year CKD Outlook workspace to review eligibility and calculate an assessment. No new inference or risk calculation was performed for this export.",10,Font.NORMAL,Color.DARK_GRAY));
            return;
        }
        var model=value.path("model");
        d.add(text("Assessment: "+value.path("id").asText()+" | As of "+date(value.path("assessedAt").asText()),8,Font.NORMAL,Color.DARK_GRAY));
        d.add(text("All timestamps are shown in UTC with their recorded precision.",8,Font.NORMAL,Color.DARK_GRAY));
        d.add(text("Status: "+readable(value.path("status").asText())+" | Review: "+readable(value.path("reviewState").asText("AWAITING_REVIEW")),10,Font.BOLD,TEAL));
        PdfPTable outcome=CkdPdfLayout.table(1,1);outcome.setSpacingBefore(8);outcome.setSpacingAfter(10);
        cell(outcome,"WITHIN TWO YEARS\n"+risk(value.path("twoYearRisk")),true);
        cell(outcome,"WITHIN FIVE YEARS\n"+risk(value.path("fiveYearRisk")),true);d.add(outcome);
        d.add(text(model.path("outcome").asText(),10,Font.BOLD,NAVY));
        d.add(text(value.path("interpretation").asText(),10,Font.NORMAL,Color.DARK_GRAY));
        for(JsonNode reason:value.path("reasons"))d.add(text("Review: "+reason.asText(),10,Font.NORMAL,Color.DARK_GRAY));
        heading(d,writer,"Recorded clinical evidence");
        PdfPTable inputs=CkdPdfLayout.table(1.1f,1.0f,1.8f,2.3f);inputs.setHeaderRows(1);
        for(String text:List.of("Input","Value / unit","Measurement time","Evidence source"))cell(inputs,text,true);
        for(String key:List.of("age","sex","egfr","acr")) {
            JsonNode v=value.path("evidence").path("inputs").path(key);
            cell(inputs,v.path("label").asText(key),false);
            cell(inputs,(v.hasNonNull("value")?v.path("value").asText():"Missing")+" "+v.path("unit").asText(""),false);
            cell(inputs,date(v.path("observedAt").asText("Demographic / clinical confirmation")),false);
            cell(inputs,v.path("source").asText("Recorded evidence")+" "+v.path("sourceId").asText(""),false);
        }
        d.add(inputs);
        d.add(text("Current recorded stage: "+value.path("evidence").path("stage").asText("Unknown")+" | Dialysis context: "+readable(value.path("evidence").path("dialysisStatus").asText("Unconfirmed")),9,Font.NORMAL,Color.DARK_GRAY));
        heading(d,writer,"Observed kidney history - recorded measurements only");
        PdfPTable history=CkdPdfLayout.table(1,2,2);history.setHeaderRows(1);
        for(String text:List.of("Metric","Measured at","Recorded value"))cell(history,text,true);
        int count=0;
        for(String key:List.of("egfr","acr")) {
            var points=value.path("evidence").path("history").path(key);
            for(int i=Math.max(0,points.size()-6);i<points.size();i++) {
                JsonNode point=points.get(i);if(!point.path("value").isNumber()||!point.path("observedAt").isTextual())continue;
                cell(history,key.equals("egfr")?"eGFR":"Urine ACR",false);cell(history,date(point.path("observedAt").asText()),false);cell(history,point.path("value").asText()+" "+point.path("unit").asText(),false);count++;
            }
        }
        if(count>0)d.add(history);else d.add(text("No dated historical measurements are available in this stored assessment.",9,Font.NORMAL,Color.DARK_GRAY));
        d.add(text("Up to six recent measurements per metric are shown. No five-year laboratory values are forecast.",9,Font.NORMAL,Color.DARK_GRAY));
        heading(d,writer,"Why this outlook?");
        d.add(text(model.path("name").asText()+" | "+model.path("version").asText()+" | "+model.path("calibration").asText(),9,Font.NORMAL,Color.DARK_GRAY));
        d.add(text(model.path("uncertainty").asText(),9,Font.NORMAL,Color.DARK_GRAY));
        if(value.has("confirmation"))d.add(text("Verified clinical context: "+value.path("confirmation").path("sourceNote").asText(),10,Font.NORMAL,Color.DARK_GRAY));
        heading(d,writer,"Clinician review and follow-up plan");
        JsonNode review=value.path("review");
        if(review.isObject()) {
            d.add(text("Reason: "+review.path("reason").asText(),10,Font.NORMAL,Color.DARK_GRAY));
            if(review.hasNonNull("clinical_note"))d.add(text("Clinician notes: "+review.path("clinical_note").asText(),10,Font.NORMAL,Color.DARK_GRAY));
            if(review.hasNonNull("modified_interpretation"))d.add(text("Clinician interpretation (equation output retained): "+review.path("modified_interpretation").asText(),10,Font.NORMAL,Color.DARK_GRAY));
            if(review.hasNonNull("reviewedAt")||review.hasNonNull("created_at"))d.add(text("Reviewed at: "+date(review.path("reviewedAt").asText(review.path("created_at").asText())),8,Font.NORMAL,Color.DARK_GRAY));
            if(review.hasNonNull("actor_id"))d.add(text("Reviewer: "+review.path("actor_id").asText(),8,Font.NORMAL,Color.DARK_GRAY));
            for(JsonNode plan:review.path("milestones"))d.add(text((plan.path("year").asInt()==0?"Today":"Year "+plan.path("year").asInt())+" - "+plan.path("title").asText(),10,Font.NORMAL,Color.DARK_GRAY));
            if(review.path("milestones").isEmpty())d.add(text("No follow-up milestones recorded.",9,Font.NORMAL,Color.DARK_GRAY));
        } else d.add(text("Awaiting clinician review. No follow-up milestones have been recorded.",10,Font.NORMAL,Color.DARK_GRAY));
        d.add(text("Future milestones are clinician-defined plans, not predicted clinical events.",9,Font.BOLD,NAVY));
        heading(d,writer,"Limitations and provenance");
        if(value.path("learnedModel").isObject()) {
            var learned=value.path("learnedModel");
            d.add(text("Learned five-year research model: "+readable(learned.path("status").asText())+". Probability: not estimated.",9,Font.BOLD,NAVY));
            for(JsonNode reason:learned.path("reasons"))d.add(text(reason.asText(),9,Font.NORMAL,Color.DARK_GRAY));
            d.add(text("Dataset audit SHA-256: "+learned.path("dataset_sha256").asText(),8,Font.NORMAL,Color.DARK_GRAY));
        }
        for(JsonNode limitation:value.path("limitations"))d.add(text("- "+limitation.asText(),9,Font.NORMAL,Color.DARK_GRAY));
        d.add(text("Reference: "+model.path("reference").asText(),9,Font.NORMAL,TEAL));
        d.add(text("Evidence fingerprint: "+value.path("evidenceFingerprint").asText()+"\nPDF reads the stored assessment and its latest appended review; no new prediction is generated.",8,Font.NORMAL,Color.DARK_GRAY));
    }
    private static String risk(JsonNode n){return n.isNumber()?n.asDouble()>0&&n.asDouble()<0.0001?"<0.01%":String.format(Locale.ROOT,"%.2f%%",n.asDouble()*100):"Not estimated";}
    private static String date(String value){return CkdPdfLayout.timestamp(value);}
    private static void heading(Document d,PdfWriter writer,String text)throws DocumentException{
        CkdPdfLayout.heading(d,writer,text);
    }
    private static void cell(PdfPTable t,String text,boolean header){t.addCell(CkdPdfLayout.cell(text,header));}
    private static String readable(String value){return value.replace('_',' ');}
    private static Paragraph text(String value,int size,int style,Color color){return CkdPdfLayout.paragraph(value,size>=9?Math.max(9.5f,size):8.5f,style,color);}
}
