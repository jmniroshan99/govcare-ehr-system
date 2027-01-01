package lk.gov.health.govcare.ai;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.lowagie.text.*;
import com.lowagie.text.pdf.*;
import lk.gov.health.govcare.ai.predictive.CkdProgressionForecastService;
import lk.gov.health.govcare.common.ApiException;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;

/** Bounded clinical summary. The separate source envelope stays in the EHR. */
final class CkdConcisePdfReport {
    private static final Color INK=CkdPdfLayout.NAVY, TEAL=CkdPdfLayout.TEAL, GRAY=CkdPdfLayout.MUTED;
    private static final Color LIGHT=new Color(241,247,247), BORDER=CkdPdfLayout.BORDER, ALERT=new Color(164,31,42);
    private static final float LEFT=38, WIDTH=PageSize.A4.getWidth()-76;
    private static final List<String> MODULES=List.of("anemia","hyperkalemia","dialysisAdequacy","renalTrajectory","renalDeterioration","kidneyFailureStatus","cardiovascularMonitoring");
    private static final List<String> METRICS=List.of("egfr","creatinine","potassium","hemoglobin","acr","albumin","urea","bun","sodium","calcium","systolic","diastolic","hba1c","urr");
    private static final Color GREEN=new Color(0,117,94), MINT=new Color(230,246,240), ROSE=new Color(255,242,236);
    private static final ZoneId LOCAL=ZoneId.of("Asia/Colombo");
    record Rendered(byte[] bytes, JsonNode source) {}
    private final String reportId, assessmentId, generated;
    private static final ObjectMapper JSON=new ObjectMapper().findAndRegisterModules()
        .setSerializationInclusion(JsonInclude.Include.ALWAYS).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final Map<String,Object> assessment;
    private final List<Map<String,Object>> inputs,recommendations;

    private final JsonNode snapshot,outlook;
    private final ObjectNode source;
    private PdfContentByte canvas;

    private CkdConcisePdfReport(Map<String,Object> assessment,List<Map<String,Object>> inputs,List<Map<String,Object>> factors,
            List<Map<String,Object>> recommendations,UUID id,PredictiveIntelligenceService.Overview predictive,
            Map<Integer,CkdProgressionForecastService.Forecast> forecasts,List<SriLankanRenalIntelligenceService.PredictionView> renal,
            SriLankanRenalIntelligenceService.Overview renalOverview,JsonNode snapshot,JsonNode outlook){
        assessmentId=id.toString();
        reportId=Objects.toString(assessment.get("report_uuid"),"Not assigned");
        generated=date(value(assessment.get("generated_at")));
        this.assessment=assessment;this.inputs=inputs;this.recommendations=recommendations;

        this.snapshot=snapshot==null?MissingNode.getInstance():snapshot;this.outlook=outlook==null?MissingNode.getInstance():outlook;
        source=JSON.createObjectNode().put("schema","GOVCARE_CKD_REPORT_SOURCE_1").put("assessmentId",id.toString());
        source.set("assessment",tree(assessment));source.set("inputs",tree(inputs));source.set("factors",tree(factors));
        source.set("recommendations",tree(recommendations));source.set("clinicalSnapshot",snapshot==null?NullNode.getInstance():snapshot.deepCopy());
        source.set("outlookSnapshot",outlook==null?NullNode.getInstance():outlook.deepCopy());
        source.set("renalPredictions",tree(renal));source.set("forecasts",tree(forecasts));
        source.set("predictive",tree(predictive));source.set("renalOverview",tree(renalOverview));
    }

    static Rendered render(Map<String,Object> assessment,List<Map<String,Object>> inputs,List<Map<String,Object>> factors,
            List<Map<String,Object>> recommendations,UUID id,PredictiveIntelligenceService.Overview predictive,
            Map<Integer,CkdProgressionForecastService.Forecast> forecasts,List<SriLankanRenalIntelligenceService.PredictionView> renal,
            SriLankanRenalIntelligenceService.Overview renalOverview,JsonNode snapshot,JsonNode outlook){
        try{
            var report=new CkdConcisePdfReport(assessment,inputs,factors,recommendations,id,predictive,forecasts,renal,renalOverview,snapshot,outlook);
            var bytes=new ByteArrayOutputStream();var document=new Document(PageSize.A4,38,38,48,64);
            var writer=PdfWriter.getInstance(document,bytes);document.open();report.canvas=writer.getDirectContent();
            report.header(1,"CHRONIC KIDNEY DISEASE - CLINICAL ASSESSMENT");
            report.summary();
            document.newPage();report.canvas=writer.getDirectContent();
            report.header(2,"PREDICTIVE INTELLIGENCE AND CLINICAL REVIEW");
            report.intelligence();
            document.close();byte[] result=bytes.toByteArray();
            var reader=new PdfReader(result);
            try{if(reader.getNumberOfPages()!=2)throw new IllegalStateException("The CKD report must contain exactly two summary pages.");}
            finally{reader.close();}
            return new Rendered(result, report.source);
        }catch(ApiException e){throw e;}
        catch(Exception e){throw new IllegalStateException("Unable to generate two-page CKD summary",e);}
    }


    private void header(int page,String title)throws DocumentException{
        try(var stream=CkdConcisePdfReport.class.getResourceAsStream("/ckd-report-logo.png")){
            if(stream!=null){
                Image logo=Image.getInstance(stream.readAllBytes());
                logo.scaleToFit(43,47);
                logo.setAbsolutePosition(LEFT,758);
                canvas.addImage(logo);
            }
        }catch(java.io.IOException e){throw new DocumentException(e);}
        label(90,808,144,"GovCare EHR",11,true,GREEN);
        label(236,806,320,"Generated "+generated+"  /  Page "+page+" of 2",9,true,GRAY);
        label(90,785,468,title,14,true,INK);
        fill(LEFT,755,WIDTH,2,GREEN);
        fill(LEFT,59,WIDTH,1,BORDER);
        label(LEFT,53,309,"CONFIDENTIAL   /   For authorised clinical review",9,true,TEAL);
        label(351,53,207,"Patient "+value(assessment.get("patient_no")),9,false,GRAY);
    }

