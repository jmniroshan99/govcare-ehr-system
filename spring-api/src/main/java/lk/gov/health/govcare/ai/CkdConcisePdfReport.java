package lk.gov.health.govcare.ai;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.lowagie.text.*;
import com.lowagie.text.pdf.*;
import lk.gov.health.govcare.ai.predictive.CkdProgressionForecastService;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;

/** Four deliberately bounded summary pages; complete saved inputs remain in one source attachment. */
final class CkdConcisePdfReport {
    private static final Color INK=CkdPdfLayout.NAVY, TEAL=CkdPdfLayout.TEAL, GRAY=CkdPdfLayout.MUTED;
    private static final Color LIGHT=new Color(241,247,247), BORDER=CkdPdfLayout.BORDER, ALERT=new Color(164,31,42);
    private static final float LEFT=38, WIDTH=PageSize.A4.getWidth()-76, TOP=728, BODY=9.5f;
    private static final List<String> MODULES=List.of("anemia","hyperkalemia","dialysisAdequacy","renalTrajectory","renalDeterioration","kidneyFailureStatus","cardiovascularMonitoring");
    private static final List<String> METRICS=List.of("hemoglobin","potassium","creatinine","egfr","acr","urea","bun","urr","albumin","systolic","diastolic","hba1c","bmi","glucose");
    private static final ObjectMapper JSON=new ObjectMapper().findAndRegisterModules()
        .setSerializationInclusion(JsonInclude.Include.ALWAYS).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final Map<String,Object> assessment;
    private final List<Map<String,Object>> inputs,recommendations;
    private final Map<Integer,CkdProgressionForecastService.Forecast> forecasts;
    private final List<SriLankanRenalIntelligenceService.PredictionView> renal;
    private final JsonNode snapshot,outlook;
    private final ObjectNode source;
    private PdfContentByte canvas;

    private CkdConcisePdfReport(Map<String,Object> assessment,List<Map<String,Object>> inputs,List<Map<String,Object>> factors,
            List<Map<String,Object>> recommendations,UUID id,PredictiveIntelligenceService.Overview predictive,
            Map<Integer,CkdProgressionForecastService.Forecast> forecasts,List<SriLankanRenalIntelligenceService.PredictionView> renal,
            SriLankanRenalIntelligenceService.Overview renalOverview,JsonNode snapshot,JsonNode outlook){
        this.assessment=assessment;this.inputs=inputs;this.recommendations=recommendations;
        this.forecasts=forecasts;this.renal=renal;
        this.snapshot=snapshot==null?MissingNode.getInstance():snapshot;this.outlook=outlook==null?MissingNode.getInstance():outlook;
        source=JSON.createObjectNode().put("schema","GOVCARE_CKD_REPORT_SOURCE_1").put("assessmentId",id.toString());
        source.set("assessment",tree(assessment));source.set("inputs",tree(inputs));source.set("factors",tree(factors));
        source.set("recommendations",tree(recommendations));source.set("clinicalSnapshot",snapshot==null?NullNode.getInstance():snapshot.deepCopy());
        source.set("outlookSnapshot",outlook==null?NullNode.getInstance():outlook.deepCopy());
        source.set("renalPredictions",tree(renal));source.set("forecasts",tree(forecasts));
        source.set("predictive",tree(predictive));source.set("renalOverview",tree(renalOverview));
    }

