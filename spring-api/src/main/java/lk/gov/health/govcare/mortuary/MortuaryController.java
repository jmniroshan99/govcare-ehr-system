package lk.gov.health.govcare.mortuary;

import lk.gov.health.govcare.common.ApiException;
import lk.gov.health.govcare.security.CurrentUser;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import java.io.IOException;
import java.util.*;

@RestController
@RequestMapping("/api/mortuary")
public class MortuaryController {
    private final MortuaryService service;
    private final CurrentUser user;
    public MortuaryController(MortuaryService service, CurrentUser user) {
        this.service=service;
        this.user=user;
    }

    @GetMapping
    public Map<String,Object> register(@RequestParam Map<String,String> filters) {
        return service.register(user.get(),filters);
    }

    @GetMapping("/badge")
    public Map<String,Object> badge(){return service.badge(user.get());}

    @GetMapping("/reports")
    public ResponseEntity<byte[]> report(@RequestParam Map<String,String> filters)throws IOException{
        return service.export(user.get(),filters);
    }

    @PostMapping("/routing")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void routing(@RequestBody Map<String,String> input){service.routing(user.get(),input);}

    @GetMapping("/{id}")
    public Map<String,Object> detail(@PathVariable UUID id) {
        return service.detail(user.get(),id);
    }

    @PostMapping
    public Map<String,Object> command(@RequestBody Map<String,String> input) throws IOException {
        if(input.size()>45 || input.entrySet().stream().anyMatch(e->e.getValue()==null
                || e.getValue().length()>switch(e.getKey()){case "pdf" -> 12_000_000; case "signature" -> 250_000; default -> 3000;}))
            throw ApiException.badRequest("Invalid form or attachment size.");
        var request=org.springframework.web.context.request.RequestContextHolder.currentRequestAttributes();
        if(Set.of("HANDOVER","APPROVE").contains(input.getOrDefault("action","")))
            request.setAttribute("mortuary.release",true,0);
        var response=service.execute(user.get(),input);
        if(Boolean.TRUE.equals(response.get("blocked")))
            throw ApiException.conflict("Identity mismatch recorded. Transfer or release suspended for investigation.");
        return response;
    }

    @GetMapping("/{id}/documents/{document}")
    public ResponseEntity<byte[]> download(@PathVariable UUID id,@PathVariable UUID document) throws IOException {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\"GovCare-"+document+".pdf\"")
                .body(service.download(user.get(),id,document));
    }
}
