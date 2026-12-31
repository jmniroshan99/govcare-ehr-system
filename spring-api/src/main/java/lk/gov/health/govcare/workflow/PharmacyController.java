package lk.gov.health.govcare.workflow;

import lk.gov.health.govcare.security.CurrentUser;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.io.IOException;
import java.util.*;

@RestController
@RequestMapping("/api/pharmacy")
public class PharmacyController {
    private final PrescriptionService service;
    private final CurrentUser user;
    private final PharmacyWorkspace workspace;
    private final PharmacyInventory stock;

    public PharmacyController(PrescriptionService service,CurrentUser user,PharmacyWorkspace workspace,PharmacyInventory stock){
        this.service=service; this.user=user; this.workspace=workspace; this.stock=stock;
    }
    @GetMapping("/workspace")
    public Map<String,Object> load(@RequestParam Map<String,String> filters){
        return workspace.load(user.get(),filters);
    }
    @GetMapping("/reports")
    public ResponseEntity<byte[]> export(@RequestParam Map<String,String> filters)throws IOException{
        return workspace.export(user.get(),filters);
    }
    @GetMapping("/reports/{id}")
    public ResponseEntity<byte[]> saved(@PathVariable UUID id)throws IOException{
        return workspace.saved(user.get(),id);
    }
    @PostMapping("/movements")
    public Map<String,Boolean> move(@RequestBody Map<String,String> input){
        stock.change(user.get(),input);
        return Map.of("saved",true);
    }
    @GetMapping("/prescriptions/{id}")
    public Map<String,Object> detail(@PathVariable UUID id){return workspace.detail(user.get(),id);}

    @PostMapping("/prescriptions/{id}/print")
    public Map<String,Boolean> print(@PathVariable UUID id,@RequestBody Map<String,String> input){
        workspace.print(user.get(),id,PharmacyInventory.field(input,"kind"));
        return Map.of("recorded",true);
    }
    @GetMapping("/prescriptions")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN','HOSPITAL_ADMIN','PHARMACIST') and hasAuthority('PRESCRIPTION_VIEW')")
    public Map<String,Object> list(@RequestParam(required=false)String status){
        return Map.of("items",service.list(user.get(),status,null,"pharmacy"));
    }
    @PatchMapping("/prescriptions/{id}/verify")
    @PreAuthorize("hasAuthority('PRESCRIPTION_VERIFY') or hasAuthority('PRESCRIPTION_SIGN')")
    public Map<String,Object> verify(@PathVariable String id,@RequestBody Map<String,Object> input){
        return Map.of("prescription",service.verify(user.get(),id,input));
    }
    @PatchMapping("/prescriptions/{id}/dispense")
    @PreAuthorize("hasAuthority('PRESCRIPTION_DISPENSE')")
    public Map<String,Object> dispense(@PathVariable String id,@RequestBody Map<String,Object> input){
        return service.dispense(user.get(),id,input);
    }
}