    static byte[] render(Map<String,Object> assessment,List<Map<String,Object>> inputs,List<Map<String,Object>> factors,
            List<Map<String,Object>> recommendations,UUID id,PredictiveIntelligenceService.Overview predictive,
            Map<Integer,CkdProgressionForecastService.Forecast> forecasts,List<SriLankanRenalIntelligenceService.PredictionView> renal,
            SriLankanRenalIntelligenceService.Overview renalOverview,JsonNode snapshot,JsonNode outlook){
        try{
            var report=new CkdConcisePdfReport(assessment,inputs,factors,recommendations,id,predictive,forecasts,renal,renalOverview,snapshot,outlook);
            var bytes=new ByteArrayOutputStream();var document=new Document(PageSize.A4,38,38,48,64);
            var writer=PdfWriter.getInstance(document,bytes);document.open();report.canvas=writer.getDirectContent();
            writer.addFileAttachment("saved-clinical-snapshot.json",PdfFileSpecification.fileEmbedded(writer,null,"saved-clinical-snapshot.json",JSON.writeValueAsBytes(report.source)));
            report.header(1,"CKD CLINICAL SUMMARY");report.summary();
            document.newPage();report.canvas=writer.getDirectContent();report.header(2,"MEASUREMENTS AND TRENDS");report.measurements();
            document.newPage();report.canvas=writer.getDirectContent();report.header(3,"SAVED PREDICTIONS");report.predictions();
            document.newPage();report.canvas=writer.getDirectContent();report.header(4,"CLINICIAN REVIEW AND FOLLOW-UP");report.reviews();
            document.close();byte[] result=bytes.toByteArray();
            var reader=new PdfReader(result);
            try{if(reader.getNumberOfPages()!=4)throw new IllegalStateException("The CKD report must contain exactly four summary pages.");}
            finally{reader.close();}
            return result;
        }catch(Exception e){throw new IllegalStateException("Unable to generate four-page CKD summary",e);}
    }

    private void header(int page,String title)throws DocumentException{
        try(var stream=CkdConcisePdfReport.class.getResourceAsStream("/ckd-report-logo.png")){
            if(stream!=null){
                Image logo=Image.getInstance(stream.readAllBytes());
                logo.scaleToFit(44,46);
                logo.setAbsolutePosition(LEFT+WIDTH-logo.getScaledWidth(),748);
                canvas.addImage(logo);
            }
        }catch(java.io.IOException e){throw new DocumentException(e);}
        text(LEFT,794,WIDTH-50,28,title,16,Font.BOLD,TEAL);
        text(LEFT,761,WIDTH-50,19,"GovCare EHR | "+shortText(value(assessment.get("patient_no")),38)+" | "+date(value(assessment.get("created_at"))),9,Font.NORMAL,GRAY);
        canvas.setColorStroke(BORDER);canvas.setLineWidth(.6f);canvas.moveTo(LEFT,740);canvas.lineTo(LEFT+WIDTH,740);canvas.stroke();
        text(LEFT,48,WIDTH,16,"GovCare EHR | Clinical summary | Page "+page+" of 4",9,Font.NORMAL,GRAY);
    }

    private void summary()throws DocumentException{
        float y=TOP;
        row(y,44,new float[]{1,2.4f},new String[]{"Patient",value(assessment.get("full_name"))},false);y-=44;
        row(y,34,new float[]{1,2.4f},new String[]{"DOB / sex",value(assessment.get("date_of_birth"))+" | "+value(assessment.get("gender"))},false);y-=34;
        row(y,34,new float[]{1,2.4f},new String[]{"Assessment / facility",date(value(assessment.get("created_at")))+" | "+value(assessment.get("hospital_name"))},false);y-=42;
        band(y,"CKD classification and key findings");y-=26;
        row(y,42,new float[]{1,1,1},new String[]{
            "Classification: "+value(assessment.get("suggested_ckd_stage")),
            "G category: "+value(assessment.get("suggested_ckd_g_category")),
            "Suggested ICD: "+value(assessment.get("suggested_icd_code"))},false);y-=42;
        row(y,40,new float[]{1,1},new String[]{
            "Review band: "+readable(value(assessment.get("risk_category")))+" | Model: "+shortText(value(assessment.get("model_version")),44),
            "Model Score (%) | Screening: "+score(assessment.get("probability"))+" | Selected-class score: "+score(assessment.get("confidence"))+" (uncalibrated)"},false);y-=47;
        row(y,25,new float[]{1.15f,2.85f},new String[]{"Clinical area","Saved measured finding / review priority"},true);y-=25;
        for(String key:MODULES){
            var c=clinical(key);String finding=val(c.path("clinicalSignal").path("label"),val(c.path("riskLevel"),"Not assessed"));
            if(c.path("currentValue").isNumber())finding=measurement(key,c.path("currentValue"))+" "+c.path("unit").asText("")+" | "+finding;
            else if(module(key).path("currentValue").isNumber())finding=measurement(key,module(key).path("currentValue"))+" "+module(key).path("unit").asText("")+" | "+val(module(key).path("label"),finding);
            if(c.path("clinicalSignal").path("reviewPriority").asText("").contains("PROMPT"))finding+=" | Prompt source verification and review";
            if(!c.isObject()&&!module(key).isObject())finding="Not assessed / no saved clinical snapshot";
            row(y,43,new float[]{1.15f,2.85f},new String[]{title(key),finding},false);y-=43;
        }
        text(LEFT,y-8,WIDTH,28,"Clinical findings require clinician review. A single eGFR does not establish chronicity or ESRD.",9.5f,Font.NORMAL,ALERT);
        text(LEFT,102,WIDTH,32,"Concise summary. Complete evidence, identifiers and unabridged notes are retained in the EHR and saved-clinical-snapshot.json attachment.",9.5f,Font.NORMAL,GRAY);
    }