    private void label(float x,float top,float width,String s,float size,boolean bold,Color color)throws DocumentException{
        text(x,top,width,size*1.32f,s,size,bold?Font.BOLD:Font.NORMAL,color);
    }
    private void fill(float x,float y,float w,float h,Color c){
        canvas.setColorFill(c);canvas.rectangle(x,y-h,w,h);canvas.fill();
    }
    private void heading(float y,String name,String hint)throws DocumentException{
        fill(LEFT,y-2,3,12,GREEN);
        label(LEFT+10,y,262,name,11,true,TEAL);
        label(LEFT+274,y-1,WIDTH-274,hint,9,false,GRAY);
    }
    private String age(){
        try{
            var birth=LocalDate.parse(value(assessment.get("date_of_birth")));
            var at=instant(value(assessment.get("created_at")));
            if(at!=null&&!birth.isAfter(at.atZone(LOCAL).toLocalDate()))
                return Period.between(birth,at.atZone(LOCAL).toLocalDate()).getYears()+" y";
        }catch(DateTimeException ignored){}
        return "Age unavailable";
    }
    private void summary()throws DocumentException{
        fill(LEFT,745,WIDTH,83,LIGHT);
        text(47,740,240,29,value(assessment.get("full_name")),11,Font.BOLD,INK);
        label(47,710,238,age()+"  /  "+value(assessment.get("gender"))+"  /  "+value(assessment.get("patient_no")),9,false,INK);
        label(47,695,238,"Assessed "+date(value(assessment.get("created_at"))),9,false,GRAY);
        text(298,740,248,27,value(assessment.get("hospital_name")),10,Font.BOLD,TEAL);
        String clinic=first(source.path("assessment"),"clinic_name");
        label(298,712,248,clinic.isBlank()?"Department  "+value(assessment.get("department_name")):
                "Clinic  "+clinic+" / "+value(assessment.get("clinic_token")),9,false,INK);
        label(298,697,248,"Assessed by  "+value(assessment.get("clinician_name")),9,false,INK);
        label(47,678,500,"Report  "+reportId+"    /    Reviewer  "+reviewer(),9,false,GRAY);

        coding();
        List<String> warnings=alerts();
        float y=612;
        var parts=new ArrayList<String>();
        for(String warning:warnings){
            String alert=CkdPdfLayout.clean(warning).replaceAll("\\s+"," ").trim();
            while(!fits(alert,495,12,9,Font.BOLD,ALERT)){
                int split=alert.lastIndexOf(' ',Math.min(alert.length()-1,115));
                while(split>0&&!fits(alert.substring(0,split),495,12,9,Font.BOLD,ALERT))split=alert.lastIndexOf(' ',split-1);
                if(split<1 || parts.size()>=8)throw excessiveAlerts();
                parts.add(alert.substring(0,split));
                alert=alert.substring(split+1);
            }
            if(parts.isEmpty()||!fits(parts.getLast()+"   /   "+alert,495,12,9,Font.BOLD,ALERT))
                parts.add(alert);
            else parts.set(parts.size()-1,parts.getLast()+"   /   "+alert);
        }
        if(parts.isEmpty())parts.add("No saved alerts available. Check the source record before interpretation.");
        float height=26+13*parts.size();
        if(height>130)throw excessiveAlerts();
        Color accent=warnings.isEmpty()?TEAL:ALERT;
        fill(LEFT,y,WIDTH,height,warnings.isEmpty()?MINT:ROSE);fill(LEFT,y,3,height,accent);
        label(48,y-4,492,"Clinical alerts   /   Saved findings",9,true,accent);
        for(int i=0;i<parts.size();i++){
            if(!fits(parts.get(i),495,12,9,Font.BOLD,accent))
                throw excessiveAlerts();
            label(48,y-19-i*13,495,parts.get(i),9,true,accent);
        }
        y-=height+10;
        for(int i=0;i<4;i++)card(LEFT+i*131,y,List.of("egfr","creatinine","potassium","stage").get(i));
        y-=88;
        heading(y,"Measurements and trends","Only comparable, verified results show change.");
        y-=21;
        var keys=new ArrayList<String>();
        for(String k:METRICS)if(latest(k).path("value").isNumber()||List.of("egfr","potassium","creatinine","hemoglobin","acr").contains(k))keys.add(k);
        float[] widths={108,62,63,88,55,143};
        table(y,20,widths,new String[]{"Investigation","Current","Previous","Unit","Trend","Status"},-1);
        y-=20;
        int capacity=(int)((y-245)/14);
        if(keys.size()>capacity){
            keys.sort(Comparator.comparingInt(k->!latest(k).path("value").isNumber()?3:
                List.of("egfr","creatinine","potassium","hemoglobin").contains(k)?0:latest(k).hasNonNull("interpretation")?1:2));
            keys=new ArrayList<>(keys.subList(0,capacity));
        }
        float rowHeight=Math.min(24,(y-245)/keys.size());
        for(int i=0;i<keys.size();i++){
            String key=keys.get(i);
            JsonNode row=latest(key),prior=previous(key,row);
            String unit=row.path("unit").asText("");
            String status=quality(row);
            String interval=first(row,"referenceRange","referenceInterval");
            if(!interval.isBlank())status+=" / "+interval;
            table(y,rowHeight,widths,new String[]{metric(key),reading(key,row),reading(key,prior),
                unit.isBlank()?"-":unit,change(row,prior),status},i);
            y-=rowHeight;
        }
        label(LEFT,y-4,WIDTH,"-  No result or comparable prior value. Review dates, reference intervals and all alerts in the EHR.",9,false,GRAY);
        float chartY=y-26;
        chart(LEFT,chartY,selectSeries("egfr","creatinine"));
        chart(LEFT+264,chartY,selectSeries("potassium","hemoglobin"));
        String basis=first(source.path("assessment"),"coding_basis");
        text(LEFT,105,WIDTH,40,(basis.isBlank()?"":"Coding basis / "+basis.replaceFirst("[. ]+$","")+".   ")+"A single eGFR does not establish chronicity. See the authorised EHR for complete source details and additional findings.",9,Font.NORMAL,GRAY);
    }
    private void coding()throws DocumentException{
        var saved=source.path("assessment");
        String code=first(saved,"suggested_icd_code");
        String system=switch(first(saved,"suggested_icd_system")){
            case "http://hl7.org/fhir/sid/icd-10-cm" -> "ICD-10-CM";
            case "http://hl7.org/fhir/sid/icd-10" -> "ICD-10";
            case "" -> "ICD";
            default -> first(saved,"suggested_icd_system");
        };
        String stage=first(saved,"suggested_ckd_stage"),category=first(saved,"suggested_ckd_g_category");
        String classification=String.join("  /  ",java.util.stream.Stream.of(stage,category).filter(v->!v.isBlank()).toList());
        String band=first(saved,"risk_category"),status=first(saved,"coding_status");
        fill(LEFT,656,WIDTH,38,MINT);
        label(47,653,185,code.isBlank()?"ICD code unavailable":"Suggested "+system+"  "+code,9,true,TEAL);
        label(239,653,118,classification.isBlank()?"Stage unavailable":classification,9,true,TEAL);
        label(359,653,190,"Review band  "+(band.isBlank()?"Not recorded":readable(band)),9,true,
            band.matches("URGENT_REVIEW|CRITICAL|HIGH")?ALERT:TEAL);
        label(47,636,278,code.isBlank()?"No code inferred during export":val(saved.path("suggested_icd_display"),"Description unavailable"),9,false,INK);
        label(327,636,222,code.isBlank()?"Check coding in EHR":status.equals("AI_ASSISTED_SUGGESTION")?
            "AI suggestion / clinician confirmation required":status.isBlank()?"Coding status not recorded":readable(status),9,false,GRAY);
    }
    private static String first(JsonNode n,String...fields){
        for(String key:fields)if(!n.path(key).asText("").isBlank())return n.path(key).asText("").trim();
        return "";
    }
    private static ApiException excessiveAlerts(){
        return ApiException.unprocessable("Saved alerts exceed two pages. Export stopped to prevent omissions. Review the full record in the EHR.");
    }
    private List<String> alerts(){
        var urgent=new LinkedHashSet<String>();var others=new LinkedHashSet<String>();
        for(String k:MODULES){
            var signal=clinical(k).path("clinicalSignal");
            String severity=first(signal,"severity","level").toUpperCase(Locale.ROOT);
            String priority=first(signal,"reviewPriority").toUpperCase(Locale.ROOT);
            String message=val(signal.path("label"),title(k)+" requires review");
            if(priority.equals("PROMPT_VERIFICATION_AND_REVIEW"))message+=" / Prompt source verification and review";
            if(first(signal,"currentRelevance").startsWith("HISTORICAL"))message+=" (historical)";
            if(priority.matches(".*(PROMPT|URGENT|CRITICAL|IMMEDIATE).*")||severity.matches("SEVERE|CRITICAL|URGENT"))
                urgent.add(message);
            else if(signal.path("abnormal").asBoolean())others.add(message);
        }
        var potassium=latest("potassium");
        for(var input:inputs){
            if(!"SerumElectrolytesPotassium".equals(input.get("feature_key"))||!potassium.path("value").isNumber()
                ||!(input.get("value_numeric") instanceof Number n)||first(potassium,"unit").isBlank()
                ||!first(potassium,"unit").equals(input.get("unit")))continue;
            if(potassium.path("value").decimalValue().compareTo(new java.math.BigDecimal(n.toString()))!=0)
                urgent.add("Potassium differs / screening input "+number(tree(n))+" "+input.get("unit")+
                    " / recorded result "+number(potassium.path("value"))+" "+input.get("unit")+". Verify dates and sources.");
        }
        for(var alert:snapshot.path("alerts")){
            String message=alert.isTextual()?alert.asText():first(alert,"message","label","title");
            if(message.isBlank())continue;
            if(alert.path("critical").asBoolean()||message.toUpperCase(Locale.ROOT).contains("CRITICAL")||
                (first(alert,"severity")+" "+first(alert,"priority")).toUpperCase(Locale.ROOT).matches(".*(CRITICAL|URGENT|HIGH|SEVERE|IMMEDIATE).*"))urgent.add(message);
            else others.add(message);
        }
        for(var flag:snapshot.path("dataQuality").path("flags"))if(flag.isTextual())others.add(readable(flag.asText()));
        others.removeAll(urgent);
        int count=Math.min(others.size(),Math.max(0,3-urgent.size()));
        var result=new ArrayList<>(urgent);
        result.addAll(others.stream().limit(count).toList());
        if(count<others.size())result.add("+"+(others.size()-count)+" more in EHR");
        return result;
    }
    private String reading(String key,JsonNode r){return r.path("value").isNumber()?measurement(key,r.path("value")):"-";}
    private static boolean verified(JsonNode r){
        return r.path("value").isNumber()&&r.path("sourceVerified").asBoolean()&&!r.path("unit").asText("").isBlank()
            &&instant(r.path("observedAt").asText(""))!=null&&r.path("included").asBoolean(true)&&r.path("available").asBoolean(true);
    }
    private static String quality(JsonNode r){
        if(!r.path("value").isNumber())return "Not recorded";
        if(instant(r.path("observedAt").asText(""))==null)return "Date unverified";
        if("STALE".equals(first(r,"state")))return verified(r)?"Stale / verified source":"Stale / verify source";
        if(!verified(r))return "Source review";
        return val(r.path("interpretation"),"Verified");
    }
    private static String change(JsonNode n,JsonNode p){
        if(!p.path("value").isNumber())return "-";
        int sign=n.path("value").decimalValue().compareTo(p.path("value").decimalValue());
        return sign>0?"Up":sign<0?"Down":"Stable";
    }
    private void card(float x,float y,String key)throws DocumentException{
        boolean stage=key.equals("stage");
        var row=stage?MissingNode.getInstance():latest(key);
        if(key.equals("egfr"))row=chartSource(key);
        var prior=previous(key,row);
        fill(x,y,126,78,MINT);
        label(x+7,y-5,113,stage?"CKD assessment":metric(key),9,true,TEAL);
        String status=first(source.path("assessment"),"suggested_ckd_g_category","suggested_ckd_stage");
        boolean classified=!status.isBlank();
        if(!classified)status=readable(value(assessment.get("review_status")));
        String current=stage?status:reading(key,row);
        label(x+7,y-18,113,current,current.length()>9?10:14,true,INK);
        label(x+7,y-37,113,stage?(classified?"Saved suggestion":"Review status"):row.path("unit").asText("Unit unavailable"),9,false,INK);
        label(x+7,y-50,113,day(stage?value(assessment.get("created_at")):row.path("observedAt").asText("")),9,false,GRAY);
        label(x+7,y-63,113,stage?(classified?readable(value(assessment.get("review_status"))):"No saved stage"):
            verified(row)?prior.isMissingNode()?"No verified prior":"Prior "+reading(key,prior)+" / "+change(row,prior):quality(row),9,false,TEAL);
    }
    private void table(float top,float height,float[] widths,String[] cells,int index)throws DocumentException{
        float x=LEFT;
        fill(x,top,WIDTH,height,index<0?TEAL:index%2==0?LIGHT:Color.WHITE);
        for(int i=0;i<cells.length;i++){
            float h=Math.max(12,height-3);
            text(x+5,top-(height>=19?3:1),widths[i]-9,height==29&&(i==1||i==2)?12:h,cells[i],9,i==0||index<0?Font.BOLD:Font.NORMAL,index<0?Color.WHITE:INK);
            x+=widths[i];
        }
    }
    private List<JsonNode> comparable(String k,JsonNode current){
        if(!verified(current))return List.of();
        var values=new TreeMap<Instant,JsonNode>();
        var conflicts=new HashSet<Instant>();
        var at=instant(current.path("observedAt").asText());
        for(var p:points(k)){
            if(!verified(p)||!p.path("unit").equals(current.path("unit"))||
                !p.path("sampleContext").asText("").equals(current.path("sampleContext").asText("")))continue;
            var time=instant(p.path("observedAt").asText());
            if(!time.isBefore(at))continue;
            var prior=values.put(time,p);
            if(prior!=null&&prior.path("value").decimalValue().compareTo(p.path("value").decimalValue())!=0)conflicts.add(time);
        }
        conflicts.forEach(values::remove);values.put(at,current);
        var series=new ArrayList<>(values.values());
        return series.subList(Math.max(0,series.size()-8),series.size());
    }
    private JsonNode previous(String k,JsonNode current){
        var series=comparable(k,current);
        return series.size()<2?MissingNode.getInstance():series.get(series.size()-2);
    }
    private JsonNode chartSource(String key){
        var current=latest(key);
        return verified(current)?current:points(key).stream().filter(CkdConcisePdfReport::verified)
            .reduce((a,b)->b).orElse(MissingNode.getInstance());
    }
    private String selectSeries(String primary,String secondary){
        return comparable(primary,chartSource(primary)).size()<2&&comparable(secondary,chartSource(secondary)).size()>=2?secondary:primary;
    }
    private void chart(float x,float y,String key)throws DocumentException{
        var latest=chartSource(key);
        var series=comparable(key,latest);
        float height=y-117;
        fill(x,y,255,height,LIGHT);
        label(x+9,y-5,238,metric(key)+"   /   "+latest.path("unit").asText("Unit unavailable"),9,true,TEAL);
        if(series.size()<2){
            text(x+10,y-36,231,46,"Trend not established. At least two verified results with comparable dates, units and sample context are required.",9,Font.NORMAL,GRAY);
            return;
        }
        double low=series.stream().mapToDouble(p->p.path("value").asDouble()).min().orElseThrow();
        double high=series.stream().mapToDouble(p->p.path("value").asDouble()).max().orElseThrow();
        double span=Math.max(.01,high-low);
        long start=instant(series.getFirst().path("observedAt").asText()).toEpochMilli();
        long end=instant(series.getLast().path("observedAt").asText()).toEpochMilli();
        float left=x+52,right=x+242,bottom=147,upper=y-31;
        canvas.setLineWidth(.6f);canvas.setColorStroke(BORDER);
        for(int i=0;i<3;i++){
            float pos=bottom+(upper-bottom)*i/2;
            canvas.moveTo(left,pos);canvas.lineTo(right,pos);canvas.stroke();
            if(high!=low||i==1)label(x+6,pos+6,43,number(low+i*(high-low)/2),9,false,GRAY);
        }
        float px=0,py=0;
        canvas.setColorStroke(GREEN);canvas.setColorFill(GREEN);canvas.setLineWidth(1.6f);
        for(var p:series){
            float xx=left+(instant(p.path("observedAt").asText()).toEpochMilli()-start)/(float)Math.max(1,end-start)*(right-left);
            float yy=bottom+(upper-bottom)*(high==low?.5f:(float)((p.path("value").asDouble()-low)/span));
            if(px!=0){canvas.moveTo(px,py);canvas.lineTo(xx,yy);canvas.stroke();}
            canvas.circle(xx,yy,2.5f);canvas.fill();px=xx;py=yy;
        }
        label(x+10,137,113,day(series.getFirst().path("observedAt").asText()),9,false,GRAY);
        label(x+164,137,88,day(series.getLast().path("observedAt").asText()),9,false,GRAY);
    }

