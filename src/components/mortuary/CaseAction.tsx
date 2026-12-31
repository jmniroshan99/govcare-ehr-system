import { useEffect, useRef, useState, type FormEvent } from "react";
import { useTranslation } from "react-i18next";
import { Button } from "../ui/button";
import { AdmissionSearchSelector } from "../selectors";
import { getAdmission, getActiveAdmission, type ActiveAdmission } from "../../services/admissionService";
import { label, type Slot, type RecordDetail, type Register, type Values } from "../../services/mortuaryService";

export const definitions:Record<string,[string,string,string]>={
  REPORT:["Report death","register","source clinician place"],
  REQUEST_CORRECTION:["Request correction","register","reviewer reason"],
  CANCEL_CORRECTION:["Withdraw request","register","reason"],
  CORRECT:["Approve correction","register","reason reconciliation"],
  CONFIRM:["Confirm death","register","deathTime medicoLegal cause? clinicalRemarks?"],
  DISPATCH:["Confirm physical removal","incoming","tag transport destination condition removed"],
  RECEIVE:["Accept transfer","incoming","tag arrival condition matched accepted"],
  MISMATCH:["Report discrepancy","incoming","reason"],
  RESERVE:["Reserve slot","storage","tag slot"],
  STORE:["Assign or move","storage","tag slot restrictedAccess?"],
  ALTERNATIVE:["Escalate capacity","storage","alternative authority"],
  SLOT_CREATE:["Add storage slot","storage","building room chamber unit rack slotName restricted?"],
  SLOT_STATUS:["Update slot","storage","status"],
  LEGAL:["Record investigation","legal","legalReference authority investigation postmortem appointment?"],
  ASSIGN_LEGAL:["Refer to legal officer","legal","legalOfficer reason"],
  POSTMORTEM:["Record post-mortem","legal","postmortemRecord legalNotes"],
  HOLD:["Apply hold","legal","reason"],
  CLEAR:["Verify clearance","legal","clearance legalNotes identityResolved authorityVerified"],
  CONTACT:["Log contact","family","name relationship contact outcome"],
  VERIFY:["Verify recipient","family","recipientName relationship identity contact address authority proof identityVerified authorityVerified"],
  UNCLAIMED:["Open unclaimed review","family","reason"],
  DISPUTE:["Dispute claim","family","reason"],
  PROPERTY:["Register item","property","description quantity seal location witnesses"],
  COLLECT:["Collect property","property","item quantity identity witnesses accepted signature"],
  INVESTIGATE:["Investigate item","property","item finding reason"],
  UPLOAD:["Attach original PDF","documents","kind pdf"],
  DOCUMENTS:["Verify documentation","documents","checked propertyReviewed"],
  APPROVE:["Approve release","release","tag matched authorityVerified"],
  HANDOVER:["Complete handover","release","tag identity vehicle? witnesses? remarks? matched authorityVerified physical accepted signature"],
  CLOSE:["Close and archive","release","checked"]
};
const choices:Record<string,string[]>={
  source:["INPATIENT","EMERGENCY","DOA","UNIDENTIFIED","HOME","ESTATE"],
  medicoLegal:["PENDING","REFERRED","NATURAL"],
  status:["AVAILABLE","CLEANING","MAINTENANCE","RESTRICTED","OUT_OF_SERVICE"],
  postmortem:["REQUIRED","NOT_REQUIRED"],finding:["MISSING","INVESTIGATING","RESOLVED"],
  kind:["DEATH_NOTIFICATION","MEDICAL_CONFIRMATION","CAUSE_OF_DEATH","POLICE","JMO","POST_MORTEM","LEGAL_CLEARANCE","RECIPIENT_PROOF","AUTHORIZATION","CERTIFICATE","OTHER"]
};
const staff:Record<string,string[]>={
  clinician:["doctor","surgeon","anesthetist"],reviewer:["doctor","surgeon","anesthetist"],legalOfficer:["doctor","pathologist"],
  transport:["mortuary_officer","nurse","emergency_staff"]
};
const prompts:Values={
  removed:"Physical removal from the ward confirmed",matched:"Tag, identity and records match",accepted:"Receipt acknowledged",
  authorityVerified:"Authority and supporting evidence verified",identityVerified:"Identity verified against original ID",
  identityResolved:"Investigations, identity and all holds resolved",checked:"All required documents reviewed",
  physical:"Physical handover completed in my presence",propertyReviewed:"Property register reviewed",
  custodyReconciled:"Physical custody reconciled and documented",restrictedAccess:"Authorised for restricted storage",
  restricted:"Restricted area",cleaned:"Cleaning and readiness confirmed"
};
const names:Values={tag:"Scan or enter tag",deathTime:"Time of death",medicoLegal:"Medico-legal assessment",proof:"Recipient proof PDF",
  identity:"Identity document number",witnesses:"Witness references, comma separated",cleared:"Verified clearance",legalOfficer:"Assigned JMO / authorised officer",
  clinician:"Responsible doctor",reviewer:"Independent medical reviewer",contact:"Contact number",seal:"Seal or item reference",pdf:"Original PDF (up to 8 MB)",
  reason:"Reason and evidence",sourceRef:"Hospital incident reference",patient:"Hospital patient UUID",signature:"Recipient signature",
  reconciliation:"Correction evidence and reconciliation",clearance:"Legal clearance PDF",arrival:"Arrival time",postmortemRecord:"Post-mortem record reference"};