    private void measurements()throws DocumentException{
        text(LEFT,TOP,WIDTH,23,"Latest recorded measurements with Sri Lankan collection times and source status.",9.5f,Font.NORMAL,GRAY);
        float y=TOP-28;
        row(y,26,new float[]{1.1f,1.1f,1.2f,1.05f,1.15f},new String[]{"Measurement","Latest value","Collected (SLST)","Prior value","Source quality"},true);y-=26;
        for(String key:METRICS){
            JsonNode latest=latest(key);JsonNode prior=previous(key,latest);
            String unit=latest.path("unit").asText("");
            String quality=!latest.path("value").isNumber()?"Not recorded":instant(latest.path("observedAt").asText(""))==null?"Date unverified":latest.path("sourceVerified").asBoolean()?"Verified":"Source review";
            row(y,32,new float[]{1.1f,1.1f,1.2f,1.05f,1.15f},new String[]{metric(key),
                latest.path("value").isNumber()?measurement(key,latest.path("value"))+" "+unit:"Not recorded",
                date(latest.path("observedAt").asText("")),
                prior.path("value").isNumber()?measurement(key,prior.path("value"))+" "+unit:"Not established",quality},false);y-=32;
        }
        text(LEFT,y-6,WIDTH,27,"One prior comparable dated result per metric is shown. Complete measurements, dates, units and source records remain attached.",9.5f,Font.NORMAL,GRAY);
        y-=42;band(y,"Compact measured trend");y-=23;trend(y);
    }

