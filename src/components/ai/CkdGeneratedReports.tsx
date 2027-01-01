import { useClinicText } from "../../i18n/clinicText";
import { useEffect, useLayoutEffect, useRef, useState } from "react";
import { ChevronDown, Download, Eye, FileText, History, Printer, RefreshCw, X } from "lucide-react";
import { Button } from "../ui/button";
import { DATA_MUTATED_EVENT } from "../../services/apiClient";
import {
  downloadGeneratedCkdReport, fetchGeneratedCkdPdf, generateCkdReport, getCkdReports,
  CKD_REPORT_PREVIEW, previewSavedCkdReport, getReportAssessment, type CkdArchivePage, type CkdArchiveRow
} from "../../services/aiCdssService";
import { apiDownload as downloadEvidence } from "../../services/apiClient";
import { CkdDoctorReview } from "./CkdDoctorReview";
import "./ckd-generated-reports.css";

const pageSize = 10;
const stamp = new Intl.DateTimeFormat("en-GB", {dateStyle:"medium", timeStyle:"short", timeZone:"Asia/Colombo"});
const when = (value:string) => stamp.format(new Date(value));
const message = (error:unknown) => error instanceof Error ? error.message : "Unable to retrieve this report.";
type PreviewRequest = Pick<CkdArchiveRow,"id"|"patientId"|"assessmentId">;
const isSummary = (row:CkdArchiveRow)=>row.fileName?.startsWith("govcare-ckd-summary-");
const reportType = (row:CkdArchiveRow)=>isSummary(row)?"Two-Page Clinical Summary":"Earlier CKD report";
type Modal =
  | {kind:"preview"|"print";row:CkdArchiveRow;blob:Blob}
  | {kind:"assessment";row:CkdArchiveRow;result:Awaited<ReturnType<typeof getReportAssessment>>}
  | {kind:"version";row:CkdArchiveRow};

function ReportDialog({modal,close,generate,actions}: {modal:Modal;actions:React.ReactNode;close:()=>void;generate:()=>void}) {
  const dialog = useRef<HTMLDialogElement>(null);
  const [url,setUrl] = useState("");
  const [printHelp,setPrintHelp] = useState(false);
  const pdf = "blob" in modal;
  useLayoutEffect(()=>{
    const element = dialog.current!;
    element.showModal();
    const src = "blob" in modal ? URL.createObjectURL(modal.blob) : "";
    setUrl(src);
    return ()=>{element.close(); if(src) URL.revokeObjectURL(src);};
  },[modal]);
  return <dialog ref={dialog} className={"ckd-archive-dialog"+(pdf?" is-pdf":"")} aria-labelledby="ckd-dialog-title"
    onCancel={event=>{event.preventDefault();close();}}>
    <header><div><h3 id="ckd-dialog-title">{modal.kind==="version"?"Generate new version":modal.kind==="assessment"?"Related CKD assessment":reportType(modal.row)}</h3>
      <small>Version {modal.row.version} · {when(modal.row.generatedAt)}</small></div>
      {modal.kind==="preview" && actions}
      <Button variant="ghost" aria-label="Close report" onClick={close}><X size={18}/></Button></header>
    {modal.kind==="preview" && !isSummary(modal.row) && <p role="status">This saved PDF keeps its original page count. New summaries use two pages.</p>}
    {modal.kind==="version" && <><p>Create a two-page summary from this saved assessment and the available clinical records? Previous versions stay unchanged.</p>
      <footer><Button variant="outline" onClick={close}>Cancel</Button><Button onClick={generate}>Generate 2-Page PDF</Button></footer></>}
    {modal.kind==="assessment" && <dl>
      <dt>Assessment</dt><dd>{modal.result.predictionId}</dd>
      <dt>Recorded</dt><dd>{when(modal.result.createdAt)}</dd>
      <dt>Risk category</dt><dd>{modal.result.riskCategory.replaceAll("_"," ")}</dd>
      <dt>Saved screening score</dt><dd>{(modal.result.probability*100).toFixed(1)}%</dd>
      <dt>Model</dt><dd>{modal.result.modelVersion}</dd>
      <dt>Review status</dt><dd>{modal.result.reviewStatus.replaceAll("_"," ")}</dd>
    </dl>}
    {printHelp && <p role="status">If the print dialog did not open, use the PDF viewer’s Print command.</p>}
    {url && <iframe src={url} title="Saved CKD report" onLoad={event=>{
      if(modal.kind!=="print")return;
      setPrintHelp(true);
      try {event.currentTarget.contentWindow?.print();} catch { /* Viewer toolbar remains available. */ }
    }}/>}
  </dialog>;
}

