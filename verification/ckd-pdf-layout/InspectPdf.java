import org.apache.pdfbox.Loader;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import javax.imageio.ImageIO;
import java.nio.file.*;
import java.util.*;

/** Read-only PDF rendering and text geometry evidence for all report pages. */
class InspectPdf {
  public static void main(String[] args) throws Exception {
    Path input=Path.of(args[0]),out=Path.of(args[1]); Files.createDirectories(out);
    try(var pdf=Loader.loadPDF(input.toFile())) {
      var renderer=new PDFRenderer(pdf);var summaries=new ArrayList<String>();
      StringBuilder all=new StringBuilder();
      for(int page=0;page<pdf.getNumberOfPages();page++) {
        final int pageNumber=page+1;
        final float[] bounds={Float.MAX_VALUE,Float.MAX_VALUE,0,0};
        final int[] outside={0},glyphs={0};
        var stripper=new PDFTextStripper(){
          @Override protected void processTextPosition(TextPosition p){
            if(!p.getUnicode().isBlank()) {
              bounds[0]=Math.min(bounds[0],p.getXDirAdj());bounds[1]=Math.min(bounds[1],p.getYDirAdj());
              bounds[2]=Math.max(bounds[2],p.getXDirAdj()+p.getWidthDirAdj());bounds[3]=Math.max(bounds[3],p.getYDirAdj());glyphs[0]++;
              if(p.getXDirAdj()<24||p.getXDirAdj()+p.getWidthDirAdj()>pdf.getPage(pageNumber-1).getMediaBox().getWidth()-24||p.getYDirAdj()>pdf.getPage(pageNumber-1).getMediaBox().getHeight()-12) outside[0]++;
            }
            super.processTextPosition(p);
          }
        };
        stripper.setStartPage(pageNumber);stripper.setEndPage(pageNumber);String text=stripper.getText(pdf);
        all.append("\n--- PAGE ").append(pageNumber).append(" ---\n").append(text);
        Files.writeString(out.resolve(String.format("page-%02d.txt",pageNumber)),text);
        ImageIO.write(renderer.renderImageWithDPI(page,110),"PNG",out.resolve(String.format("page-%02d.png",pageNumber)).toFile());
        summaries.add(String.format(Locale.ROOT,"{\"page\":%d,\"characters\":%d,\"glyphs\":%d,\"bounds\":[%.2f,%.2f,%.2f,%.2f],\"outsidePageSafetyInset\":%d}",pageNumber,text.length(),glyphs[0],bounds[0],bounds[1],bounds[2],bounds[3],outside[0]));
      }
      Files.writeString(out.resolve("text.txt"),all.toString());
      Files.writeString(out.resolve("geometry.json"),"{\"pages\":"+pdf.getNumberOfPages()+",\"pageGeometry\":["+String.join(",",summaries)+"]}\n");
      System.out.println("Rendered "+pdf.getNumberOfPages()+" pages; searchable extracted characters "+all.length()+"; output "+out);
    }
  }
}