    private void predictions()throws DocumentException{
        text(LEFT,TOP,WIDTH,23,"Previously saved forecasts and availability. Measured findings are presented separately on pages 1-2.",9.5f,Font.NORMAL,GRAY);
        float y=TOP-28;
        row(y,25,new float[]{1.1f,1.7f,2.2f},new String[]{"Clinical area","Saved output / availability","Essential limitation"},true);y-=25;
        for(String key:MODULES){
            var p=prediction(key);boolean saved=p.hasNonNull("sourcePredictionId");
            String output=readable(val(p.path("status"),"Not run"));
            if(saved&&p.path("value").isNumber())output="Saved forecast: "+number(p.path("value"))+" "+p.path("unit").asText("");
            else if(saved&&p.path("researchScore").isNumber())output="Research score: "+ResearchScorePresentation.formatPercent(p.path("researchScore"))+"; uncalibrated";
            else if(saved&&p.path("savedValue").isNumber())output="Historical forecast: "+number(p.path("savedValue"))+" "+p.path("unit").asText("")+"; not current";
            else if(saved&&p.path("savedResearchScore").isNumber())output="Historical research score: "+ResearchScorePresentation.formatPercent(p.path("savedResearchScore"))+"; not current";
            if(saved)output+=" | Origin: "+date(p.path("originAt").asText(""));
            String limit=val(p.path("reason"),"No compatible saved prediction is linked.");
            if(saved)limit=shortText(limit,140)+" | Clinical validation: "+readable(val(p.path("clinicalValidation"),"Not recorded"));
            row(y,58,new float[]{1.1f,1.7f,2.2f},new String[]{title(key),output,limit},false);y-=58;
        }
        y-=12;band(y,"Stored eGFR trajectory forecasts");y-=24;
        row(y,22,new float[]{.7f,1.2f,1.5f,1.6f},new String[]{"Horizon","Origin eGFR","Saved projection","Availability"},true);y-=22;
        for(int months:List.of(3,6,12)){
            var f=forecasts.get(months);
            row(y,25,new float[]{.7f,1.2f,1.5f,1.6f},new String[]{months+" months",f==null?"Not saved":number(f.currentEgfr()),
                f==null?"Not saved":number(f.projectedEgfr()),f==null?"No saved forecast":readable(f.status())},false);y-=25;
        }
        y-=9;
        text(LEFT,y,WIDTH,30,"Saved outlook: two-year risk "+risk(outlook.path("twoYearRisk"))+" | five-year risk "+risk(outlook.path("fiveYearRisk"))+".",9.5f,Font.NORMAL,INK);
        text(LEFT,95,WIDTH,30,"Research forecasts and uncalibrated scores are not diagnoses or patient event probabilities. Full model versions, uncertainty and provenance are attached.",9.5f,Font.NORMAL,GRAY);
    }

    private void reviews()throws DocumentException{
        text(LEFT,TOP,WIDTH,24,"Saved clinician decisions. Notes and revised interpretations below are excerpts; full saved records are attached.",9.5f,Font.NORMAL,GRAY);
        float y=TOP-28;
        row(y,24,new float[]{1.1f,3.9f},new String[]{"Clinical area","Saved decision / review excerpt"},true);y-=24;
        for(String key:MODULES){
            var r=ClinicalPdfData.review(snapshot,moduleKey(key),clinical(key));
            var saved=storedRenal(key);
            String fallback=saved==null?"Awaiting review":Objects.toString(saved.reviewState(),"Awaiting review");
            reviewRow(y,title(key),readable(val(r.path("status"),fallback)),
                r.path("modifiedInterpretation").asText(""),r.path("reason").asText(""),r.path("note").asText(""));
            y-=59;
        }
        JsonNode review=outlook.path("review");
        reviewRow(y,"Five-year outlook",readable(val(outlook.path("reviewState"),"Awaiting review")),
            review.path("modified_interpretation").asText(""),review.path("reason").asText(""),review.path("clinical_note").asText(""));y-=67;
        band(y,"Follow-up actions (saved)");y-=24;
        var actions=new ArrayList<String>();
        for(var recommendation:recommendations)actions.add(value(recommendation.get("recommendation_text")));
        for(var plan:review.path("milestones"))actions.add((plan.path("year").asInt()==0?"Today":"Year "+plan.path("year").asInt())+": "+plan.path("title").asText(""));
        if(actions.isEmpty())text(LEFT,y,WIDTH,26,"No saved follow-up actions recorded.",9.5f,Font.NORMAL,GRAY);
        else for(int i=0;i<Math.min(3,actions.size());i++)text(LEFT,y-i*21,WIDTH,20,(i+1)+". "+actions.get(i),9.5f,Font.NORMAL,INK);
        y-=70;band(y,"Brief references");y-=22;
        var refs=new LinkedHashSet<String>();
        for(String key:MODULES)for(var ref:clinical(key).path("rule").path("sources"))refs.add(briefReference(ref.asText()));
        if(!outlook.path("model").path("reference").asText("").isBlank())refs.add(briefReference(outlook.path("model").path("reference").asText()));
        text(LEFT,y,WIDTH,32,refs.isEmpty()?"No references recorded.":String.join(" | ",refs.stream().limit(3).toList()),9.5f,Font.NORMAL,GRAY);
    }

