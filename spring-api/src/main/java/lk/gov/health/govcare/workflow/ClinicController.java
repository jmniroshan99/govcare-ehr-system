package lk.gov.health.govcare.workflow;

import lk.gov.health.govcare.security.*;
import lk.gov.health.govcare.common.ApiException;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.dao.DataIntegrityViolationException;
import java.util.*;
import java.time.*;
import java.time.format.DateTimeParseException;

@RestController
@RequestMapping("/api/clinics")
@PreAuthorize("hasAuthority('APPOINTMENT_VIEW') or hasAuthority('*')")
public class ClinicController {
    private final ClinicService service;
    private final CurrentUser user;
    public ClinicController(ClinicService service,CurrentUser user){this.service=service;this.user=user;}
    private GovCarePrincipal actor(UUID hospital){return service.scope(user.get(),hospital);}

    @GetMapping("/pending") public Object pending(){return Map.of("count",service.pending(actor(null)));}
    @GetMapping public Object directory(@RequestParam(required=false) UUID hospital){return service.directory(actor(hospital));}
    @GetMapping("/board") public Object board(@RequestParam(required=false) UUID hospital,@RequestParam(required=false) UUID clinic,
             @RequestParam LocalDate date,@RequestParam(defaultValue="0") int page){
        return service.board(actor(hospital),clinic,date,page);
    }
    @GetMapping("/visits/{id}") public Object detail(@PathVariable UUID id,@RequestParam(required=false) UUID hospital){
        return service.detail(actor(hospital),id);
    }
    @PostMapping("/search") public Object search(@RequestParam(required=false) UUID hospital,@RequestBody Map<String,Object> body){
        return service.search(actor(hospital),ClinicService.text(body,"search",300));
    }
    @PostMapping("/setup") public Object configure(@RequestParam(required=false) UUID hospital,@RequestBody ClinicService.Setup input){
        return Map.of("id",service.configure(actor(hospital),input));
    }
    @PostMapping("/settings/{action}") public Object setting(@RequestParam(required=false) UUID hospital,@PathVariable String action,@RequestBody Map<String,Object> input){
        service.setting(actor(hospital),action,input);return Map.of("ok",true);
    }
    @PostMapping("/enrol") public Object enrol(@RequestParam(required=false) UUID hospital,@RequestBody Map<String,Object> b){
        return service.enrol(actor(hospital),ClinicService.id(b.get("clinic")),ClinicService.id(b.get("patient")));
    }
    @PostMapping("/book") public Object reserve(@RequestParam(required=false) UUID hospital,@RequestBody ClinicService.Booking b){
        return Map.of("id",service.reserve(actor(hospital),b));
    }
    @PostMapping("/next") public Object next(@RequestParam(required=false) UUID hospital,@RequestParam(required=false) UUID clinic){
        return Map.of("id",service.next(actor(hospital),clinic));
    }
    @PostMapping("/visits/{id}/{action}") public Object act(@RequestParam(required=false) UUID hospital,@PathVariable UUID id,
                @PathVariable String action,@RequestBody Map<String,Object> body){
        var a=actor(hospital);
        service.action(a,id,action,body);
        if(action.equals("draft")||action.equals("finalize"))return service.detail(a,id);
        return Map.of("ok",true);
    }
    @PostMapping("/tasks/{id}/{state}") public Object task(@PathVariable UUID id,@PathVariable String state){
        service.resolve(actor(null),id,state);return Map.of("ok",true);
    }
    @ExceptionHandler(DataIntegrityViolationException.class)
    @ResponseStatus(org.springframework.http.HttpStatus.CONFLICT)
    public Object duplicate(){return Map.of("message","Booking overlap or duplicate clinic entry. Check the schedule and refresh.");}
    @ExceptionHandler(DateTimeParseException.class)
    @ResponseStatus(org.springframework.http.HttpStatus.BAD_REQUEST)
    public Object date(){return Map.of("message","Enter a valid calendar date.");}
}