function Signature({onChange}:{onChange:(s:string)=>void}){
  const {t}=useTranslation();
  const canvas=useRef<HTMLCanvasElement>(null);
  const point=(e:React.PointerEvent<HTMLCanvasElement>)=>{
    const r=e.currentTarget.getBoundingClientRect();
    return [(e.clientX-r.left)*480/r.width,(e.clientY-r.top)*140/r.height] as const;
  };
  return <div className="wide">{t("mortuary.fields.signature")}
    <canvas width={480} height={140} aria-label={t("mortuary.fields.signature")} ref={canvas}
      onPointerDown={e=>{e.currentTarget.setPointerCapture(e.pointerId);const ctx=e.currentTarget.getContext("2d")!;ctx.beginPath();ctx.lineWidth=2;ctx.moveTo(...point(e));}}
      onPointerMove={e=>{if(!e.currentTarget.hasPointerCapture(e.pointerId))return;const ctx=e.currentTarget.getContext("2d")!;ctx.lineTo(...point(e));ctx.stroke();}}
      onPointerUp={e=>onChange(e.currentTarget.toDataURL().split(",")[1])}/>
    <Button variant="ghost" onClick={()=>{canvas.current?.getContext("2d")?.clearRect(0,0,480,140);onChange("");}}>{t("mortuary.ui.clearSignature")}</Button></div>;
}
export type Operation={name:string;slot?:Slot;admission?:string;patient?:string;emergency?:boolean};
export function CaseAction({op,record,register,busy,save,cancel,error}:{
  op:Operation;record?:RecordDetail;register:Register;busy:boolean;save:(v:Values)=>Promise<void>;cancel:()=>void;error:string;
}){
  const {t}=useTranslation();
  const modal=useRef<HTMLDialogElement>(null);
  const [source,setSource]=useState(op.emergency&&register.canExternal?"EMERGENCY":"INPATIENT");
  const [admission,setAdmission]=useState<ActiveAdmission>();
  const [selected,setSelected]=useState(op.admission??"");
  const [signature,setSignature]=useState("");
  const [warning,setWarning]=useState("");
  const [reading,setReading]=useState(false);
  const request=useRef(crypto.randomUUID());
  const [title,,spec]=definitions[op.name];
  const fields=spec.split(" ");
  if(op.name==="REPORT" && source!=="INPATIENT"){
    fields.push("sourceRef",source==="UNIDENTIFIED"?"description":"patient");
    if(source!=="EMERGENCY")fields.push("broughtBy","relationship","address");
  }
  if(op.name==="CORRECT" && record?.custody!=="WARD")fields.push("custodyReconciled");
  if(op.slot?.status==="CLEANING")fields.push("cleaned");
  useEffect(()=>{const element=modal.current!;element.showModal();return()=>element.close();},[]);
  useEffect(()=>{
    if(op.name!=="REPORT")return;
    let alive=true;
    setAdmission(undefined);
    if(selected || op.patient){
      const load=selected?getAdmission(selected):getActiveAdmission(op.patient!);
      load.then(r=>{if(alive)setAdmission(r.admission??undefined);}).catch(()=>{if(alive)setWarning(t("mortuary.ui.selectAdmission"));});
    }
    return()=>{alive=false;};
  },[selected,op]);
  async function submit(event:FormEvent<HTMLFormElement>){
    event.preventDefault();
    if(reading||busy)return;
    setWarning("");
    const form=new FormData(event.currentTarget);
    const v:Values={action:op.name,requestId:request.current};
    form.forEach((value,key)=>{if(typeof value==="string"&&value)v[key]=value;});
    if(op.name==="REPORT" && source==="INPATIENT"){
      if(!admission || (selected && admission.id!==selected)){setWarning(t("mortuary.ui.selectAdmission"));return;}
      v.admission=admission.id;
    }
    if(op.slot){v.slot=op.slot.id;v.version=String(op.slot.version);}
    else if(record && op.name!=="REPORT" && op.name!=="SLOT_CREATE"){v.caseId=record.id;v.version=String(record.version);}
    if(fields.includes("signature")){
      if(!signature){setWarning(t("mortuary.ui.sign"));return;}
      v.signature=signature;
    }
    setReading(true);
    try{
      const file=form.get("pdf");
      if(file instanceof File){
        if(file.size>8*1024*1024)throw new Error(t("mortuary.ui.pdfSize"));
        v.pdf=await new Promise<string>((resolve,reject)=>{const reader=new FileReader();reader.onload=()=>resolve(String(reader.result).split(",")[1]);reader.onerror=()=>reject(new Error(t("mortuary.ui.pdfRead")));reader.readAsDataURL(file);});
      }
      await save(v);
    }catch(e){setWarning(e instanceof Error?e.message:"Unable to save.");}
    finally{setReading(false);}
  }
  function renderField(raw:string){
    const name=raw.replace("?","");
    const required=!raw.endsWith("?");
    const caption=name==="patient"?t("mortuary.ui.patientUuid"):t("mortuary.fields."+name,{defaultValue:prompts[name]||names[name]||label(name)});
    if(name==="signature")return <Signature key={name} onChange={setSignature}/>;
    if(name in prompts)return <label key={name} className="wide confirm"><input type="checkbox" name={name} value="true" required={required}/>{caption}</label>;
    let options=choices[name]?.map(k=>[k,t("mortuary.values."+k,{defaultValue:label(k)})]);
    if(name==="status"&&op.slot?.status==="CLEANING")options=options.filter(([value])=>value==="AVAILABLE");
    if(name==="source"&&!register.canExternal)options=options.filter(([value])=>value==="INPATIENT");
    if(name in staff)options=(register.staff??[]).filter(s=>staff[name].includes(s.role)).map(s=>[s.id,s.full_name+" · "+label(s.role)]);
    if(name==="slot")options=(register.slots??[]).filter(s=>s.status==="AVAILABLE"||!!record&&s.case_id===record.id&&s.status==="RESERVED").map(s=>[s.id,s.location+(s.restricted?" · "+t("mortuary.values.RESTRICTED"):"")]);
    if(name==="item")options=(record?.property??[]).map(s=>[s.id,s.description+" · "+s.seal]);
    if(name==="clearance"||name==="proof")options=(record?.documents??[]).filter(d=>d.original&&d.kind===(name==="proof"?"RECIPIENT_PROOF":"LEGAL_CLEARANCE")).map(d=>[d.id,t("mortuary.values."+d.kind,{defaultValue:label(d.kind)})+" v"+d.version]);
    return <label key={name}>{caption}{required?" *":""}
      {options?<select key={name==="clinician"?admission?.id??source:name} name={name} required={required} defaultValue={name==="source"?source:name==="clinician"?admission?.admittingDoctorId??"":""}
          onChange={e=>{if(name==="source")setSource(e.target.value);}}>
        <option value="">{options.length?t("mortuary.ui.choose"):t("mortuary.ui.none")}</option>
        {options.map(([key,value])=><option key={key} value={key}>{value}</option>)}
      </select>:name==="pdf"?<input type="file" name="pdf" accept="application/pdf" required/>:
        <input name={name} required={required} maxLength={1000} min={name==="quantity"?1:undefined} defaultValue={name==="patient"?op.patient:undefined}
          type={["arrival","deathTime","appointment"].includes(name)?"datetime-local":name==="quantity"?"number":"text"}/>}
    </label>;
  }
  return <dialog ref={modal} className="mort-dialog" aria-labelledby="mort-action" onCancel={e=>{e.preventDefault();if(!busy&&!reading)cancel();}}>
    <form onSubmit={submit} autoComplete="off">
      <h2 id="mort-action">{t("mortuary.actions."+op.name,{defaultValue:title})}</h2>
      {record && !op.name.startsWith("SLOT") && op.name!=="REPORT" && <p>{record.case_no||t("mortuary.metrics.Confirmation")} · {record.full_name||record.source_ref}</p>}
      {op.name==="REPORT"&&!register.canExternal&&<p>{t("mortuary.external")}</p>}
      {op.slot && <p>{op.slot.location}</p>}
      <fieldset disabled={busy||reading} className="mort-fields">
        {op.name==="REPORT"&&source==="INPATIENT"&&<div className="wide">{t("mortuary.ui.admission")}
          <AdmissionSearchSelector value={selected} onChange={id=>{setWarning("");setSelected(id);}}/>
          {admission&&<p>{[admission.patientName,admission.patientNumber,admission.admissionNumber,admission.wardName,admission.bedCode,admission.admittingDoctor].filter(Boolean).join(" · ")}</p>}
        </div>}
        {fields.map(renderField)}
        {op.name==="HANDOVER"&&<p className="wide">{t("mortuary.ui.witnessCount",{number:record?.witnesses,policy:record?.reference})}</p>}
        <label className="confirm wide"><input type="checkbox" name="confirmed" value="true" required/>{t("mortuary.confirm")}</label>
      </fieldset>
      {(warning||error)&&<p role="alert">{warning||error}</p>}
      <footer><Button disabled={busy||reading} variant="outline" onClick={cancel}>{t("mortuary.cancel")}</Button>
        <Button type="submit" disabled={busy||reading}>{busy?t("mortuary.ui.saving"):t("mortuary.save")}</Button></footer>
    </form>
  </dialog>;
}