    private void reviewRow(float top,String label,String status,String revised,String reason,String note)throws DocumentException{
        background(LEFT,top,WIDTH,59,false);
        text(LEFT+6,top-4,108,49,label,9.5f,Font.BOLD,INK);
        text(LEFT+123,top-4,WIDTH-129,14,"Decision: "+status,9.5f,Font.BOLD,TEAL);
        String first=revised.isBlank()?"Reason: "+(reason.isBlank()?"None recorded":reason):"Revised interpretation: "+revised;
        text(LEFT+123,top-19,WIDTH-129,20,first,9.5f,Font.NORMAL,INK);
        String second=revised.isBlank()?"Notes: "+(note.isBlank()?"None recorded.":note)
            :"Reason: "+(reason.isBlank()?"None recorded":reason)+" | Notes: "+(note.isBlank()?"None recorded.":note);
        text(LEFT+123,top-39,WIDTH-129,16,second,9.5f,Font.NORMAL,GRAY);
    }

    private JsonNode clinical(String key){
        return key.equals("cardiovascularMonitoring")?module(key):module(key).path("clinicalAssessment");
    }
    private String moduleKey(String key){return key.equals("renalDeterioration")&&!snapshot.has(key)?"akiRisk":key.equals("kidneyFailureStatus")&&!snapshot.has(key)?"esrdRisk":key;}
    private JsonNode module(String key){return snapshot.path(moduleKey(key));}
    private JsonNode prediction(String key){
        var p=clinical(key).path("prediction");if(p.isObject())return p;
        var saved=storedRenal(key);
        if(saved==null)return MissingNode.getInstance();
        var out=saved.outputs();var normalized=JSON.createObjectNode().put("sourcePredictionId",saved.id().toString()).put("status",saved.status())
            .put("unit",out.path("unit").asText("")).put("originAt",out.path("forecast_origin_date").asText("")).put("clinicalValidation",out.path("clinical_validation_status").asText("Not established"));
        normalized.set("value",out.path("prediction"));normalized.set("researchScore",out.has("research_score")?out.path("research_score"):out.path("probability"));
        normalized.put("reason",out.path("message").asText(out.path("horizon_definition").asText("Stored research output; clinical validation not completed.")));
        return normalized;
    }
    private SriLankanRenalIntelligenceService.PredictionView storedRenal(String key){
        String model=switch(key){case "anemia"->"hb";case "hyperkalemia"->"hyperkalemia";case "dialysisAdequacy"->"urr";default->"";};
        return renal.stream().filter(r->r.modelKey().equals(model)).max(Comparator.comparing(SriLankanRenalIntelligenceService.PredictionView::createdAt)).orElse(null);
    }
    private JsonNode latest(String key){
        var current=snapshot.path("clinicalFeatureData").path("current").path(key);
        if(current.path("value").isNumber()&&current.path("available").asBoolean(true))return current;
        String area=switch(key){case "hemoglobin"->"anemia";case "potassium"->"hyperkalemia";case "creatinine"->"renalTrajectory";case "urr"->"dialysisAdequacy";default->"";};
        if(!area.isBlank()){
            var saved=clinical(area).path("currentValue").isNumber()?clinical(area):module(area);
            if(saved.path("currentValue").isNumber()){
                var node=JSON.createObjectNode();node.set("value",saved.path("currentValue"));
                node.put("unit",saved.path("unit").asText("")).put("observedAt",saved.path("currentAt").asText(""));return node;
            }
        }
        var points=points(key);if(!points.isEmpty())return points.getLast();
        String feature=switch(key){case "hemoglobin"->"HemoglobinLevels";case "potassium"->"SerumElectrolytesPotassium";case "creatinine"->"SerumCreatinine";case "egfr"->"GFR";case "acr"->"ACR";case "systolic"->"SystolicBP";case "diastolic"->"DiastolicBP";case "hba1c"->"HbA1c";case "bmi"->"BMI";case "glucose"->"FastingBloodSugar";case "bun"->"BUNLevels";default->key;};
        for(var input:inputs)if(feature.equals(value(input.get("feature_key")))){
            var node=JSON.createObjectNode().put("unit",Objects.toString(input.get("unit"),""));
            node.set("value",tree(input.get("value_numeric")));
            var meta=input.get("source_metadata");JsonNode data=meta instanceof String text?parse(text):tree(meta);
            node.put("observedAt",data.path("clinicalDate").asText(data.path("observedAt").asText("")));
            return node;
        }
        return MissingNode.getInstance();
    }
    private JsonNode previous(String key,JsonNode latest){
        Instant at=instant(latest.path("observedAt").asText(""));if(at==null)return MissingNode.getInstance();
        JsonNode selected=MissingNode.getInstance();
        for(var point:points(key))if(point.path("unit").asText("").equals(latest.path("unit").asText(""))){
            Instant prior=instant(point.path("observedAt").asText(""));
            if(prior!=null&&prior.isBefore(at))selected=point;
        }
        return selected;
    }
    private List<JsonNode> points(String key){
        var result=new LinkedHashSet<JsonNode>();
        for(var row:snapshot.path("renalTimeline").path("series").path(key))if(row.path("included").asBoolean()&&row.path("value").isNumber()&&instant(row.path("observedAt").asText(""))!=null)result.add(row);
        for(String module:MODULES)for(var row:clinical(module).path("explanation").path("evidence"))
            if(row.path("key").asText("").equals(key)&&row.path("value").isNumber()&&instant(row.path("observedAt").asText(""))!=null)result.add(row);
        var sorted=new ArrayList<JsonNode>(result);sorted.sort(Comparator.comparing(row->instant(row.path("observedAt").asText())));return sorted;
    }

