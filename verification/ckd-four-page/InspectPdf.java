import org.apache.pdfbox.Loader;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import javax.imageio.ImageIO;
import java.nio.file.*;
import java.util.*;

/** Verifies and renders the complete production four-page CKD report. */
class InspectPdf {
  public static void main(String[] args)throws Exception{
    Path input=Path.of(args[0]),out=Path.of(args[1]);Files.createDirectories(out);
    try(var pdf=Loader.loadPDF(input.toFile())){
      if(pdf.getNumberOfPages()<1||pdf.getNumberOfPages()>4)throw new IllegalStateException("CKD report exceeds four-page limit: "+pdf.getNumberOfPages());
      var names=pdf.getDocumentCatalog().getNames();
      if(names==null||names.getEmbeddedFiles()==null||names.getEmbeddedFiles().getNames()==null
          ||!names.getEmbeddedFiles().getNames().containsKey("saved-clinical-snapshot.json"))
        throw new IllegalStateException("Unabridged source attachment is missing");
      var renderer=new PDFRenderer(pdf);var summaries=new ArrayList<String>();var all=new StringBuilder();
      for(int page=1;page<=pdf.getNumberOfPages();page++){
        final int pageNumber=page;final int[] bodyGlyphs={0},outside={0},small={0};
        final float[] bounds={Float.MAX_VALUE,Float.MAX_VALUE,0,0};
        var stripper=new PDFTextStripper(){
          @Override protected void processTextPosition(TextPosition p){
            if(!p.getUnicode().isBlank()){
              float x=p.getXDirAdj(),y=p.getYDirAdj();
              bounds[0]=Math.min(bounds[0],x);bounds[1]=Math.min(bounds[1],y);
              bounds[2]=Math.max(bounds[2],x+p.getWidthDirAdj());bounds[3]=Math.max(bounds[3],y);
              if(x<30||x+p.getWidthDirAdj()>565||y<20||y>830)outside[0]++;
              // Printed body is separated from page footer. PDFBox rounds fractional point sizes.
              if(y>=35&&y<=785){bodyGlyphs[0]++;if(p.getFontSizeInPt()<9)small[0]++;}
            }
            super.processTextPosition(p);
          }
        };
        stripper.setStartPage(page);stripper.setEndPage(page);stripper.setSortByPosition(true);
        String text=stripper.getText(pdf);
        if(bodyGlyphs[0]<30)throw new IllegalStateException("Blank or footer-only page "+page);
        if(outside[0]!=0)throw new IllegalStateException("Text crosses page-safe bounds on page "+page+": "+outside[0]);
        if(small[0]!=0)throw new IllegalStateException("Body text smaller than 9pt on page "+page+": "+small[0]);
        if(text.contains("\ufffd"))throw new IllegalStateException("Replacement glyph found on page "+page);
        Files.writeString(out.resolve(String.format("page-%02d.txt",page)),text);
        ImageIO.write(renderer.renderImageWithDPI(page-1,120),"PNG",out.resolve(String.format("page-%02d.png",page)).toFile());
        all.append("\n--- PAGE ").append(page).append(" ---\n").append(text);
        summaries.add(String.format(Locale.ROOT,"{\"page\":%d,\"characters\":%d,\"bodyGlyphs\":%d,\"bounds\":[%.2f,%.2f,%.2f,%.2f],\"outsidePageSafetyInset\":%d,\"bodyBelow9pt\":%d}",pageNumber,text.length(),bodyGlyphs[0],bounds[0],bounds[1],bounds[2],bounds[3],outside[0],small[0]));
      }
      Files.writeString(out.resolve("text.txt"),all.toString());
      Files.writeString(out.resolve("geometry.json"),"{\"status\":\"passed\",\"pages\":"+pdf.getNumberOfPages()+",\"maximumPages\":4,\"sourceAttachment\":true,\"pageGeometry\":["+String.join(",",summaries)+"]}\n");
      System.out.println("Verified and rendered all "+pdf.getNumberOfPages()+" pages; body >=9pt, searchable text and full source attachment present.");
    }
  }
}
