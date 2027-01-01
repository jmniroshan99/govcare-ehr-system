import java.io.File;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;

public class CheckClinicSummary {
    public static void main(String[] args) throws Exception {
        try (var doc = Loader.loadPDF(new File(System.getenv("CLINIC_TEST_OUTPUT"), "clinic.pdf"))) {
            if (doc.getNumberOfPages() != 2) throw new AssertionError("Expected two pages");
            String text = new PDFTextStripper().getText(doc).replaceAll("\\s+", " ");
            for (String evidence : new String[]{"N18.31", "Renal Follow-up Clinic", "Synthetic QA interpretation", "Potassium", "Hemoglobin"}) {
                if (!text.contains(evidence)) throw new AssertionError("Missing " + evidence);
            }
            System.out.println("Two pages with the clinic, suggested code, doctor interpretation and monitoring findings");
        }
    }
}