// The workspace keys this component by patient and user to discard all previous state synchronously.
export function CkdGeneratedReports({patientId}:{patientId:string}) {
  const tr = useClinicText();
  const [open,setOpen] = useState(false);
  const [filters,setFilters] = useState<Record<string,string>>({});
  const [page,setPage] = useState(1);
  const [revision,setRevision] = useState(0);
  const [data,setData] = useState<CkdArchivePage>();
  const [loading,setLoading] = useState(true);
  const [loadError,setLoadError] = useState("");
  const [busy,setBusy] = useState("");
  const [notice,setNotice] = useState("");
  const [error,setError] = useState("");
  const [modal,setModal] = useState<Modal>();
  const pending = useRef<PreviewRequest|null>(null);
  const running = useRef<AbortController|null>(null);
  const form = useRef<HTMLFormElement>(null);
  const refresh = ()=>setRevision(v=>v+1);
  useLayoutEffect(()=>()=>{
    running.current?.abort();
  },[]);
  useEffect(()=>{
    const listener = (event:Event)=>{
      const path = (event as CustomEvent<{path?:string}>).detail?.path;
      if(path?.startsWith("/api/ai-cdss/ckd/assessments/") && path.endsWith("/report"))refresh();
    };
    const preview = (event:Event)=>{
      const request=(event as CustomEvent<PreviewRequest>).detail;
      if(request?.patientId!==patientId || !request.id || !request.assessmentId)return;
      form.current?.reset();
      setOpen(true);
      apply({assessmentId:request.assessmentId});
      pending.current=request;
    };
    window.addEventListener(CKD_REPORT_PREVIEW,preview);
    window.addEventListener(DATA_MUTATED_EVENT,listener);
    return ()=>{
      window.removeEventListener(DATA_MUTATED_EVENT,listener);
      window.removeEventListener(CKD_REPORT_PREVIEW,preview);
    };
  },[patientId]);
  useEffect(()=>{
    const controller = new AbortController();
    const {signal} = controller;
    setLoading(true); setLoadError("");
    getCkdReports(patientId,{...filters,page:String(page),size:String(pageSize)},signal)
      .then(result=>{
        if(signal.aborted)return;
        setData(result);
        const request=pending.current;
        if(request && request.assessmentId===filters.assessmentId) {
          pending.current=null;
          const row=result.items.find(item=>item.id===request.id && item.assessmentId===request.assessmentId);
          if(row && !isSummary(row))setError("The server returned an earlier report format. Refresh the Spring API before generating a two-page summary.");
          else if(row && result.canRead && !running.current) void view(row,"preview");
          else setNotice("Report saved. Check Report History for available actions.");
        }
        if(page>1 && !result.items.length)setPage(1);
      })
      .catch(e=>{if(!signal.aborted){setData(undefined);setLoadError(message(e));}})
      .finally(()=>{if(!signal.aborted)setLoading(false);});
    return ()=>controller.abort();
  },[patientId,filters,page,revision]);

  function apply(next:Record<string,string>) {
    pending.current=null;setPage(1);setFilters(next);setNotice("");setError("");
  }
  async function run(label:string,row:CkdArchiveRow,operation:(signal:AbortSignal)=>Promise<void>) {
    if(running.current || row.patientId!==patientId)return;
    const controller = new AbortController();
    running.current=controller;
    setError("");setNotice("");setBusy(label);
    try {await operation(controller.signal);}
    catch(e){if(!controller.signal.aborted)setError(message(e));}
    finally {running.current=null;if(!controller.signal.aborted)setBusy("");}
  }
  const view = (row:CkdArchiveRow,kind:"preview"|"print")=>run("Opening PDF…",row,async signal=>{
    const blob=await fetchGeneratedCkdPdf(row,signal,kind);
    signal.throwIfAborted();
    setModal({kind,row,blob});
  });
  function generate(row:CkdArchiveRow) {
    setModal(undefined);
    void run("Saving new version…",row,async signal=>{
      const saved=await generateCkdReport(row.assessmentId,signal,{baseReportId:row.id});
      signal.throwIfAborted();
      if(saved.patientId!==patientId || saved.assessmentId!==row.assessmentId)throw new Error("Unable to verify the new report.");
      previewSavedCkdReport(saved);
      setNotice("Version "+saved.version+" saved. Previous PDFs remain available.");
    });
  }
  const download = (row:CkdArchiveRow)=>run("Downloading…",row,async signal=>{
    await downloadGeneratedCkdReport(row,signal);
    if(!signal.aborted)setNotice("PDF download started.");
  });
  const pages = Math.max(1,Math.ceil((data?.matched??0)/pageSize));
  const disabled = !!busy || loading;
  return <section className="ckd-archive" aria-label="CKD generated reports">
    <Button variant="outline" aria-expanded={open} aria-controls="ckd-archive-content" onClick={()=>setOpen(v=>!v)}>
      <FileText size={16}/> Generated Reports <span className="ckd-archive-count">{data?.total??(loading?"…":"!")}</span>
      <ChevronDown aria-hidden size={15} className={open?"rotate-180":""}/>
    </Button>
    <div id="ckd-archive-content" hidden={!open}>
      <header><div><h3>{filters.assessmentId?"Version history":"Report History"}</h3>
        <small>Generated reports only · Sri Lanka time</small></div>
        <Button variant="ghost" disabled={disabled} onClick={refresh}><RefreshCw size={15}/> Refresh</Button>
      </header>
      {filters.assessmentId && <Button variant="outline" onClick={()=>{form.current?.reset();apply({});}}>All reports</Button>}
      <form ref={form} onSubmit={event=>{
        event.preventDefault();
        const next:Record<string,string>={};
        new FormData(event.currentTarget).forEach((value,key)=>{if(value)next[key]=String(value);});
        if(next.from && next.to && next.to<next.from){setError("Choose an end date on or after the start date.");return;}
        if(filters.assessmentId)next.assessmentId=filters.assessmentId;
        apply(next);
      }}>
        <label>Report ID<input name="reportUuid" type="search" placeholder="Full or partial ID" maxLength={150}/></label>
        <label>Generated from<input name="from" type="date"/></label>
        <label>To<input name="to" type="date"/></label>
        <label>Sort by<select name="sort"><option value="">Newest first</option><option value="oldest">Oldest first</option>
          <option value="assessment">Assessment date</option><option value="version">Highest version</option></select></label>
        <Button type="submit" disabled={disabled}>Apply</Button>
        <Button variant="outline" disabled={disabled} onClick={()=>{form.current?.reset();apply({});}}>Clear</Button>
        <details><summary>More filters</summary><div>
          <label>Hospital<input type="search" name="hospital" maxLength={150}/></label>
          <label>Generated by<input type="search" name="generatedBy" maxLength={150}/></label>
          <label>Report type<select name="reportType"><option value="">All types</option><option value="CKD_AI_PDF">CKD assessment PDF</option></select></label>
          <label>Assessment date<input type="date" name="assessmentDate"/></label>
          <label><input type="checkbox" name="latest" value="true"/> Latest version only</label>
          <label><input type="checkbox" name="recent" value="true"/> Last 7 days</label>
        </div></details>
      </form>
      {(error||loadError) && <p role="alert">{error||loadError}</p>}
      {(loading||busy||notice) && <p role="status">{busy||(loading?"Loading saved reports…":notice)}</p>}
      {!loading && data && (data.items.length===0 ? <p>{data.total?"No reports match these filters.":"No CKD PDFs have been generated for this patient yet."}</p> :
        <><div className="ckd-archive-scroll"><table aria-label="Saved CKD reports">
          <thead><tr>{["Report ID","Assessment date","Report type","Generated","Generated by","Hospital","Version","Status","Actions"].map(name=><th key={name}>{name}</th>)}</tr></thead>
          <tbody>{data.items.map(row=><tr key={row.id}>
            <td data-label="Report ID"><code>{row.reportUuid}</code></td>
            <td data-label="Assessment date">{when(row.assessmentDate)}</td>
            <td data-label="Report type">{reportType(row)}</td>
            <td data-label="Generated">{when(row.generatedAt)}</td>
            <td data-label="Generated by">{row.generatedBy}</td><td data-label="Hospital">{row.hospital}</td>
            <td data-label="Version">v{row.version}{row.position===1 && <small> · Latest</small>}</td>
            <td data-label="Status">{row.documentStatus.replaceAll("_"," ")}</td>
            <td><div className="ckd-report-actions">
              {data.canRead && <button disabled={disabled} title="Preview Report" aria-label="Preview Report" onClick={()=>void view(row,"preview")}><Eye size={17}/></button>}
              {data.canDownload && <button disabled={disabled} title="Download PDF" aria-label="Download PDF" onClick={()=>void download(row)}><Download size={17}/></button>}
              {data.canDownload && isSummary(row) && <button disabled={disabled} onClick={()=>void run("Downloading evidence…",row,async signal=>{
                const {blob,filename}=await downloadEvidence("/api/ai-cdss/ckd/assessments/reports/"+encodeURIComponent(row.id)+"/appendix")
                if(signal.aborted)return
                const link=document.createElement("a")
                link.href=URL.createObjectURL(blob)
                link.download=filename
                link.click()
                setTimeout(()=>URL.revokeObjectURL(link.href),1500)
              })}>{tr("Evidence PDF")}</button>}
              {data.canPrint && <button disabled={disabled} title="Print PDF" aria-label="Print PDF" onClick={()=>void view(row,"print")}><Printer size={17}/></button>}
              {data.canDoctorReview && row.position===1 && <CkdDoctorReview patientId={patientId} assessmentId={row.assessmentId} disabled={disabled}/>}
              {data.canAssess && <button disabled={disabled} onClick={()=>void run("Loading assessment…",row,async signal=>{
                const result=await getReportAssessment(row,signal);if(!signal.aborted)setModal({kind:"assessment",row,result});
              })}>Assessment</button>}
              {!filters.assessmentId && <button disabled={disabled} onClick={()=>{form.current?.reset();apply({assessmentId:row.assessmentId});}}><History size={14}/> Report History</button>}
              {data.canGenerate && row.position===1 && <button disabled={disabled} onClick={()=>setModal({kind:"version",row})}>Generate 2-Page PDF</button>}
            </div></td>
          </tr>)}</tbody>
        </table></div>
        <footer><small>{data.matched} reports · Page {page} of {pages}</small>
          <Button variant="outline" disabled={disabled||page<=1} onClick={()=>setPage(page-1)}>Previous</Button>
          <Button variant="outline" disabled={disabled||page>=pages} onClick={()=>setPage(page+1)}>Next</Button></footer></>)}
    </div>
    {modal && <ReportDialog modal={modal} close={()=>setModal(undefined)} generate={()=>generate(modal.row)} actions={<>
      {data?.canDoctorReview && modal.row.position===1 && <CkdDoctorReview patientId={patientId} assessmentId={modal.row.assessmentId} disabled={disabled}/>}
      {data?.canGenerate && modal.row.position===1 && !isSummary(modal.row) &&
        <Button disabled={disabled} onClick={()=>setModal({kind:"version",row:modal.row})}>Generate 2-Page PDF</Button>}
      {data?.canDownload && <Button disabled={disabled} onClick={()=>void download(modal.row)}><Download size={16}/> Download PDF</Button>}
      {data?.canPrint && <Button variant="outline" disabled={disabled} onClick={()=>void view(modal.row,"print")}><Printer size={16}/> Print</Button>}
      {error && <span role="alert">{error}</span>}
    </>}/>}
  </section>;
}
