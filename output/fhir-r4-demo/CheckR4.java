import java.nio.file.*;
import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.parser.StrictErrorHandler;
import org.hl7.fhir.r4.model.Bundle;
import org.hl7.fhir.r4.model.RiskAssessment;
import org.hl7.fhir.common.hapi.validation.validator.FhirInstanceValidator;
import ca.uhn.fhir.validation.ResultSeverityEnum;
import java.security.MessageDigest;
import java.util.HexFormat;

class CheckR4 {
 public static void main(String[] args) throws Exception {
   var path = Path.of(args[0]);
   var ctx = FhirContext.forR4Cached();
   var parser = ctx.newJsonParser().setParserErrorHandler(new StrictErrorHandler());
   var raw = Files.readString(path);
   var original = parser.parseResource(Bundle.class,raw);
   var copy = parser.parseResource(Bundle.class,parser.encodeResourceToString(original));
   System.out.println("SHA-256 " + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path))));
   System.out.println("HAPI FHIR 7.6.1 | R4 | strict parse | entries " + original.getEntry().size());
   System.out.println("JSON round trip | equalsDeep " + original.equalsDeep(copy));
   var module = new FhirInstanceValidator(ctx);
   module.setAnyExtensionsAllowed(true);
   var validator = ctx.newValidator().registerValidatorModule(module);
   var result = validator.validateWithResult(raw);
   System.out.println("Base R4 instance validation | custom extensions allowed | local terminology only");
   for (var severity:ResultSeverityEnum.values())
      System.out.println(severity+" "+result.getMessages().stream().filter(msg->msg.getSeverity()==severity).count());
   for (var msg:result.getMessages())
      System.out.println(msg.getSeverity()+" | "+msg.getLocationString()+" | "+msg.getMessage());
   var risk = (RiskAssessment) copy.getEntry().stream().map(e->e.getResource()).filter(RiskAssessment.class::isInstance).findFirst().orElseThrow();
   var byId=copy.getEntry().stream().map(e->e.getResource()).collect(java.util.stream.Collectors.toMap(
        r->r.fhirType()+"/"+r.getIdElement().getIdPart(),r->r));
   var provenance = (org.hl7.fhir.r4.model.Provenance)byId.get("Provenance/demo-source");
   var observations=byId.keySet().stream().filter(id->id.startsWith("Observation/")).collect(java.util.stream.Collectors.toSet());
   var inputs=risk.getBasis().stream().map(r->r.getReference()).collect(java.util.stream.Collectors.toSet());
   var sources=provenance.getEntity().stream().map(e->e.getWhat().getReference()).collect(java.util.stream.Collectors.toSet());
   if(observations.size()!=8 || !observations.equals(inputs) || !observations.equals(sources)
      || byId.get(provenance.getTargetFirstRep().getReference())!=risk
      || !(byId.get(risk.getPerformer().getReference()) instanceof org.hl7.fhir.r4.model.Device)
      || !(byId.get(risk.getSubject().getReference()) instanceof org.hl7.fhir.r4.model.Patient)
      || byId.get(provenance.getAgentFirstRep().getWho().getReference())!=byId.get(risk.getPerformer().getReference()))
        throw new IllegalStateException("Unexpected linkage");
   for(var ref:inputs) {
     var observation=(org.hl7.fhir.r4.model.Observation)byId.get(ref);
     if(!observation.getSubject().getReference().equals(risk.getSubject().getReference())
        || observation.getIssued().after(risk.getOccurrenceDateTimeType().getValue())
        || !observation.getValueQuantity().getSystem().equals("http://unitsofmeasure.org"))
         throw new IllegalStateException("Unexpected input data");
   }
   System.out.println("Trace check passed | 8/8 inputs resolved | same subject | issued by prediction time | UCUM system present");
   System.out.println("Provenance check passed | 8/8 sources match | target and model agent resolved");
   risk.setStatus(null);
   var bad = validator.validateWithResult(parser.encodeResourceToString(copy));
   System.out.println("Negative control | removed required RiskAssessment.status from an in-memory copy");
   for (var msg:bad.getMessages()) if (msg.getSeverity()==ResultSeverityEnum.ERROR || msg.getSeverity()==ResultSeverityEnum.FATAL)
      System.out.println(msg.getSeverity()+" | "+msg.getLocationString()+" | "+msg.getMessage());
   System.out.println("Original accepted " + result.isSuccessful() + " | altered copy rejected " + !bad.isSuccessful());
   if(!original.equalsDeep(parser.parseResource(Bundle.class,parser.encodeResourceToString(original))) || !result.isSuccessful() || bad.isSuccessful()) System.exit(1);
 }
}
