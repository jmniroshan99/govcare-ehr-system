import {useState} from "react";
import {useTranslation} from "react-i18next";
import {CircleCheck, CircleDashed, FileDown, Lock} from "lucide-react";
import {Link} from "react-router-dom";
import {useAuthStore} from "../../stores/authStore";
import {canAccessPath} from "../../lib/roleAccess";
import {Button} from "../ui/button";
import {formatTime,downloadEvidence,label,type RecordDetail} from "../../services/mortuaryService";

const groups:Record<string,string>={
  summary:"REQUEST_CORRECTION CANCEL_CORRECTION CORRECT MISMATCH HOLD",
  patient:"",confirmation:"CONFIRM",ward:"",
  incoming:"DISPATCH RECEIVE",storage:"RESERVE STORE ALTERNATIVE",
  family:"CONTACT DISPUTE UNCLAIMED",verification:"VERIFY",
  documents:"UPLOAD DOCUMENTS",legal:"ASSIGN_LEGAL LEGAL CLEAR HOLD",postmortem:"POSTMORTEM",
  property:"PROPERTY COLLECT INVESTIGATE",release:"APPROVE HANDOVER CLOSE",receipt:"",history:""
};
const eventGroups:Record<string,string>={
  ward:"REPORT CONFIRM DISPATCH CORRECT",confirmation:"REPORT CONFIRM CORRECT CANCEL_CORRECTION REQUEST_CORRECTION",
  incoming:"DISPATCH RECEIVE MISMATCH",storage:"STORE RESERVE ALTERNATIVE SLOT_STATUS",
  family:"CONTACT DISPUTE UNCLAIMED",verification:"VERIFY",legal:"HOLD ASSIGN_LEGAL LEGAL CLEAR MISMATCH DISPUTE UNCLAIMED",
  postmortem:"LEGAL POSTMORTEM CLEAR",release:"APPROVE HANDOVER CLOSE",receipt:"HANDOVER",property:"PROPERTY COLLECT INVESTIGATE"
};
const text=(v:unknown):string=>v==null?"—":typeof v==="object"?Object.values(v).map(text).join(" · "):String(v);
export function CaseWorkspace({record:r,origin,begin,busy}:{record:RecordDetail;origin:string;begin:(name:string)=>void;busy:boolean}){
  const {t}=useTranslation();
  const user=useAuthStore(s=>s.profile);
  const [error,setError]=useState("");
  const d=r.data??{};
  const done=r.custody==="RELEASED";
  const sections=Object.keys(groups).filter(k=>{
    if(["family","verification","property","receipt","release"].includes(k))return !!r.property;
    if(k==="documents")return !!r.documents;
    return true;
  });
  const initial=origin==="unclaimed"?"family":origin;
  const [view,setView]=useState(sections.includes(initial)?initial:"summary");
  const title=(k:string)=>t("mortuary.tabs."+k);
  const ui=(k:string)=>t("mortuary.ui."+k);
  const value=(k:string)=>t("mortuary.values."+k,{defaultValue:label(k)});
  const meta:Record<string,Record<string,unknown>>={
    summary:{hospital:r.hospital,ward:r.ward,bed:r.bed_code,patient:r.full_name,number:r.patient_no,tag:r.tag,source:r.source,reference:r.source_ref,description:d.description,reported:formatTime(r.reported_at),correction:d.correction},
    patient:{patient:r.full_name,number:r.patient_no,age:r.age,gender:r.gender,hospital:r.hospital,admission:r.admission_no,consultant:r.consultant,clinician:r.clinician,guardian:r.guardian,emergencyContact:r.emergency_contact},
    ward:{admission:r.admission_no,department:r.department,ward:r.ward,room:r.room,bed:r.bed_code,dispatched:formatTime(r.dispatched_at),bedReady:formatTime(r.bed_ready_at)},
    confirmation:{clinician:r.clinician,reported:formatTime(r.reported_at),confirmed:formatTime(r.confirmed_at),deathTime:formatTime(r.death_at),place:d.place,registration:d.registration,cause:d.cause,clinicalRemarks:d.clinicalRemarks,medicoLegal:d.medicoLegal},
    incoming:{tag:r.tag,source:r.source,destination:d.destination,dispatched:formatTime(r.dispatched_at),arrival:formatTime(r.received_at)},
    storage:{location:r.location,status:r.slot_status,stored:formatTime(r.stored_at),alternative:d.alternative},
    family:{guardian:r.guardian,emergencyContact:r.emergency_contact,unclaimed:d.unclaimed},
    verification:{recipientName:d.recipientName,relationship:d.relationship,authority:d.authority,contact:d.contact,verifiedBy:d.verifiedBy,proof:d.proof},
    legal:{holdReason:d.holdReason,legalReference:d.legalReference,investigation:d.investigation,legalOfficer:d.legalOfficer,clearance:d.clearance,legalNotes:d.legalNotes},
    postmortem:{postmortem:d.postmortem,postmortemRecord:d.postmortemRecord},
    receipt:{reference:d.receipt,recipientName:d.recipientName,approver:d.approval,released:formatTime(r.released_at)}
  };
  const facts=(fields:Record<string,unknown>)=><dl>{Object.entries(fields).filter(([,v])=>v!=null&&v!=="").map(([k,v])=>
    <div key={k}><dt>{t("mortuary.fields."+k,{defaultValue:label(k)})}</dt><dd>{text(v)}</dd></div>)}</dl>;
  const checks:[string,boolean][]=[
    [title("confirmation"),r.clinical==="CONFIRMED"],[ui("identityCheck"),!!r.received_at&&!d.mismatch],
    [title("storage"),r.slot_status==="OCCUPIED"||done],[ui("policy"),done||!!r.reference],
    [title("documents"),!!r.reviewed||done],[ui("clearance"),!r.legal_hold&&r.clinical==="CONFIRMED"],
    ...(d.postmortem==="REQUIRED"?[[title("postmortem"),!!d.postmortemRecord] as [string,boolean]]:[]),
    [title("verification"),!!d.recipient],[t("mortuary.fields.authorityVerified"),!!d.recipient&&!!d.proof],
    [t("mortuary.fields.propertyReviewed"),!!d.propertyReviewed],[t("mortuary.actions.APPROVE"),!!d.approval&&r.release!=="PENDING"],
    ...(r.witnesses?[[t("mortuary.ui.witnessCount",{policy:r.reference,number:r.witnesses}),done] as [string,boolean]]:[]),
    [t("mortuary.fields.matched"),done],[t("mortuary.fields.accepted"),done],[title("receipt"),done&&!!d.receipt]
  ];
  const pending=r.work.filter(w=>!w.completed_at);
  const priority=["CONFIRM","CORRECT","DISPATCH","RECEIVE","STORE","HANDOVER","APPROVE","CLOSE","LEGAL","POSTMORTEM","CLEAR","CONTACT","VERIFY","DOCUMENTS","UPLOAD"];
  const reason=(k:string)=>{
    if(k==="DOCUMENTS"&&r.missing_docs?.length)return ui("required")+" · "+r.missing_docs.map(value).join(", ");
    if(k==="RECEIVE"&&d.mismatch)return ui("investigateFirst");
    if(k==="VERIFY"&&!r.documents?.some(doc=>doc.original&&doc.kind==="RECIPIENT_PROOF"))return ui("proofFirst");
    if(k==="POSTMORTEM"&&d.postmortem!=="REQUIRED")return ui("decisionFirst");
    if(k==="CLEAR"&&!r.documents?.some(doc=>doc.original&&doc.kind==="LEGAL_CLEARANCE"))return ui("clearanceFirst");
    if(["DOCUMENTS","CLEAR","ASSIGN_LEGAL"].includes(k)&&!r.reference)return t("mortuary.blocked");
    if(k==="CLEAR"&&(!d.legalReference||(d.postmortem==="REQUIRED"&&!d.postmortemRecord)))return ui("investigateFirst");
    if(k==="COLLECT"&&(r.legal_hold||!d.recipient))return ui("verifyFirst");
    return "";
  };
  const next=priority.find(k=>r.actions.includes(k)&&!reason(k)&&
    !(k==="STORE"&&r.custody==="STORED")&&!(k==="CONTACT"&&d.contacted)&&!(k==="VERIFY"&&d.recipient)&&!(k==="DOCUMENTS"&&r.reviewed)&&!(k==="LEGAL"&&d.legalReference)&&!(k==="POSTMORTEM"&&(d.postmortem!=="REQUIRED"||d.postmortemRecord)));
  const action=(name:string)=><div key={name}><Button variant={name===next?"primary":"outline"} disabled={busy||!!reason(name)} onClick={()=>begin(name)}>{t("mortuary.actions."+name)}</Button>{reason(name)&&<small>{reason(name)}</small>}</div>;
  const actions=r.actions.filter(k=>view==="summary"||groups[view]?.split(" ").includes(k)||(view==="verification"||view==="legal")&&k==="UPLOAD");
  const events=r.events.filter(e=>view==="history"||eventGroups[view]?.split(" ").includes(e.action));
  const docs=(r.documents??[]).filter(f=>view==="documents"||view==="receipt"&&f.kind==="BODY_HANDED_OVER");
  return <>
    <section className="mort-panel mort-case">
      <div className="mort-row"><h2>{r.case_no??t("mortuary.metrics.Confirmation")}</h2>
        <span>{value(r.clinical)} · {value(r.custody)} · {value(r.release)}</span>
        {r.legal_hold&&<strong className="mort-row text-danger"><Lock size={15}/>{t("mortuary.metrics.Legal hold")}</strong>}
        {next&&view!=="summary"&&!actions.includes(next)&&action(next)}</div>
      <small>{r.location??r.ward??r.source} · {r.custodian??r.clinician} · {title("tasks")} {pending.length} {r.overdue&&t("mortuary.metrics.Overdue")}</small>
      <select className="mort-case-select" aria-label={title("summary")} value={view} onChange={e=>setView(e.target.value)}>{sections.map(k=><option key={k} value={k}>{title(k)}</option>)}</select>
      <nav>{sections.map(k=><button key={k} aria-pressed={view===k} onClick={()=>setView(k)}>{title(k)}</button>)}</nav>
    </section>
    <section className="mort-panel"><h2>{title(view)}</h2>
      {meta[view]&&facts(meta[view])}
      {view==="summary"&&<>{!r.reference&&!r.closed_at&&<p className="help-strip p-3">{t("mortuary.blocked")}</p>}
        {r.work.map((w,i)=><p key={i}>{w.workflow} · {w.assignee??label(w.owner_role)} · {w.completed_at?ui("completed")+" "+formatTime(w.completed_at):ui("due")+" "+formatTime(w.due_at)}
          {w.escalated&&" · "+ui("escalated")}{w.evidence&&<small>{ui("evidence")} {w.evidence}</small>}</p>)}
        {pending.some(w=>w.workflow==="Bed cleaning")&&canAccessPath(user,"/wards/bed-board")&&<Link className="text-accent underline" to="/wards/bed-board">{t("mortuary.metrics.Bed cleaning")}</Link>}</>}
      {view==="release"&&<>
        <p>{r.reference??t("mortuary.blocked")} · {ui("required")} {r.required_docs?.map(value).join(", ")||"—"}</p>
        <progress className="w-full" max={checks.length} value={checks.filter(([,ok])=>ok).length}/>
        <div className="mort-checks">{checks.map(([caption,ok])=><div key={caption} className="mort-row">{ok?<CircleCheck size={17} className="text-accent"/>:<CircleDashed size={17}/>}<span>{caption}</span><small>{ok?ui("completed"):value("PENDING")}</small></div>)}</div>
        {!done&&!r.actions.includes("APPROVE")&&!r.actions.includes("HANDOVER")&&<p className="help-strip p-3">{r.legal_hold?t("mortuary.metrics.Legal hold"):!r.reference?t("mortuary.blocked"):ui("releaseNote")}</p>}
      </>}
      {view==="property"&&r.property?.map(item=><p key={item.id}>{item.description} · {item.location} · {item.seal} · {item.collected} / {item.quantity} {ui("collected")} {item.missing&&value("INVESTIGATING")}</p>)}
      {actions.length>0&&<div className="mort-row">{actions.map(action)}</div>}
      {error&&<p role="alert">{error}</p>}
      {docs.map(doc=><button key={doc.id} className="mort-list" onClick={()=>downloadEvidence(r.id,doc.id).catch(e=>setError(e.message))}>
        <strong className="mort-row"><FileDown size={15}/> {value(doc.kind)}</strong><span>v{doc.version}</span><span>{doc.original?ui("original"):ui("internal")}</span><span>{formatTime(doc.created_at)}</span>
      </button>)}
      {events.map((e,i)=><details key={i}><summary>{formatTime(e.created_at)} · {label(e.details?.event??e.action)} · {e.staff}</summary>{facts(e.details??{})}</details>)}
      {!events.length&&!docs.length&&!r.property?.length&&["documents","property","receipt","family","verification","postmortem"].includes(view)&&<p>{t("mortuary.empty")}</p>}
    </section>
  </>;
}