    private static final List<String> MODELS=List.of("hyperkalemia","anemia","dialysisAdequacy");
    private JsonNode linked(String key, JsonNode prediction){
        String id=prediction.path("sourcePredictionId").asText("");
        if(id.isBlank())return MissingNode.getInstance();
        for(var candidate:snapshot.path("predictions"))if(id.equals(candidate.path("id").asText()))return candidate;
        for(var candidate:source.path("renalPredictions"))if(id.equals(candidate.path("id").asText()))return candidate;
        return MissingNode.getInstance();
    }
    private boolean eligible(JsonNode p){
        return !first(p,"sourcePredictionId").isBlank()&&p.path("ready").asBoolean()
            &&"CURRENT_VERIFIED_INPUTS".equals(first(p,"validity"))
            &&!first(p,"status").matches("ERROR|MODEL_UNAVAILABLE|OUTSIDE_ELIGIBLE_POPULATION|BLOCKED_BY_SAFETY_GATE|MISSING_REQUIRED_INFORMATION");
    }
    private void intelligence()throws DocumentException{
        heading(745,"Saved predictions","Research use  /  Clinician review required");
        float[] widths={111,110,96,112,90};
        table(724,21,widths,new String[]{"Assessment","Saved output","Timeframe","Model / status","Review"},-1);
        String review=readable(value(assessment.get("review_status")));
        boolean hasScore=assessment.get("probability") instanceof Number;
        table(703,29,widths,new String[]{"CKD screening",hasScore?score(assessment.get("probability"))+" score":"Not saved",
            "At assessment",value(assessment.get("model_version")),review},0);
        label(154,687,100,hasScore?"Saved inputs":"Unavailable",9,false,GRAY);
        label(264,687,90,day(value(assessment.get("created_at"))),9,false,GRAY);
        for(int i=0;i<MODELS.size();i++){
            String key=MODELS.get(i);
            boolean potassium=i==0;
            var p=prediction(key);
            var saved=linked(key,p);
            var out=saved.path("outputs");
            var v=p.path(potassium?"researchScore":"value");
            boolean usable=eligible(p)&&v.isNumber()&&(potassium||!first(p,"unit").isBlank());
            String result=usable?(potassium?ResearchScorePresentation.formatPercent(v)+" score":number(v)+" "+first(p,"unit")):
                p.hasNonNull("sourcePredictionId")?"Withheld":"Not saved";
            String version=val(out.path("model_version"),val(p.path("model").path("modelVersion"),"-"));
            String validity=val(p.path("clinicalValidation"),val(out.path("clinical_validation"),"Unknown"));
            String validation=validity.equals("CLINICALLY_VALIDATED")?"Validated":validity.equals("Unknown")?"Unverified":"Research";
            String status=val(module(key).path("moduleReviewState"),val(saved.path("review_state"),"Not reviewed"));
            String ready=usable?(p.path("ready").asBoolean()?"Inputs ready":"Check inputs"):
                p.hasNonNull("sourcePredictionId")?"Check inputs":"MISSING_REQUIRED_INFORMATION".equals(first(p,"status"))?"Check inputs":"Unavailable";
            float top=674-i*29;
            table(top,29,widths,new String[]{List.of("High potassium","Haemoglobin","URR").get(i),
                result,"14-62 days",version+" / "+validation,readable(status)},i+1);
            label(154,top-16,100,ready,9,false,GRAY);
            if(p.hasNonNull("sourcePredictionId"))label(264,top-16,90,instant(first(p,"originAt"))==null?"Origin unknown":day(first(p,"originAt")),9,false,GRAY);
        }
        String confidence=assessment.get("confidence") instanceof Number?" Selected-class score "+score(assessment.get("confidence"))+".":"";
        text(LEFT,582,WIDTH,41,"Scores are uncalibrated, not patient event probabilities."+confidence+
            " High potassium means pre-HD K ≥5.5 mmol/L at the immediate next observation only if recorded 14-62 days later. No later substitution. Hb and URR are continuous estimates.",9,Font.NORMAL,INK);
        relatedRisks();
        shap();
        followUp();
        reviews();
        fill(LEFT,122,WIDTH,1,BORDER);
        label(LEFT,120,WIDTH,"Report  "+reportId+"   /   Version "+value(assessment.get("version")),9,true,TEAL);
        label(LEFT,106,WIDTH,"Assessment  "+assessmentId+"   /   Saved EHR snapshot",9,false,INK);
        String ref=Objects.toString(assessment.get("fhir_document"),"Not linked");
        label(LEFT,92,WIDTH,"FHIR R4   "+ref,9,false,INK);
        label(LEFT,78,WIDTH,"Complete source, additional actions and full notes remain in the authorised EHR.",9,false,GRAY);
    }
    private void relatedRisks()throws DocumentException{
        heading(539,"Related risks","Saved findings and review status");
        Map<String,DiseaseProbabilitySnapshot.Entry> estimates=new HashMap<>();
        if(assessment.get("probability") instanceof Number score && assessment.get("model_version")!=null){
            var stored=DiseaseProbabilitySnapshot.fromStored(assessment.get("disease_probability_snapshot"),
                score.doubleValue(),value(assessment.get("model_version")));
            for(var entry:stored.entries())if(!entry.key().equals("ckd"))estimates.put(entry.key(),entry);
        }
        int n=0;
        for(String key:List.of("anemia","hyperkalemia","dialysisAdequacy","renalTrajectory","ckd_progression",
                "renalDeterioration","kidneyFailureStatus","cardiovascularMonitoring")){
            JsonNode c=clinical(key),signal=c.path("clinicalSignal");
            String finding=first(signal,"label");
            if(key.equals("kidneyFailureStatus")&&!first(c,"riskLevel").isBlank())finding=first(c,"riskLevel");
            if(finding.isBlank())finding=first(c,"resultTitle");
            if(finding.isBlank())finding=first(module(key),"resultTitle","interpretation");
            String outcome=switch(key){
                case "renalDeterioration" -> "aki";
                case "kidneyFailureStatus" -> "kfre";
                case "cardiovascularMonitoring" -> "cardiovascular";
                default -> key;
            };
            var estimate=estimates.get(outcome);
            if(estimate!=null && "AVAILABLE".equals(estimate.status()) && "VALIDATED".equals(estimate.validationStatus())
                &&estimate.probability()!=null&&Double.isFinite(estimate.probability())
                &&estimate.probability()>=0&&estimate.probability()<=1)
                finding=score(estimate.probability())+" / "+estimate.horizon()+" / "+estimate.modelVersion();
            if(finding.isBlank())finding=estimate==null?"Not assessed":"Estimate "+readable(estimate.status());
            String name=switch(key){
                case "anemia" -> "Anaemia";
                case "hyperkalemia" -> "Potassium";
                case "renalTrajectory" -> "Creatinine change";
                case "renalDeterioration" -> "Acute kidney injury";
                case "ckd_progression" -> "CKD progression";
                case "kidneyFailureStatus" -> "Kidney failure";
                default -> title(key);
            };
            String state=key.equals("ckd_progression")?"":first(review(key),"status");
            if(state.isBlank())state=first(module(key),"moduleReviewState");
            riskRow(n++,name,finding,key.equals("ckd_progression")?"Assessment only":
                key.equals("cardiovascularMonitoring")?"Monitoring only":state.isBlank()?"No review recorded":readable(state),
                signal.path("abnormal").asBoolean());
        }
        // These two monitoring cards have no independent prediction or clinician-decision record.
        var egfr=latest("egfr");
        String kidney=egfr.path("value").isNumber()?reading("egfr",egfr)+" "+first(egfr,"unit")+" / "+quality(egfr):"No recorded eGFR";
        riskRow(n++,"Kidney function", "eGFR / "+kidney,"Monitoring only",false);
        var pair=clinical("cardiovascularMonitoring").path("bloodPressurePair");
        boolean paired=pair.path("verified").asBoolean()&&!first(pair,"value").isBlank();
        String pressure=paired?first(pair,"value")+" / "+day(first(pair.path("systolic"),"observedAt")):
            "Paired reading unavailable / verify sources";
        boolean stale="STALE".equals(first(pair.path("systolic"),"state"))||"STALE".equals(first(pair.path("diastolic"),"state"));
        riskRow(n,"Blood pressure",pressure,!paired?"Check inputs":stale?"Historical pair":"Verified pair",false);
    }
    private void riskRow(int position,String name,String finding,String status,boolean flagged)throws DocumentException{
        float y=520-position*13;
        if(position%2==0)fill(LEFT,y,WIDTH,13,LIGHT);
        label(43,y-0.5f,116,name,9,true,TEAL);
        label(161,y-0.5f,277,finding,9,false,flagged?ALERT:INK);
        label(441,y-0.5f,111,status,9,false,GRAY);
    }
    private void shap()throws DocumentException{
        var p=prediction("hyperkalemia");
        var explanation=linked("hyperkalemia",p).path("outputs").path("explanation");
        if(!explanation.isObject())explanation=p.path("attribution");
        var rows=new ArrayList<JsonNode>();
        if(eligible(p)&&p.path("researchScore").isNumber()&&"SHAP".equals(first(explanation,"method"))&&
            first(explanation,"contribution_unit").toLowerCase(Locale.ROOT).contains("log odds")){
            for(var factor:explanation.path("top_factors"))
                if(factor.path("contribution").isNumber()&&!first(factor,"feature").isBlank())rows.add(factor);
        }
        rows.sort(Comparator.comparingDouble((JsonNode f)->Math.abs(f.path("contribution").asDouble())).reversed());
        heading(384,"Potassium score  /  SHAP",rows.isEmpty()?"Explanation unavailable":"Saved contributions in log odds");
        if(rows.isEmpty()){
            var reasons=new LinkedHashMap<String,List<String>>();
            for(String key:MODELS){
                var model=prediction(key);
                String reason=first(model,"reason");
                if(!eligible(model)&&!reason.isBlank())
                    reasons.computeIfAbsent(reason,k->new ArrayList<>()).add(key.equals("dialysisAdequacy")?"URR":title(key));
            }
            fill(LEFT,362,WIDTH,reasons.isEmpty()?54:127,LIGHT);
            text(LEFT+10,356,WIDTH-20,29,"SHAP unavailable. No eligible saved explanation with a verified contribution scale was found.",9,Font.NORMAL,GRAY);
            int row=0;
            for(var reason:reasons.entrySet()){
                String words=String.join(" and ",reason.getValue())+" / "+reason.getKey();
                text(LEFT+10,329-row++*30,WIDTH-20,27,words,9,Font.NORMAL,INK);
            }
            return;
        }
        double peak=Math.max(1e-12,Math.abs(rows.getFirst().path("contribution").asDouble()));
        label(LEFT,363,175,"Model feature",9,true,GRAY);
        label(211,363,123,"Input",9,true,GRAY);
        label(339,363,204,"Lower          0          Higher",9,true,GRAY);
        for(int i=0;i<Math.min(rows.size(),5);i++){
            var f=rows.get(i);
            double v=f.path("contribution").asDouble();
            float y=347-18*i;
            if(i%2==0)fill(LEFT,y,WIDTH,18,LIGHT);
            String key=first(f,"feature"),unit=first(f,"unit");
            if(unit.isBlank())unit=featureUnit(key);
            String input=f.path("imputed").asBoolean()?"Imputed":f.path("value").isNumber()?number(f.path("value"))+" "+unit:"Unavailable";
            label(42,y-2,164,featureLabel(key),9,false,INK);
            label(211,y-2,112,input,9,false,INK);
            float length=(float)(v/peak)*58;
            Color c=v<0?TEAL:new Color(150,69,16);
            fill(389+Math.min(length,0),y-5,Math.abs(length),8,c);
            fill(389,y-2,1,14,GRAY);
            label(454,y-2,100,String.format(Locale.ROOT,"%+.4f",v)+(v>0?" up":v<0?" down":" neutral"),9,true,c);
        }
        text(LEFT,254,WIDTH,25,"Positive values raise the model score. Negative values lower it. These are associations, not causes or treatment advice.",9,Font.NORMAL,GRAY);
    }
    private static String featureLabel(String key){
        String name=key.replace("potassium_pre","Pre-dialysis potassium").replace("potassium_post","Post-dialysis potassium")
            .replace("creatinine_pre","Pre-dialysis creatinine").replace("hb","Haemoglobin")
            .replace("_previous"," (prior)").replace('_',' ');
        return Character.toUpperCase(name.charAt(0))+name.substring(1);
    }
    private static String featureUnit(String key){
        if(key.endsWith("pct_change"))return "%";
        if(key.equals("days_since_previous"))return "days";
        String base=key.replaceFirst("_(previous|difference|mean3|sd3|min3|max3|slope_per_day)$","");
        String unit=switch(base){
            case "hb"->"g/dL";case "albumin"->"g/L";case "urr"->"%";
            case "potassium_pre","potassium_post","calcium","sodium"->"mmol/L";
            case "creatinine_pre","creatinine_post"->"µmol/L";
            default->"";
        };
        return key.endsWith("_slope_per_day")&&!unit.isBlank()?unit+"/day":unit;
    }
    private void followUp()throws DocumentException{
        heading(224,"Follow-up actions","Clinician review / unsigned summary");
        var actions=new LinkedHashSet<String>();
        JsonNode plan=outlook.path("review");
        for(var row:plan.path("milestones")){
            if(first(row,"title").isBlank())continue;
            actions.add(String.join("  /  ",java.util.stream.Stream.of(first(row,"priority"),first(row,"title"),
                first(row,"responsibleClinician","owner"),first(row,"dueDate","due_date"))
                .filter(s->!s.isBlank()).toList()));
        }
        for(var action:recommendations){
            String s=Objects.toString(action.get("recommendation_text"),"").trim();
            if(!s.isBlank())actions.add("Suggested - "+s);
        }
        if(actions.isEmpty())actions.add("No saved follow-up actions recorded.");
        int i=0;
        for(String action:actions.stream().limit(3).toList()){
            float y=203-i*26;
            label(LEFT,y,24,"0"+(++i),9,true,GREEN);
            text(LEFT+20,y,242,25,action,9,Font.NORMAL,INK);
        }

    }
    private JsonNode review(String k){return ClinicalPdfData.review(snapshot,moduleKey(k),clinical(k));}
    private String reviewer(){
        String doctor=first(source.path("assessment"),"assessment_reviewer");
        if(!doctor.isBlank())return doctor;
        for(String key:MODULES){
            String name=first(review(key),"reviewer_name","reviewerName","reviewed_by_name","clinician_name");
            if(!name.isBlank())return name;
        }
        return "Not recorded";
    }
    private void reviews()throws DocumentException{
        fill(307,206,250,81,LIGHT);
        String name=reviewer(),role="",next="";
        var notes=new ArrayList<String>();
        for(String key:MODULES){
            var r=review(key);
            String status=first(r,"status");
            String detail=String.join(" / ",java.util.stream.Stream.of(first(r,"modifiedInterpretation"),first(r,"reason"),first(r,"note")).filter(s->!s.isBlank()).distinct().toList());
            if(detail.isBlank()&&(status.isBlank()||status.contains("AWAITING")))continue;
            if(role.isBlank()&&name.equals(first(r,"reviewer_name","reviewerName","reviewed_by_name","clinician_name")))role=first(r,"designation","reviewer_role","reviewerRole");
            if(next.isBlank())next=first(r,"next_review_date","nextReviewDate");
            notes.add(title(key)+" / "+readable(status)+"   "+detail);
        }
        boolean doctorReview=assessment.get("reviewed_at")!=null;
        label(313,204,237,(doctorReview?"Doctor  ":"Reviewer  ")+name+(role.isBlank()?"":" / "+role),9,true,TEAL);
        if(doctorReview)label(313,190,237,"Reviewed "+date(value(assessment.get("reviewed_at"))),9,false,GRAY);
        var saved=source.path("assessment");
        if(!first(saved,"clinic_name").isBlank()){
            String plan=first(saved,"clinic_plan"),code=first(saved,"clinician_icd");
            String decision=first(saved,"clinic_decision");
            if(!decision.isBlank())notes.addFirst(decision+" / "+first(saved,"clinic_comments"));
            if(!plan.isBlank())notes.addFirst(plan);
            if(!code.isBlank())notes.addFirst("Final consultation ICD  "+code);
            String due=first(saved,"clinic_next","clinic_follow_date");
            if(!due.isBlank())notes.addFirst("Clinic review "+due);
        }
        if(!next.isBlank())notes.addFirst("Next review "+next);
        if(notes.isEmpty())notes.add("No module remarks recorded. See the EHR for the full record.");
        text(313,doctorReview?176:188,238,doctorReview?49:60,String.join("   |   ",notes),9,Font.NORMAL,INK);
    }
    private JsonNode clinical(String key){
        return key.equals("cardiovascularMonitoring")?module(key):module(key).path("clinicalAssessment");
    }
    private String moduleKey(String key){return key.equals("renalDeterioration")&&!snapshot.has(key)?"akiRisk":key.equals("kidneyFailureStatus")&&!snapshot.has(key)?"esrdRisk":key;}
    private JsonNode module(String key){return snapshot.path(moduleKey(key));}
    private JsonNode prediction(String key){
        var p=clinical(key).path("prediction");if(p.isObject())return p;
        // Older snapshots carry the same verified output directly on their module.
        var prior=module(key);
        if(prior.isObject()){
            if(!prior.hasNonNull("predictionId")||prior.has("clinicalAssessment"))return MissingNode.getInstance();
            var historical=JSON.createObjectNode().put("sourcePredictionId",first(prior,"predictionId"))
                .put("validity",first(prior,"predictionValidity")).put("ready","AVAILABLE".equals(first(prior,"status")))
                .put("unit",first(prior,"unit")).put("originAt",first(prior,"currentAt"));
            historical.set("researchScore",prior.path("researchRiskScore"));
            historical.set("value",prior.path("forecast"));
            historical.putObject("model").put("modelVersion",first(prior,"modelVersion"));
            return historical;
        }
        // A raw forecast without its eligibility snapshot cannot establish current applicability.
        if(!snapshot.isObject()){
            String model=switch(key){case "anemia"->"hb";case "dialysisAdequacy"->"urr";default->"hyperkalemia";};
            JsonNode last=null;
            for(var candidate:source.path("renalPredictions")){
                if(!model.equals(first(candidate,"model_key","modelKey")))continue;
                if(last==null||first(candidate,"created_at","createdAt").compareTo(first(last,"created_at","createdAt"))>0)last=candidate;
            }
            if(last!=null)return JSON.createObjectNode().put("sourcePredictionId",first(last,"id")).put("ready",false);
        }
        return MissingNode.getInstance();
    }
    private JsonNode latest(String key){
        var current=snapshot.path("clinicalFeatureData").path("current").path(key);
        if(current.isObject()&&!current.path("available").asBoolean(true))return MissingNode.getInstance();
        if(current.path("value").isNumber()){
            // The panel can omit verification metadata already present on the same dated timeline observation.
            if(!verified(current)&&current.path("included").asBoolean(true)){
                for(var point:snapshot.path("renalTimeline").path("series").path(key)){
                    if(verified(point)&&point.path("included").asBoolean()
                        &&point.path("observedAt").equals(current.path("observedAt"))
                        &&point.path("sampleContext").asText("SERUM").equals(current.path("sampleContext").asText("SERUM"))
                        &&point.path("unit").equals(current.path("unit"))
                        &&point.path("value").decimalValue().compareTo(current.path("value").decimalValue())==0)return point;
                }
            }
            return current;
        }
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
    private List<JsonNode> points(String key){
        var result=new LinkedHashSet<JsonNode>();
        for(var row:snapshot.path("renalTimeline").path("series").path(key))if(row.path("included").asBoolean()&&row.path("value").isNumber()&&instant(row.path("observedAt").asText(""))!=null)result.add(row);
        for(String module:MODULES)for(var row:clinical(module).path("explanation").path("evidence"))
            if(row.path("key").asText("").equals(key)&&row.path("value").isNumber()&&instant(row.path("observedAt").asText(""))!=null)result.add(row);
        var sorted=new ArrayList<JsonNode>(result);sorted.sort(Comparator.comparing(row->instant(row.path("observedAt").asText())));return sorted;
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
        if(ColumnText.hasMoreText(column.go()))throw new IllegalStateException("Two-page summary text exceeds its allocated region.");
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
    private static String readable(String value){return value.replace('_',' ').toLowerCase(Locale.ROOT);}
    private static Instant instant(String value){try{return Instant.parse(value);}catch(Exception ignored){return null;}}
    private static String date(String value){var at=instant(value);return at==null?"Date unverified":DateTimeFormatter.ofPattern("dd MMM uuuu HH:mm 'SLST'",Locale.ROOT).withZone(ZoneId.of("Asia/Colombo")).format(at);}
    private static String day(String value){var at=instant(value);return at==null?"Unverified":DateTimeFormatter.ofPattern("dd MMM uuuu",Locale.ROOT).withZone(ZoneId.of("Asia/Colombo")).format(at);}
    private static String safePrefix(String text,int length){int end=Math.min(length,text.length());if(end>0&&Character.isHighSurrogate(text.charAt(end-1)))end--;return text.substring(0,end);}
    private static String shortText(String value,int maximum){return value.length()<=maximum?value:safePrefix(value,Math.max(0,maximum-3))+"...";}
    private static String title(String key){return switch(key){case "anemia"->"Hemoglobin";case "hyperkalemia"->"Potassium";case "dialysisAdequacy"->"Dialysis adequacy";case "renalTrajectory"->"Renal function";case "renalDeterioration"->"Acute creatinine review";case "kidneyFailureStatus"->"Kidney / dialysis status";default->"Cardiovascular";};}
    private static String metric(String key){return switch(key){case "hemoglobin"->"Haemoglobin";case "potassium"->"Potassium";case "creatinine"->"Creatinine";case "egfr"->"eGFR";case "acr"->"Urine ACR";case "urea"->"Urea";case "bun"->"BUN";case "urr"->"Measured URR";case "albumin"->"Albumin";case "sodium"->"Sodium";case "calcium"->"Calcium";case "systolic"->"Systolic BP";case "diastolic"->"Diastolic BP";case "hba1c"->"HbA1c";case "bmi"->"BMI";case "glucose"->"Glucose";default->throw new IllegalArgumentException("Unknown laboratory metric");};}
}
