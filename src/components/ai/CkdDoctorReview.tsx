import { useEffect, useId, useRef, useState } from "react";
import { ClipboardCheck } from "lucide-react";
import { Button } from "../ui/button";
import { ckdDoctorReview, type CkdDoctorReviewState } from "../../services/aiCdssService";
import "./ckd-generated-reports.css";

const stamp = (value:string)=> new Date(value).toLocaleString("en-GB",{timeZone:"Asia/Colombo",dateStyle:"medium",timeStyle:"short"});

export function CkdDoctorReview({patientId,assessmentId,disabled=false}:{
  patientId:string; assessmentId:string; disabled?:boolean
}){
  const title=useId();
  const dialog=useRef<HTMLDialogElement>(null);
  const operation=useRef<AbortController|null>(null);
  const [record,setRecord]=useState<CkdDoctorReviewState>();
  const [confirmed,setConfirmed]=useState(false);
  const [busy,setBusy]=useState(false);
  const [error,setError]=useState("");
  const current=record?.patientId===patientId && record.assessmentId===assessmentId ? record:undefined;
  const pending=current?.status==="AWAITING_REVIEW";
  useEffect(()=>{
    const node=dialog.current;
    return ()=>{operation.current?.abort();operation.current=null;node?.close();};
  },[patientId,assessmentId]);
  async function request(save:boolean){
    if(operation.current || disabled || (save && (!pending || !confirmed)))return;
    const controller=new AbortController();
    operation.current=controller;
    setBusy(true);setError("");setConfirmed(false);
    if(!save){setRecord(undefined);dialog.current?.showModal();}
    try {
      const state=await ckdDoctorReview(patientId,assessmentId,save,controller.signal);
      if(!controller.signal.aborted)setRecord(state);
    }catch(err){
      if(controller.signal.aborted)return;
      setRecord(undefined);
      setError(err instanceof Error?err.message:"Review unavailable. Close and reopen the review.");
    }finally{
      if(!controller.signal.aborted){operation.current=null;setBusy(false);}
    }
  }
  return <>
    <Button type="button" variant="outline" disabled={disabled||busy} onClick={()=>void request(false)}>
      <ClipboardCheck size={16}/>{current?.status==="REVIEWED"?"View doctor review":"Doctor review"}
    </Button>
    <dialog className="ckd-archive-dialog ckd-doctor-review" ref={dialog} aria-labelledby={title}
      onCancel={event=>{if(busy)event.preventDefault();}}>
      <header><h3 id={title}>Doctor review of CKD assessment</h3></header>
      {busy && <p role="status">{current?"Saving review…":"Loading assessment…"}</p>}
      {error && <p role="alert">{error}</p>}
      {current && <>
        <dl>
          <dt>Assessment</dt><dd>{stamp(current.assessedAt)} SLST</dd>
          <dt>Reference</dt><dd>{current.assessmentId}</dd>
          <dt>Review band</dt><dd>{current.riskBand?.replaceAll("_"," ")||"Unavailable"}</dd>
          <dt>Suggested coding</dt><dd>{[current.stage,current.suggestedCode].filter(Boolean).join(" · ")||"Not recorded"}</dd>
          <dt>Review status</dt><dd role="status">{current.status.replaceAll("_"," ")}</dd>
          {current.reviewedAt && <><dt>Reviewed by</dt><dd>{current.reviewedBy||"Doctor"} · {stamp(current.reviewedAt)} SLST</dd></>}
        </dl>
        {pending ? <>
          <p>This records your review of the saved assessment. The suggested code, individual risk decisions and existing PDFs stay unchanged.</p>
          <label><input type="checkbox" checked={confirmed} disabled={busy} onChange={e=>setConfirmed(e.target.checked)}/> I have reviewed the assessment, related risks and source findings.</label>
        </> : <p>Generate a new PDF version to include this review. Earlier versions keep their original status.</p>}
      </>}
      <footer><Button type="button" variant="outline" disabled={busy} onClick={()=>dialog.current?.close()}>Close</Button>
        {pending && <Button type="button" disabled={busy||!confirmed||disabled} onClick={()=>void request(true)}>Mark as reviewed</Button>}
      </footer>
    </dialog>
  </>;
}
