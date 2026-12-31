package lk.gov.health.govcare.mortuary;

import com.lowagie.text.*;
import com.lowagie.text.pdf.*;
import lk.gov.health.govcare.common.ApiException;
import lk.gov.health.govcare.common.SqlSupport;
import lk.gov.health.govcare.documents.DocumentStorageService;
import lk.gov.health.govcare.security.GovCarePrincipal;
import org.springframework.stereotype.Service;
import java.io.*;
import java.time.*;
import java.util.Base64;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class MortuaryFiles {
    private final DocumentStorageService storage;
    private final SqlSupport sql;
    public MortuaryFiles(DocumentStorageService storage,SqlSupport sql){this.storage=storage;this.sql=sql;}

    byte[] read(UUID id,UUID document)throws IOException{
        var row=sql.required("select storage_key,checksum,size_bytes from mortuary_documents where case_id=:id and id=:document",
                Map.of("id",id,"document",document),"Document unavailable.");
        return storage.verifiedPdf((String)row.get("storage_key"),(String)row.get("checksum"),((Number)row.get("size_bytes")).longValue()).getContentAsByteArray();
    }
    private byte[] decode(String raw){
        try{return Base64.getDecoder().decode(raw);}
        catch(IllegalArgumentException e){throw ApiException.badRequest("Malformed attachment.");}
    }
    void upload(GovCarePrincipal a,UUID id,Map<String,String> input)throws IOException{
        String kind=input.getOrDefault("kind","");
        if(!Set.of("DEATH_NOTIFICATION","MEDICAL_CONFIRMATION","CAUSE_OF_DEATH","POLICE","JMO","POST_MORTEM","LEGAL_CLEARANCE",
                "RECIPIENT_PROOF","AUTHORIZATION","CERTIFICATE","OTHER").contains(kind))throw ApiException.badRequest("Choose a supported document.");
        byte[] bytes=decode(input.getOrDefault("pdf",""));
        if(bytes.length<10 || !new String(bytes,0,5,java.nio.charset.StandardCharsets.US_ASCII).equals("%PDF-"))
            throw ApiException.badRequest("A PDF is required.");
        try(var reader=new PdfReader(bytes)){
            if(reader.getNumberOfPages()<1 || reader.isEncrypted())throw ApiException.badRequest("Provide a readable original.");
        }catch(IOException ex){throw ApiException.badRequest("Unreadable PDF.");}
        save(a,id,kind,bytes,true);
    }
    private void save(GovCarePrincipal a,UUID id,String kind,byte[] bytes,boolean original)throws IOException{
        // Case-scoped storage also supports unidentified arrivals. No patient-portal release path.
        var file=storage.storeBytes(a.hospitalId(),id,"MORTUARY",bytes,kind+".pdf","application/pdf");
        sql.update("""
            insert into mortuary_documents(case_id,kind,version,storage_key,checksum,size_bytes,created_by,original)
            select :id,:kind,coalesce(max(version),0)+1,:key,:sha,:size,:actor,:original from mortuary_documents
            where case_id=:id and kind=:kind
            """,Map.of("id",id,"kind",kind,"key",file.storageKey(),"sha",file.checksum(),"size",file.size(),"actor",a.id(),"original",original));
    }
    void generate(GovCarePrincipal a,Map<String,Object> c,String event,Map<String,String> input,String signature)throws IOException{
        var output=new ByteArrayOutputStream();
        var doc=new Document(PageSize.A4,42,42,44,44);
        var writer=PdfWriter.getInstance(doc,output);
        doc.open();
        var title=new Font(Font.HELVETICA,17,Font.BOLD,new java.awt.Color(10,88,80));
        try(var stream=MortuaryFiles.class.getResourceAsStream("/ckd-report-logo.png")){
            if(stream!=null){
                Image logo=Image.getInstance(stream.readAllBytes());logo.scaleToFit(42,42);doc.add(logo);
            }
        }
        doc.add(new Paragraph("GovCare EHR  |  "+c.get("hospital"),title));
        doc.add(new Paragraph("Restricted internal hospital record - not an official certificate",new Font(Font.HELVETICA,9)));
        doc.add(new Paragraph(event.replace('_',' '),new Font(Font.HELVETICA,14,Font.BOLD)));
        doc.add(new Paragraph("Case "+c.get("case_no")+"     "+ZonedDateTime.now(ZoneId.of("Asia/Colombo")).toOffsetDateTime()));
        doc.add(new Paragraph("Recorded by "+a.fullName()+" ("+a.role()+")   "+a.id()));
        var barcode=new Barcode128();barcode.setCode(c.get("tag").toString().replace("-",""));
        barcode.setX(.95f);
        doc.add(barcode.createImageWithBarcode(writer.getDirectContent(),null,null));
        var state=(Map<?,?>)c.get("data");
        for(String key:new String[]{"patient_no","full_name","ward","bed_code","confirmed_by","death_at","reference"})
            if(c.get(key)!=null)doc.add(new Paragraph(key.replace('_',' ')+" - "+c.get(key)));
        if(!event.equals("IDENTIFICATION_LABEL"))for(String key:new String[]{"registration","place","destination","storage","approval","receipt","recipientName","relationship","proof","verifiedBy"})
            if(state.get(key)!=null)doc.add(new Paragraph(key+" - "+state.get(key)));
        for(var e:input.entrySet())if(!Set.of("identity","address","contact","tag","action","signature","pdf").contains(e.getKey()))
            doc.add(new Paragraph(e.getKey()+" - "+e.getValue()));
        if(Set.of("BODY_HANDED_OVER","PROPERTY_HANDED_OVER").contains(event)){
            byte[] png=decode(signature);
            if(png.length<50 || java.nio.ByteBuffer.wrap(png).getLong()!=0x89504E470D0A1A0AL
                    || java.nio.ByteBuffer.wrap(png).getInt(16)!=480 || java.nio.ByteBuffer.wrap(png).getInt(20)!=140)
                throw ApiException.badRequest("Capture the recipient signature.");
            var decoded=javax.imageio.ImageIO.read(new ByteArrayInputStream(png));
            if(decoded==null)throw ApiException.badRequest("Invalid signature.");
            int marks=0;
            for(int y=0;y<140;y++)for(int x=0;x<480;x++){
                int pixel=decoded.getRGB(x,y);
                if((pixel>>>24)>64 && (pixel&255)<180)marks++;
            }
            if(marks<30)throw ApiException.badRequest("A recipient signature is required.");
            doc.add(new Paragraph("Recipient acknowledgement"));
            var mark=Image.getInstance(png);mark.scaleToFit(240,70);doc.add(mark);
        }
        doc.close();
        save(a,(UUID)c.get("id"),event,output.toByteArray(),false);
    }
}
