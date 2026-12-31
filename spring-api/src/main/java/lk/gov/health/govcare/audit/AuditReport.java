package lk.gov.health.govcare.audit;

import com.lowagie.text.*;
import com.lowagie.text.pdf.*;
import lk.gov.health.govcare.common.ApiException;
import lk.gov.health.govcare.security.GovCarePrincipal;
import org.springframework.http.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import java.util.zip.*;

public final class AuditReport {
    private static final DateTimeFormatter DISPLAY=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z");
    private static String format(Object value) {
        if(value instanceof Timestamp t) return DISPLAY.format(t.toInstant().atZone(MonitorQuery.ZONE));
        return Objects.toString(value,"").replaceAll("[\\p{Cntrl}]"," ");
    }
    static ResponseEntity<byte[]> create(GovCarePrincipal user,Map<String,String> filters,List<Map<String,Object>> records) throws IOException {
        return render(user,filters,records,null,null,false);
    }
    public static ResponseEntity<byte[]> mortuary(GovCarePrincipal user,Map<String,String> filters,List<Map<String,Object>> records,UUID id,String site)throws IOException{
        return render(user,filters,records,id,site,false);
    }
    public static ResponseEntity<byte[]> pharmacy(GovCarePrincipal user,Map<String,String> filters,List<Map<String,Object>> records,UUID id,String site)throws IOException{
        return render(user,filters,records,id,site,true);
    }
    private static ResponseEntity<byte[]> render(GovCarePrincipal user,Map<String,String> filters,List<Map<String,Object>> records,UUID id,String site,boolean pharmacy)throws IOException{
        String format=filters.getOrDefault("format","");
        var header=new ArrayList<String>();
        if(pharmacy){
            header.add("GovCare EHR | "+site+" | Pharmacy | "+id);
            header.add("Colombo dates. Stock is a current snapshot. Wait is measured to first review in minutes.");
        }else if(id!=null){
            header.add("GovCare EHR | "+site+" | Mortuary analytics | "+id);
            header.add("Reported cohort / date of death in Colombo. Storage capacity is a current facility snapshot. Hours are averages.");
        }else header.add("GovCare | "+filters.getOrDefault("view","events")+" | "+records.size()+" records");
        header.add("Generated "+DISPLAY.format(ZonedDateTime.now(MonitorQuery.ZONE))+" by "+user.fullName()+" ("+user.id()+")");
        header.add("Scope "+user.role()+" / "+(!pharmacy&&user.role().equals("super_admin")?"network":user.hospitalId()));
        header.add("Filters "+new TreeMap<>(filters));
        List<List<String>> rows=new ArrayList<>();
        header.forEach(h->rows.add(List.of(h)));
        List<String> columns=records.isEmpty()?List.of("No matching records"):new ArrayList<>(records.getFirst().keySet());
        rows.add(columns);
        for(var record:records) rows.add(columns.stream().map(c->format(record.get(c))).toList());
        var out=new ByteArrayOutputStream();
        String mime;
        switch(format) {
            case "csv" -> {
                mime="text/csv;charset=UTF-8";
                out.writeBytes("\uFEFF".getBytes(StandardCharsets.UTF_8));
                for(var row:rows) {
                    var line=new StringJoiner(",","","\r\n");
                    for(String s:row) line.add("\""+(s.stripLeading().matches("^[=+@-].*")?"'":"")+s.replace("\"","\"\"")+"\"");
                    out.writeBytes(line.toString().getBytes(StandardCharsets.UTF_8));
                }
            }
            case "xlsx" -> {
                mime="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
                workbook(out,rows);
            }
            case "pdf" -> {
                mime="application/pdf";
                var doc=new Document(PageSize.A4.rotate(),32,32,32,32);
                PdfWriter.getInstance(doc,out);
                doc.open();
                if(id!=null)try(var logo=AuditReport.class.getResourceAsStream("/ckd-report-logo.png")){
                    if(logo!=null){var image=Image.getInstance(logo.readAllBytes());image.scaleToFit(40,40);doc.add(image);}
                }
                for(String h:header) doc.add(new Paragraph(h,new Font(Font.HELVETICA,10)));
                if(id!=null){
                    var summary=new PdfPTable(new float[]{2,4,1});
                    summary.setHeaderRows(1);summary.setSpacingBefore(14);summary.setWidthPercentage(100);
                    for(String h:List.of("Category","Measure","Value"))summary.addCell(h);
                    for(var row:records)for(String k:List.of("category","label","amount"))summary.addCell(row.get(k)==null?"N/A":format(row.get(k)));
                    doc.add(summary);doc.close();break;
                }
                var table=new PdfPTable(new float[]{2,2,3,5});
                table.setSpacingBefore(15);table.setWidthPercentage(100);table.setHeaderRows(1);
                for(String title:List.of("Time (Colombo)","Department / role","Activity / status","Details")) table.addCell(title);
                for(var r:records) {
                    var details=new StringJoiner("  |  ");
                    r.forEach((k,v)->{if(v!=null && !Set.of("created_at","department","role","action","status","module").contains(k) && !format(v).equals("{}"))
                        details.add(k+" = "+format(v));});
                    for(String s:List.of(format(r.get("created_at")),format(r.get("department"))+" "+format(r.get("role")),
                        format(r.get("module"))+" "+format(r.get("action"))+" "+format(r.get("status")),details.toString()))
                        table.addCell(new Phrase(s,new Font(Font.HELVETICA,8)));
                }
                doc.add(table);doc.close();
            }
            default -> throw ApiException.badRequest("Select CSV, Excel or PDF.");
        }
        return ResponseEntity.ok().header("Content-Disposition","attachment; filename=\"GovCare-"+(id==null?"audit":pharmacy?"pharmacy-"+id:"mortuary-"+id)+"."+format+"\"")
            .cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(mime)).body(out.toByteArray());
    }

    // A single worksheet of inline strings keeps all data literal, including formula-like input.
    private static void workbook(OutputStream out,List<List<String>> rows) throws IOException {
        String ns="http://schemas.openxmlformats.org/";
        String rel=ns+"officeDocument/2006/relationships";
        String links="<Relationships xmlns=\""+ns+"package/2006/relationships\"><Relationship Id=\"rId1\" Type=\""+rel;
        try(var zip=new ZipOutputStream(out)) {
            entry(zip,"[Content_Types].xml","<Types xmlns=\""+ns+"package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/><Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/></Types>");
            entry(zip,"_rels/.rels",links+"/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>");
            entry(zip,"xl/_rels/workbook.xml.rels",links+"/worksheet\" Target=\"worksheets/sheet1.xml\"/></Relationships>");
            String main=ns+"spreadsheetml/2006/main";
            entry(zip,"xl/workbook.xml","<workbook xmlns=\""+main+"\" xmlns:r=\""+rel+"\"><sheets><sheet name=\"Audit\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
            zip.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml"));
            var writer=new OutputStreamWriter(zip,StandardCharsets.UTF_8);
            writer.write("<worksheet xmlns=\""+main+"\"><cols><col min=\"1\" max=\"45\" width=\"28\" customWidth=\"1\"/></cols><sheetData>");
            for(var row:rows) {
                writer.write("<row>");
                for(String v:row) writer.write("<c t=\"inlineStr\"><is><t>"+v.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")+"</t></is></c>");
                writer.write("</row>");
            }
            writer.write("</sheetData></worksheet>");writer.flush();zip.closeEntry();
        }
    }
    private static void entry(ZipOutputStream zip,String path,String value) throws IOException {
        zip.putNextEntry(new ZipEntry(path));zip.write(value.getBytes(StandardCharsets.UTF_8));zip.closeEntry();
    }
}