    private void trend(float top)throws DocumentException{
        String selected="";List<JsonNode> points=List.of();
        for(String key:List.of("hemoglobin","egfr","creatinine")){
            var candidates=points(key).stream().filter(row->row.path("sourceVerified").asBoolean()).toList();
            if(candidates.size()>=2){selected=key;points=candidates.subList(Math.max(0,candidates.size()-6),candidates.size());break;}
        }
        if(points.isEmpty()){text(LEFT,top,WIDTH,60,"Trend not established: no comparable verified dated series. No forecast or collection date has been inferred.",9.5f,Font.NORMAL,GRAY);return;}
        String unit=points.getLast().path("unit").asText("");
        String context=points.getLast().path("sampleContext").asText("");
        points=points.stream().filter(p->p.path("unit").asText("").equals(unit)&&p.path("sampleContext").asText("").equals(context)).toList();
        if(points.size()<2){text(LEFT,top,WIDTH,50,"Trend not established. Comparable units and sampling contexts required.",9.5f,Font.NORMAL,GRAY);return;}
        text(LEFT,top,WIDTH,16,metric(selected)+" | "+unit+" | last "+points.size()+" verified observations; measured values only",9.5f,Font.NORMAL,INK);top-=18;
        float left=LEFT+42,right=LEFT+WIDTH-12,bottom=top-61,upper=top-5;
        double low=points.stream().mapToDouble(p->p.path("value").asDouble()).min().orElse(0),high=points.stream().mapToDouble(p->p.path("value").asDouble()).max().orElse(1);
        double padding=Math.max(.5,(high-low)*.1);low-=padding;high+=padding;
        long start=instant(points.getFirst().path("observedAt").asText()).toEpochMilli(),end=instant(points.getLast().path("observedAt").asText()).toEpochMilli();if(end<=start)end=start+1;
        canvas.setColorStroke(BORDER);canvas.setLineWidth(.5f);
        for(int i=0;i<3;i++){float y=bottom+i*(upper-bottom)/2;canvas.moveTo(left,y);canvas.lineTo(right,y);canvas.stroke();text(LEFT, y+5,38,14,number(low+i*(high-low)/2),9,Font.NORMAL,GRAY);}
        canvas.setColorStroke(TEAL);canvas.setColorFill(TEAL);canvas.setLineWidth(1.5f);
        for(int i=0;i<points.size();i++){
            var p=points.get(i);float x=left+(instant(p.path("observedAt").asText()).toEpochMilli()-start)/(float)(end-start)*(right-left);
            float y=bottom+(float)((p.path("value").asDouble()-low)/(high-low))*(upper-bottom);
            if(i==0)canvas.moveTo(x,y);else canvas.lineTo(x,y);
        }canvas.stroke();
        text(left,bottom-6,120,15,day(points.getFirst().path("observedAt").asText()),9,Font.NORMAL,GRAY);
        text(right-100,bottom-6,100,15,day(points.getLast().path("observedAt").asText()),9,Font.NORMAL,GRAY);
    }

