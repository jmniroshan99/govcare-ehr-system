package lk.gov.health.govcare.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.lowagie.text.*;
import com.lowagie.text.pdf.*;
import java.awt.Color;
import java.util.ArrayList;
import java.util.List;

/** Presentation of immutable saved results. No clinical calculation or inference. */
final class ClinicalIntelligencePdfSummary {
    private static final Color NAVY=CkdPdfLayout.NAVY, TEAL=CkdPdfLayout.TEAL, MUTED=CkdPdfLayout.MUTED;
    private static final List<String> KEYS=List.of("anemia","hyperkalemia","dialysisAdequacy","renalTrajectory","renalDeterioration","kidneyFailureStatus","cardiovascularMonitoring");
    private ClinicalIntelligencePdfSummary(){}

    static void add(Document d,PdfWriter writer,JsonNode snapshot)throws Exception{
        writer.addFileAttachment("saved-clinical-snapshot.json",PdfFileSpecification.fileEmbedded(writer,null,
                "saved-clinical-snapshot.json",snapshot.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        CkdPdfLayout.heading(d,writer,"CKD Related Clinical Intelligence Summary");
        add(d,"Recorded measurements, observed changes, research predictions and input coverage are separate outputs.");
        meta(d,"Assessment-linked snapshot: "+snapshot.path("snapshotId").asText("Not recorded"));
        meta(d,"Evaluated: "+date(snapshot.path("generatedAt"))+" | Rules: "+snapshot.path("clinicalRulesVersion").asText());
        meta(d,"Times use UTC with recorded precision. The unchanged saved source, including original timestamps and provenance, is attached as saved-clinical-snapshot.json.");
        var overview=CkdPdfLayout.table(1.25f,2.2f,2.1f);
        overview.setSplitLate(true);
        headers(overview,"Clinical area","Recorded finding","Research output / review");
        for(String key:List.of("anemia","hyperkalemia","dialysisAdequacy","renalTrajectory","cardiovascularMonitoring")){
            var c=assessment(snapshot,key);var p=c.path("prediction");
            var finding=contentCell();
            finding.addElement(line(c.path("clinicalSignal").path("label").asText("Not assessed"),10,Font.BOLD,NAVY));
            if(c.path("currentValue").isNumber()){
                finding.addElement(line(recordedLabel(key)+": "+number(c.path("currentValue"))+" "+c.path("unit").asText(),10,Font.BOLD,NAVY));
                finding.addElement(line("Collected: "+date(c.path("currentAt")),8.5f,Font.NORMAL,MUTED));
            }else finding.addElement(line(key.equals("cardiovascularMonitoring")?"Cardiovascular event risk not estimated - risk-factor review available.":c.path("trend").path("ready").asBoolean()?"Dated change available in the evidence section.":"Result not calculated / not established.",9,Font.NORMAL,NAVY));
            finding.addElement(line("Recorded-input coverage: "+c.path("coverage").path("label").asText("Not established"),8.5f,Font.NORMAL,MUTED));
            finding.addElement(line("Evidence quality: "+readable(c.path("evidenceQuality").path("status").asText("NOT_ASSESSED")),8.5f,Font.NORMAL,MUTED));
            overview.addCell(CkdPdfLayout.cell(title(key),false));overview.addCell(finding);
            var output=contentCell();
            output.addElement(line("Prediction readiness: "+readable(p.path("status").asText("NOT_ASSESSED")),9,Font.BOLD,NAVY));
            if(p.path("value").isNumber())output.addElement(line("Predicted value: "+number(p.path("value"))+" "+p.path("unit").asText(),10,Font.BOLD,TEAL));
            if(p.path("researchScore").isNumber())output.addElement(line("Research score: "+ResearchScorePresentation.formatPercent(p.path("researchScore"))+" (uncalibrated score percentage; not a patient event probability)",9,Font.BOLD,TEAL));
            output.addElement(line(p.path("reason").asText(),8.5f,Font.NORMAL,MUTED));
            output.addElement(line("Review: "+readable(ClinicalPdfData.review(snapshot,key,c).path("status").asText("AWAITING_REVIEW")),9,Font.BOLD,NAVY));
            overview.addCell(output);
        }
        d.add(overview);
        add(d,"Why this result? The saved rule, equation or model and its evidence are documented below. Coverage is not evidence quality or event risk. Unavailable predictions do not suppress relevant recorded abnormalities.");
        CkdPdfLayout.ensureSpace(d,writer,180);
        CkdPdfLayout.heading(d,writer,"SAVED CLINICAL EVIDENCE AND REVIEW");
        meta(d,"These sections use the assessment-linked snapshot identified above. No inference is run during export.");
        for(String key:KEYS)details(d,writer,snapshot,key);
    }

    private static void details(Document d,PdfWriter writer,JsonNode snapshot,String key)throws Exception{
        var c=assessment(snapshot,key);var p=c.path("prediction");
        CkdPdfLayout.heading(d,writer,title(key));
        if(c.path("currentValue").isNumber())d.add(line(recordedLabel(key)+": "+number(c.path("currentValue"))+" "+c.path("unit").asText()+" | "+c.path("clinicalSignal").path("label").asText(),11,Font.BOLD,NAVY));
        add(d,c.path("message").asText());
        var requirementDetails=new ArrayList<String>();for(var r:c.path("coverage").path("requiredInputs"))requirementDetails.add(r.path("detail").asText());
        for(var statement:c.path("explanation").path("statements"))if(!requirementDetails.contains(statement.asText())&&!statement.asText().equals(c.path("message").asText()))add(d,"Explanation: "+statement.asText());
        for(var warning:c.path("evidenceQuality").path("warnings"))d.add(line("Evidence limitation: "+warning.asText(),9.5f,Font.NORMAL,new Color(145,74,12)));
        var evidence=ClinicalPdfData.distinctEvidence(c.path("explanation").path("evidence"));
        if(!evidence.isEmpty()){
            var table=CkdPdfLayout.table(1.35f,1.55f,2.1f);
            var evidenceHeading=new PdfPCell(CkdPdfLayout.phrase("Recorded evidence",10,Font.BOLD,TEAL));
            evidenceHeading.setColspan(3);evidenceHeading.setBorder(Rectangle.NO_BORDER);evidenceHeading.setPaddingTop(5);evidenceHeading.setPaddingBottom(7);
            table.addCell(evidenceHeading);
            headers(table,"Measurement / value","Collection time (UTC)","Source and identifier");table.setHeaderRows(2);
            // Keep a measurement, its date and its provenance together whenever
            // that row fits a page. Oversized rows may still continue safely.
            table.setSplitLate(true);
            for(var f:evidence){
                table.addCell(CkdPdfLayout.cell(f.path("label").asText()+"\n"+number(f.path("value"))+" "+f.path("unit").asText(),false));
                table.addCell(CkdPdfLayout.cell(date(f.path("observedAt")),false));
                table.addCell(CkdPdfLayout.cell(evidenceSource(f),false));
            }
            d.add(table);
            meta(d,"Identical evidence rows are shown once. Distinct collection times, source records and provenance are retained.");
        }
        change(d,writer,"Measured change",c.path("measuredChange").isObject()?c.path("measuredChange"):c.path("trend"));
        subheading(d,writer,"Input coverage and supporting investigations");
        meta(d,"Coverage: "+c.path("coverage").path("label").asText("Not established")+". "+c.path("coverage").path("meaning").asText());
        var requirements=new ArrayList<String>();for(var r:c.path("coverage").path("requiredInputs"))if(!r.path("satisfied").asBoolean())requirements.add(r.path("label").asText());
        if(!requirements.isEmpty())meta(d,"Missing or unverified requirements: "+String.join("; ",requirements));
        for(var r:c.path("coverage").path("requiredInputs"))meta(d,r.path("label").asText()+": "+(r.path("recorded").asBoolean()?"recorded":"missing")+"; "+(r.path("satisfied").asBoolean()?"requirement satisfied":"requires review")+". "+r.path("detail").asText());
        var missing=new ArrayList<String>();
        for(var investigation:c.path("supportingInvestigations")){
            String label=readable(investigation.path("key").asText());
            if(investigation.path("available").asBoolean())meta(d,"Supporting investigation "+label+": "+number(investigation.path("measurement").path("value"))+" "+investigation.path("measurement").path("unit").asText());
            else missing.add(label);
        }
        if(!missing.isEmpty())meta(d,"Supporting investigations not linked: "+String.join(", ",missing)+". Source review required.");
        if(c.has("bloodPressurePair"))meta(d,"Paired blood pressure: "+(c.path("bloodPressurePair").path("verified").asBoolean()?c.path("bloodPressurePair").path("value").asText():"not verified; separate component provenance retained")+". "+c.path("bloodPressurePair").path("reason").asText());

        subheading(d,writer,"Research output - separate from measured findings");
        add(d,"Prediction readiness: "+readable(p.path("status").asText("NOT_ASSESSED"))+". "+p.path("reason").asText());
        if(p.path("value").isNumber())d.add(line("Predicted value: "+number(p.path("value"))+" "+p.path("unit").asText(),11,Font.BOLD,TEAL));
        if(p.path("researchScore").isNumber())d.add(line("Research score: "+ResearchScorePresentation.formatPercent(p.path("researchScore"))+" (uncalibrated score percentage; not a patient event probability)",10,Font.BOLD,TEAL));
        meta(d,"Future output: "+p.path("outcome").asText("Not specified")+" | Horizon: "+p.path("horizon").asText("Not established"));
        if(p.hasNonNull("sourcePredictionId")){
            meta(d,"Saved prediction validity: "+readable(p.path("validity").asText()));
            if(!p.path("value").isNumber()&&p.path("savedValue").isNumber())meta(d,"Historical saved forecast: "+number(p.path("savedValue"))+" "+p.path("unit").asText()+"; not current");
            if(!p.path("researchScore").isNumber()&&p.path("savedResearchScore").isNumber())meta(d,"Historical research score: "+ResearchScorePresentation.formatPercent(p.path("savedResearchScore"))+" (uncalibrated score percentage; not an event probability); not current");
        }
        if(p.path("value").isNumber())change(d,writer,"Forecast change from origin",p.path("comparison"));
        if(!p.path("baselineExplanation").asText().isBlank())add(d,p.path("baselineExplanation").asText());
        if(p.path("uncertainty").isObject()){
            meta(d,"Internal research band: "+number(p.path("uncertainty").path("low"))+" to "+number(p.path("uncertainty").path("high"))+" "+p.path("unit").asText()+"; clinical coverage not established.");
            structured(d,"Model interval",p.path("uncertainty"));
        }
        if(p.hasNonNull("dataQuality"))structured(d,"Model input quality / imputation",p.path("dataQuality"));
        if(!p.path("attribution").path("top_factors").isEmpty()){
            var factors=CkdPdfLayout.table(1.7f,1,1,1);headers(factors,"Model association (not causal)","Predictor","Contribution","Imputed");
            for(var f:p.path("attribution").path("top_factors"))for(String value:List.of(f.path("feature").asText(),number(f.path("value")),number(f.path("contribution"))+" "+p.path("attribution").path("contribution_unit").asText("not established"),String.valueOf(f.path("imputed").asBoolean())))factors.addCell(CkdPdfLayout.cell(value,false));
            d.add(factors);
        }
        if(p.hasNonNull("sourcePredictionId")){
            var v=p.path("verification");
            add(d,"Forecast versus next observed result: "+readable(v.path("status").asText()));
            if(v.path("status").asText().equals("COMPARED")){
                meta(d,"Actual: "+number(v.path("actualValue"))+" "+v.path("unit").asText()+" | "+date(v.path("actualAt"))+" | elapsed "+number(v.path("elapsedDays"))+" days | "+readable(v.path("comparisonMode").asText()));
                if(v.path("absoluteError").isNumber())meta(d,"Saved forecast: "+number(v.path("predictedValue"))+" | Absolute forecast error: "+number(v.path("absoluteError"))+" "+v.path("errorUnit").asText());
                if(v.path("observedEvent").isBoolean())meta(d,"Observed next potassium >=5.5: "+v.path("observedEvent").asBoolean()+" | Uncalibrated research score: "+ResearchScorePresentation.formatPercent(v.path("researchScore"))+"; not an event probability");
            }
            meta(d,v.path("reason").asText()+" "+v.path("meaning").asText());
            for(var item:p.path("verificationHistory")){
                var history=item.path("verification");
                meta(d,"Saved forecast comparison: "+item.path("predictionId").asText()+" | origin "+date(item.path("originAt"))+" | "+readable(history.path("status").asText())+" | actual "+number(history.path("actualValue"))+" "+history.path("unit").asText()+" | absolute error "+number(history.path("absoluteError"))+" "+history.path("errorUnit").asText()+". "+history.path("reason").asText());
            }
        }else meta(d,"No saved prediction is linked to this output. Missing prediction metadata does not imply a missing measurement.");
        subheading(d,writer,"Clinician review");
        var review=ClinicalPdfData.review(snapshot,key,c);
        add(d,"Clinician review: "+readable(review.path("status").asText("AWAITING_REVIEW"))+" | version "+review.path("version").asText("0"));
        for(String field:List.of("reason","note","modifiedInterpretation"))if(!review.path(field).asText("").isBlank())add(d,(field.equals("modifiedInterpretation")?"Revised interpretation":field.equals("note")?"Clinical notes":"Review reason")+": "+review.path(field).asText(""));
        if(!review.path("actorId").asText("").isBlank())meta(d,"Reviewed by: "+review.path("actorId").asText(""));
        if(!review.path("reviewedAt").asText("").isBlank())meta(d,"Reviewed at: "+date(review.path("reviewedAt")));
        if(review.path("note").asText("").isBlank())meta(d,"Clinical notes: None recorded.");
        subheading(d,writer,"Method and provenance");
        meta(d,"Rule/method: "+c.path("rule").path("id").asText()+" | "+c.path("rule").path("version").asText()+" | "+c.path("method").asText());
        if(p.path("model").isObject())meta(d,"Model: "+p.path("model").path("model").asText("Unavailable")+" | Version: "+p.path("model").path("modelVersion").asText("Not recorded")+" | Method: "+p.path("model").path("method").asText("Not recorded")+" | Clinical validation: "+p.path("clinicalValidation").asText("Not recorded"));
        if(p.hasNonNull("sourcePredictionId")){
            var provenance=CkdPdfLayout.table(1,3);
            pair(provenance,"Prediction source",p.path("sourcePredictionId").asText());
            pair(provenance,"Input fingerprint",p.path("inputFingerprint").asText("Unavailable"));
            pair(provenance,"Origin",date(p.path("originAt")));pair(provenance,"Evaluated",date(p.path("evaluatedAt")));d.add(provenance);
        }
        meta(d,c.path("rule").path("localApproval").asText());
        for(var source:c.path("rule").path("sources"))meta(d,"Reference: "+source.asText());
    }

    private static void change(Document d,PdfWriter writer,String label,JsonNode value)throws DocumentException{
        if(!value.isObject())return;
        if(!value.path("ready").asBoolean()){meta(d,label+": unavailable. "+value.path("reason").asText());return;}
        CkdPdfLayout.ensureSpace(d,writer,65);
        String relative=value.path("percentChange").isNumber()?number(value.path("percentChange"))+"%":"unavailable (zero denominator)";
        d.add(line(label+": "+number(value.path("absoluteChange"))+" "+(value.path("unit").asText().equals("%")?"percentage points":value.path("unit").asText())+" | relative change "+relative,10,Font.BOLD,NAVY));
        if(value.path("previousAt").isTextual())meta(d,"Observed dated pair: "+number(value.path("previousValue"))+" to "+number(value.path("currentValue"))+" "+value.path("unit").asText()+" | "+date(value.path("previousAt"))+" to "+date(value.path("currentAt")));
        if(value.path("intervalDays").isNumber())meta(d,"Elapsed: "+number(value.path("intervalDays"))+" days");
        meta(d,value.path("meaning").asText(value.path("message").asText()));
    }
    private static void structured(Document d,String label,JsonNode node)throws DocumentException{
        if(node.isObject()){var fields=node.fields();while(fields.hasNext()){var field=fields.next();structured(d,label+" / "+readable(field.getKey()),field.getValue());}}
        else if(node.isArray()){for(int i=0;i<node.size();i++)structured(d,label+" ["+(i+1)+"]",node.get(i));}
        else meta(d,label+": "+(node.isNull()?"Not recorded":node.asText()));
    }
    private static String evidenceSource(JsonNode evidence){
        var text=new StringBuilder(readable(evidence.path("source").asText("Not recorded"))).append('\n').append(evidence.path("sourceId").asText("Not recorded"));
        var fields=evidence.fields();
        while(fields.hasNext()){
            var field=fields.next();
            if(List.of("label","value","unit","observedAt","source","sourceId","key","state","available","recordedAt","originalValue","originalUnit").contains(field.getKey()))continue;
            if(field.getKey().equals("assessmentId")&&field.getValue().equals(evidence.path("sourceId")))continue;
            if(field.getValue().isNull()||field.getValue().isArray()&&field.getValue().isEmpty())continue;
            sourceField(text,field.getKey(),field.getValue());
        }
        if(evidence.hasNonNull("originalUnit")&&!evidence.path("unit").equals(evidence.path("originalUnit")))text.append("\nOriginal: ").append(evidence.path("originalValue").asText()).append(' ').append(evidence.path("originalUnit").asText());
        return text.toString();
    }
    private static void sourceField(StringBuilder text,String key,JsonNode value){
        if(value.isObject())value.fields().forEachRemaining(field->sourceField(text,key+" / "+field.getKey(),field.getValue()));
        else if(value.isArray()){for(int i=0;i<value.size();i++)sourceField(text,key+" ["+(i+1)+"]",value.get(i));}
        else text.append('\n').append(key).append(": ").append(value.isNull()?"Not recorded":value.asText());
    }
    private static PdfPCell contentCell(){var cell=new PdfPCell();cell.setPadding(8);cell.setBorderColor(CkdPdfLayout.BORDER);return cell;}
    private static void pair(PdfPTable table,String name,String value){table.addCell(CkdPdfLayout.cell(name,false));table.addCell(CkdPdfLayout.cell(value,false));}
    private static void headers(PdfPTable table,String...labels){for(var label:labels)table.addCell(CkdPdfLayout.cell(label,true));table.setHeaderRows(1);}
    private static void subheading(Document d,PdfWriter writer,String text)throws DocumentException{CkdPdfLayout.ensureSpace(d,writer,58);var p=line(text,10,Font.BOLD,TEAL);p.setSpacingBefore(7);d.add(p);}
    private static void add(Document d,String text)throws DocumentException{if(!text.isBlank())d.add(line(text,9.5f,Font.NORMAL,NAVY));}
    private static void meta(Document d,String text)throws DocumentException{if(!text.isBlank())d.add(line(text,8.5f,Font.NORMAL,MUTED));}
    private static Paragraph line(String text,float size,int style,Color color){return CkdPdfLayout.paragraph(text,size,style,color);}
    private static String date(JsonNode node){return CkdPdfLayout.timestamp(node.isTextual()?node.asText():null);}
    private static JsonNode assessment(JsonNode snapshot,String key){return key.equals("cardiovascularMonitoring")?snapshot.path(key):snapshot.path(key).path("clinicalAssessment");}
    private static String recordedLabel(String key){return switch(key){case "anemia"->"Recorded hemoglobin";case "hyperkalemia"->"Recorded potassium";case "dialysisAdequacy"->"Measured URR";default->"Recorded result";};}
    private static String title(String key){return switch(key){case "anemia"->"Hemoglobin Assessment";case "hyperkalemia"->"Potassium Assessment";case "dialysisAdequacy"->"Dialysis Adequacy";case "renalTrajectory"->"Renal Function and Progression";case "renalDeterioration"->"Acute Creatinine Review";case "kidneyFailureStatus"->"Recorded Kidney / Dialysis Status";default->"Cardiovascular Surveillance";};}
    private static String number(JsonNode node){return node.isNumber()?node.decimalValue().setScale(4,java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString():"Not recorded";}
    private static String readable(String value){return value.replace('_',' ').toLowerCase(java.util.Locale.ROOT);}
}
