package lk.gov.health.govcare.ai;

import com.lowagie.text.*;
import com.lowagie.text.pdf.*;
import java.awt.Color;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.util.Locale;

/** Shared flow layout for saved CKD reports. Never calculates clinical results. */
final class CkdPdfLayout {
    static final Color NAVY=new Color(11,37,69), TEAL=new Color(10,92,88), MUTED=new Color(72,85,99), BORDER=new Color(216,226,232);
    private static final BaseFont REGULAR=load("DejaVuSans.ttf"), BOLD=load("DejaVuSans-Bold.ttf");
    private static final DateTimeFormatter DATE=new DateTimeFormatterBuilder()
        .appendPattern("dd MMM uuuu, HH:mm:ss").appendFraction(ChronoField.NANO_OF_SECOND,0,9,true)
        .appendLiteral(" UTC").toFormatter(Locale.ROOT).withZone(ZoneOffset.UTC);
    private static final DefaultSplitCharacter DEFAULT_SPLIT=new DefaultSplitCharacter();
    private CkdPdfLayout(){}

    static Font font(float size,int style,Color color){
        return new Font((style&Font.BOLD)!=0?BOLD:REGULAR,size,(style&Font.ITALIC),color);
    }
    static Phrase phrase(String text,float size,int style,Color color){
        var chunk=new Chunk(clean(text),font(size,style,color));
        // Preserve selectable identifiers/URLs verbatim while allowing long tokens
        // to wrap. Normal words keep the library's normal word-boundary rules.
        chunk.setSplitCharacter((start,current,end,characters,chunks)->{
            if(DEFAULT_SPLIT.isSplitCharacter(start,current,end,characters,chunks))return true;
            int left=current,right=current;
            while(left>start&&!Character.isWhitespace(characters[left-1]))left--;
            while(right+1<end&&!Character.isWhitespace(characters[right+1]))right++;
            return right-left+1>=28;
        });
        return new Phrase(chunk);
    }
    static Paragraph paragraph(String text,float size,int style,Color color){
        var paragraph=new Paragraph(phrase(text,size,style,color));
        paragraph.setLeading(size*1.4f);paragraph.setSpacingAfter(5);return paragraph;
    }
    static PdfPTable table(float...widths){
        var table=new PdfPTable(widths);table.setWidthPercentage(100);
        table.setSplitRows(true);table.setSplitLate(true);table.setSpacingBefore(4);table.setSpacingAfter(9);return table;
    }
    static PdfPCell cell(String text,boolean header){
        var cell=new PdfPCell(phrase(text,header?9:9,header?Font.BOLD:Font.NORMAL,header?Color.WHITE:NAVY));
        cell.setLeading(0,1.35f);cell.setPadding(7);cell.setBorderColor(BORDER);
        cell.setVerticalAlignment(Element.ALIGN_TOP);
        if(header)cell.setBackgroundColor(TEAL);return cell;
    }
    static void ensureSpace(Document document,PdfWriter writer,float points){
        if(writer.getVerticalPosition(true)-document.bottom()<points)document.newPage();
    }
    static void heading(Document document,PdfWriter writer,String text)throws DocumentException{
        ensureSpace(document,writer,90);
        var heading=paragraph(text,12,Font.BOLD,TEAL);
        heading.setSpacingBefore(10);heading.setSpacingAfter(7);heading.setKeepTogether(true);document.add(heading);
    }
    static String timestamp(String text){
        if(text==null||text.isBlank()||text.equals("null"))return "Not recorded / unverified";
        try{return DATE.format(Instant.parse(text));}
        catch(java.time.DateTimeException ignored){return text+" (time unverified)";}
    }
    static String clean(String value){
        return value==null?"":value.replace('\u2011','-').replace('\u2013','-').replace('\u2014','-');
    }
    private static BaseFont load(String name){
        try(var in=CkdPdfLayout.class.getResourceAsStream("/fonts/ckd-outlook/"+name)){
            if(in==null)throw new IllegalStateException("CKD report font missing: "+name);
            return BaseFont.createFont(name,BaseFont.IDENTITY_H,BaseFont.EMBEDDED,true,in.readAllBytes(),null);
        }catch(Exception e){throw new IllegalStateException("Unable to load CKD report font",e);}
    }
}