    private void band(float top,String label)throws DocumentException{text(LEFT,top,WIDTH,22,label,11,Font.BOLD,TEAL);}
    private void row(float top,float height,float[] weights,String[] values,boolean header)throws DocumentException{
        float sum=0;for(float w:weights)sum+=w;float x=LEFT;
        for(int i=0;i<weights.length;i++){float width=WIDTH*weights[i]/sum;background(x,top,width,height,header);text(x+5,top-4,width-10,height-8,values[i],BODY,header?Font.BOLD:Font.NORMAL,header?Color.WHITE:INK);x+=width;}
    }
    private void background(float x,float top,float width,float height,boolean header){
        canvas.setColorFill(header?TEAL:Color.WHITE);canvas.rectangle(x,top-height,width,height);canvas.fill();
        canvas.setColorStroke(BORDER);canvas.setLineWidth(.5f);canvas.rectangle(x,top-height,width,height);canvas.stroke();
    }
    private void text(float x,float top,float width,float height,String raw,float size,int style,Color color)throws DocumentException{
        String original=CkdPdfLayout.clean(Objects.toString(raw,"")).replaceAll("\\s+"," ").trim();
        if(original.isBlank())return;
        String candidate=shortText(original,1600);
        if(!fits(candidate,width,height,size,style,color)){
            int low=0,high=candidate.length();
            while(low<high){int mid=(low+high+1)/2;String trial=safePrefix(candidate,mid).stripTrailing()+"...";
                if(fits(trial,width,height,size,style,color))low=mid;else high=mid-1;}
            candidate=safePrefix(candidate,low).stripTrailing()+"...";
        }
        if(!fits(candidate,width,height,size,style,color))throw new IllegalStateException("A summary text region cannot hold its minimum font.");
        var column=new ColumnText(canvas);column.setSimpleColumn(x,top-height,x+width,top);column.setLeading(size*1.24f);
        column.addText(CkdPdfLayout.phrase(candidate,size,style,color));
        if(ColumnText.hasMoreText(column.go()))throw new IllegalStateException("Four-page summary text exceeds its allocated region.");
    }
    private static boolean fits(String text,float width,float height,float size,int style,Color color)throws DocumentException{
        var column=new ColumnText(null);column.setSimpleColumn(0,0,width,height);column.setLeading(size*1.24f);
        column.addText(CkdPdfLayout.phrase(text,size,style,color));return !ColumnText.hasMoreText(column.go(true));
    }
    private static JsonNode tree(Object value){return value==null?NullNode.getInstance():JSON.valueToTree(normalize(value));}
    private static Object normalize(Object value){
        if(value instanceof JsonNode)return value;
        if(value instanceof java.sql.Timestamp at)return at.toInstant().toString();
        if(value instanceof java.sql.Date day)return day.toString();
        if(value instanceof Instant at)return at.toString();
        if(value instanceof OffsetDateTime at)return at.toString();
        if(value instanceof Map<?,?> map){var normalized=new LinkedHashMap<String,Object>();map.forEach((k,v)->normalized.put(String.valueOf(k),normalize(v)));return normalized;}
        if(value instanceof Iterable<?> rows){var normalized=new ArrayList<Object>();rows.forEach(row->normalized.add(normalize(row)));return normalized;}
        return value;
    }
    private static JsonNode parse(String value){try{return JSON.readTree(value);}catch(Exception ignored){return MissingNode.getInstance();}}
    private static String value(Object value){return value==null?"Not recorded":value instanceof java.sql.Timestamp at?at.toInstant().toString():value.toString();}
    private static String val(JsonNode value,String missing){return value.asText(missing).isBlank()?missing:value.asText(missing);}
    private static String measurement(String key,JsonNode value){
        if(!value.isNumber())return "Not recorded";
        int digits=switch(key){
            case "anemia","hemoglobin","hyperkalemia","potassium" -> 1;
            case "renalTrajectory","creatinine" -> 2;
            default -> -1;
        };
        return digits<0?number(value):value.decimalValue().setScale(digits,java.math.RoundingMode.HALF_UP).toPlainString();
    }
    private static String number(JsonNode value){return value.isNumber()?value.decimalValue().setScale(3,java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString():"Not recorded";}
    private static String number(Double value){return value==null||!Double.isFinite(value)?"Not recorded":java.math.BigDecimal.valueOf(value).setScale(3,java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();}
    private static String score(Object value){return ResearchScorePresentation.formatPercent(tree(value));}
    private static String briefReference(String value){
        String lower=value.toLowerCase(Locale.ROOT);
        if(lower.contains("kdigo")&&lower.contains("anemia"))return "KDIGO - anemia in CKD";
        if(lower.contains("kdigo")&&lower.contains("aki"))return "KDIGO - acute kidney injury";
        if(lower.contains("kdigo")&&lower.contains("ckd"))return "KDIGO - CKD guideline";
        try{var uri=java.net.URI.create(value);String path=Objects.toString(uri.getPath(),"");
            String name=path.substring(path.lastIndexOf('/')+1).replaceAll("(?i)\\.pdf$","").replace('_',' ').replace('-',' ');
            return shortText(Objects.toString(uri.getHost(),"Recorded reference")+(name.isBlank()?"":" - "+name),90);
        }catch(IllegalArgumentException ignored){return shortText(value,90);}
    }
    private static String risk(JsonNode value){return value.isNumber()?String.format(Locale.ROOT,"%.2f%%",value.asDouble()*100):"not estimated";}
    private static String readable(String value){return value.replace('_',' ').toLowerCase(Locale.ROOT);}
    private static Instant instant(String value){try{return Instant.parse(value);}catch(Exception ignored){return null;}}
    private static String date(String value){var at=instant(value);return at==null?"Date unverified":DateTimeFormatter.ofPattern("dd MMM uuuu HH:mm 'SLST'",Locale.ROOT).withZone(ZoneId.of("Asia/Colombo")).format(at);}
    private static String day(String value){var at=instant(value);return at==null?"Unverified":DateTimeFormatter.ofPattern("dd MMM uuuu",Locale.ROOT).withZone(ZoneId.of("Asia/Colombo")).format(at);}
    private static String safePrefix(String text,int length){int end=Math.min(length,text.length());if(end>0&&Character.isHighSurrogate(text.charAt(end-1)))end--;return text.substring(0,end);}
    private static String shortText(String value,int maximum){return value.length()<=maximum?value:safePrefix(value,Math.max(0,maximum-3))+"...";}
    private static String title(String key){return switch(key){case "anemia"->"Hemoglobin";case "hyperkalemia"->"Potassium";case "dialysisAdequacy"->"Dialysis adequacy";case "renalTrajectory"->"Renal function";case "renalDeterioration"->"Acute creatinine review";case "kidneyFailureStatus"->"Kidney / dialysis status";default->"Cardiovascular";};}
    private static String metric(String key){return switch(key){case "hemoglobin"->"Hemoglobin";case "potassium"->"Potassium";case "creatinine"->"Creatinine";case "egfr"->"eGFR";case "acr"->"Urine ACR";case "urea"->"Urea";case "bun"->"BUN";case "urr"->"Measured URR";case "albumin"->"Albumin";case "systolic"->"Systolic BP";case "diastolic"->"Diastolic BP";case "hba1c"->"HbA1c";case "bmi"->"BMI";default->"Glucose";};}
}
