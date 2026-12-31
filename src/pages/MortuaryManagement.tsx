import { useEffect, useRef, useState } from "react";
import { useLocation, useSearchParams } from "react-router-dom";
import { useTranslation } from "react-i18next";
import { ArrowLeft, FileDown, RefreshCw, ShieldCheck } from "lucide-react";
import { PageTransition } from "../components/motion/PageTransition";
import { Button } from "../components/ui/button";
import { CaseAction, definitions, type Operation } from "../components/mortuary/CaseAction";
import { caseDetail, commit, downloadEvidence, elapsed, formatTime, label, register,
  type RecordDetail, type Register, type Values } from "../services/mortuaryService";
import { useAuthStore } from "../stores/authStore";
import "./mortuary.css";

const tabs:Values={overview:"Overview",incoming:"Incoming transfers",register:"Mortuary register",storage:"Storage board",
  documents:"Documentation",legal:"Police / JMO",family:"Family & recipients",property:"Property register",
  release:"Release & handover",tasks:"Task monitor",history:"Reports & history"};
const defaults:Values={incoming:"In transit",legal:"Legal hold",documents:"Documents",release:"Awaiting collection",history:"All"};
const text=(v:unknown):string=>v==null?"—":typeof v==="object"?Object.values(v).map(text).join(" · "):String(v);
const failure=(e:unknown)=>e instanceof Error?e.message:"Unable to load records.";

export function MortuaryManagement(){
  const user=useAuthStore(s=>s.profile);
  return <Workspace key={user?.id+":"+user?.hospitalId}/>;
}
function Workspace(){
  const {t}=useTranslation();
  const role=useAuthStore(s=>s.profile?.role);
  const [params,setParams]=useSearchParams();
  const location=useLocation();
  const id=params.get("case")??"";
  const [tab,setTab]=useState(params.get("tab")??(params.has("status")?"register":"overview"));
  const [filters,setFilters]=useState<Values>({status:params.get("status")||"All"});
  const [page,setPage]=useState(0);
  const [cycle,setCycle]=useState(0);
  const [data,setData]=useState<Register>();
  const [item,setItem]=useState<RecordDetail>();
  const [op,setOp]=useState<Operation>();
  const [error,setError]=useState("");
  const [notice,setNotice]=useState("");
  const [busy,setBusy]=useState(false);
  const [loading,setLoading]=useState(false);
  const [slotFilter,setSlotFilter]=useState("");
  const [slotStatus,setSlotStatus]=useState("");
  const attempted=useRef(false);
  const record=item?.id===id?item:undefined;
  const refresh=()=>setCycle(n=>n+1);
  const ui=(key:string)=>t("mortuary.ui."+key);
  const valueLabel=(key:string)=>t("mortuary.values."+key,{defaultValue:label(key)});
  const metric=(key:string)=>t("mortuary.metrics."+key,{defaultValue:key});
  useEffect(()=>{
    const a=new AbortController();
    setLoading(true);setError("");
    Promise.all([register({...filters,page:String(page)},a.signal),id?caseDetail(id,a.signal):undefined])
      .then(([list,row])=>{
        if(a.signal.aborted)return;
        setData(list);setItem(row);
        if(list.canReport && params.has("report") && !attempted.current){
          attempted.current=true;setOp({...location.state,name:"REPORT"});
        }
      })
      .catch(e=>{if(!a.signal.aborted){setError(failure(e));setItem(undefined);setData(undefined);}})
      .finally(()=>{if(!a.signal.aborted)setLoading(false);});
    return ()=>a.abort();
  },[id,filters,page,cycle]);
  function go(key:string,status=defaults[key]??"All"){
    setTab(key);setParams({tab:key});setFilters({status});setPage(0);setError("");setNotice("");setOp(undefined);
  }
  function openCase(value:string){
    setParams({case:value,tab});setNotice("");setError("");window.scrollTo(0,0);
  }
  function begin(operation:Operation){setOp(operation);setError("");setNotice("");}
  async function save(v:Values){
    if(busy)return;
    setBusy(true);setError("");
    try{
      const response=await commit(v);
      setOp(undefined);
      if(response.case_id&&!v.action.startsWith("SLOT"))openCase(response.case_id);
      setNotice(t("mortuary.saved"));refresh();
    }catch(e){
      if((e as {status?:number}).status===409){
        setOp(undefined);setNotice(failure(e));refresh();
      }else setError(failure(e));
    }
    finally{setBusy(false);}
  }
  const slots=data?.slots??[];
  const count=data?.metrics[filters.status]??0;
  const actions=record?.actions??[];
  const title=(key:string)=>t("mortuary.tabs."+key,{defaultValue:tabs[key]});
  const actionButton=(name:string)=><Button key={name} variant={["CONFIRM","HANDOVER","DISPATCH"].includes(name)?"primary":"outline"}
    onClick={()=>begin({name})} disabled={busy||loading}>{t("mortuary.actions."+name,{defaultValue:definitions[name][0]})}</Button>;
  return <PageTransition><div className="mort space-y-4">
    <header className="page-hero flex flex-wrap items-center justify-between gap-3">
      <div><p className="flex items-center gap-2 text-sm font-semibold text-accent"><ShieldCheck size={17}/> {t("mortuary.restricted")}</p>
        <h1 className="mt-1 text-2xl font-bold">{t("mortuary.title")}</h1></div>
      <div className="mort-row">{data?.canReport&&!id&&actionButton("REPORT")}
        <Button variant="outline" disabled={busy||loading} onClick={refresh}><RefreshCw size={16}/>{t("mortuary.refresh")}</Button></div>
    </header>
    <nav aria-label={t("mortuary.title")}>{Object.keys(tabs).filter(key=>(key!=="storage"||data?.slots)&&
      (!data?.monitor||!["documents","family","property","release"].includes(key))).map(key=>
      <button key={key} aria-pressed={key===tab} onClick={()=>go(key)}>{title(key)}</button>)}</nav>
    {error&&!op&&<p role="alert">{error}</p>}
    {(notice||loading)&&<p role="status">{loading?t("mortuary.loading"):notice}</p>}
    {id&&<Button variant="ghost" onClick={()=>go(tab,filters.status)}><ArrowLeft size={16}/>{t("mortuary.back")}</Button>}
    {data&&!id&&<>
      {tab==="overview"&&<section className="mort-grid">
        {Object.entries(data.metrics).filter(([k])=>k!=="All").map(([k,n])=>
          <button key={k} onClick={()=>go("register",k)}><span>{metric(k)}</span><strong>{n}</strong></button>)}
        {data.slots&&<button onClick={()=>{setSlotStatus("AVAILABLE");go("storage");}}><span>{metric("Available slots")}</span><strong>{slots.filter(s=>s.status==="AVAILABLE").length}</strong></button>}
      </section>}
      {tab==="tasks"?<section className="mort-panel"><h2>{title(tab)}</h2>
        {!data.tasks.length&&<p>{t("mortuary.empty")}</p>}
        {data.tasks.map(task=><div className="mort-list" key={task.id}><Button variant="outline" onClick={()=>openCase(task.case_id)}>
          <strong>{task.workflow}</strong></Button><span>{task.case_no??metric("Confirmation")}</span>
          <span>{task.assignee??label(task.owner_role)} · {task.priority}</span>
          <span className={task.overdue?"text-danger":""}>{task.escalated?ui("escalated")+" · ":task.overdue?metric("Overdue")+" · ":""}{elapsed(task.created_at)} · {ui("due")} {formatTime(task.due_at)}
            {!task.assignee && task.owner_role===role && <Button variant="outline" disabled={busy} onClick={()=>void save({caseId:task.case_id,action:"CLAIM",taskId:task.id,confirmed:"true",requestId:crypto.randomUUID()})}>{ui("claim")}</Button>}
          </span>
        </div>)}</section>:tab==="storage"?<section className="mort-panel">
          <div className="mort-row"><h2>{title(tab)} · {slots.length}</h2>{data.canManage&&actionButton("SLOT_CREATE")}</div>
          <div className="mort-row"><input type="search" aria-label={t("mortuary.fields.location")} placeholder={ui("location")} value={slotFilter} onChange={e=>setSlotFilter(e.target.value)}/>
            <select aria-label={t("mortuary.status")} value={slotStatus} onChange={e=>setSlotStatus(e.target.value)}><option value="">{ui("allLocations")}</option>
            {["AVAILABLE","OCCUPIED","RESERVED","CLEANING","MAINTENANCE","OUT_OF_SERVICE","RESTRICTED"].map(s=><option key={s} value={s}>{valueLabel(s)} ({slots.filter(x=>x.status===s).length})</option>)}</select></div>
          <div className="mort-grid">{slots.filter(s=>(!slotStatus||s.status===slotStatus)&&s.location.toLowerCase().includes(slotFilter.toLowerCase())).map(s=>
            <article key={s.id}><small>{s.hospital}</small><h3>{s.location}</h3><p>{valueLabel(s.status)} {s.restricted?"· "+valueLabel("RESTRICTED"):""} · {elapsed(s.updated_at)}</p>
            {s.case_id?<Button variant="outline" onClick={()=>openCase(s.case_id!)}>{s.case_no}</Button>:data.canManage&&
              <Button variant="outline" onClick={()=>begin({name:"SLOT_STATUS",slot:s})}>{s.status==="CLEANING"?ui("clean"):t("mortuary.actions.SLOT_STATUS")}</Button>}</article>)}</div>
          {!slots.length&&<p>{ui("noLocations")}</p>}
        </section>:<section className="mort-panel">
          <h2>{title(tab==="overview"?"register":tab)} · {count}</h2>
          <form key={tab+filters.status} className="mort-filters" onSubmit={e=>{e.preventDefault();setPage(0);setFilters(Object.fromEntries(new FormData(e.currentTarget)) as Values);}}>
            <label>{t("mortuary.search")}<input type="search" name="q" defaultValue={filters.q} placeholder={ui("search")}/></label>
            <label>{t("mortuary.status")}<select name="status" defaultValue={filters.status}>{Object.keys(data.metrics).map(k=><option key={k} value={k}>{metric(k)}</option>)}</select></label>
            {["hospital","ward","officer","from","to"].map(k=><label key={k}>{t("mortuary.fields."+k,{defaultValue:label(k)})}<input type={["from","to"].includes(k)?"date":"search"} name={k} defaultValue={filters[k]}/></label>)}
            <Button type="submit">{t("mortuary.apply")}</Button>
            <Button variant="ghost" onClick={e=>{e.currentTarget.form?.querySelectorAll("input").forEach(field=>field.value="");go(tab,"All");}}>{t("mortuary.clear")}</Button>
          </form>
          {data.items.map(row=><button className="mort-list" key={row.id} onClick={()=>openCase(row.id)}>
            <span><strong>{row.case_no??metric("Confirmation")}</strong><small>{formatTime(row.reported_at)}</small></span>
            <span>{row.full_name??row.admission_no??row.source}<small>{row.hospital} · {row.ward??row.source} {row.bed_code}</small></span>
            <span>{row.closed_at?metric("Closed"):row.clinical==="REPORTED"?metric("Confirmation"):row.custody==="WARD"?metric("Awaiting transfer"):valueLabel(row.custody)}
              <small>{row.location??row.clinician} {row.stored_at&&elapsed(row.stored_at)}</small></span>
            <span className={row.legal_hold||row.overdue?"text-danger":"text-accent"}>{row.legal_hold?metric("Legal hold"):valueLabel(row.release)} {row.overdue&&" · "+metric("Overdue")}</span>
          </button>)}
          {!data.items.length&&<p>{t("mortuary.empty")}</p>}
          {count>20&&<footer><Button variant="outline" disabled={!page} onClick={()=>setPage(n=>n-1)}>{ui("previous")}</Button>
            {page+1} / {Math.ceil(count/20)}<Button disabled={(page+1)*20>=count} onClick={()=>setPage(n=>n+1)}>{ui("next")}</Button></footer>}
        </section>}
    </>}
    {record&&<>
      <section className="mort-panel">
        <div className="mort-row"><h2>{record.case_no??metric("Confirmation")}</h2>
          <b>{valueLabel(record.clinical)} · {valueLabel(record.custody)} · {valueLabel(record.release)}</b>
          {record.legal_hold&&<strong className="text-danger">{metric("Legal hold")}</strong>}</div>
        <dl>{Object.entries({patient:record.full_name,number:record.patient_no,age:record.age,gender:record.gender,hospital:record.hospital,
          department:record.department,ward:record.ward,room:record.room,bed:record.bed_code,admission:record.admission_no,consultant:record.consultant,
          clinician:record.clinician,custodian:record.custodian,location:record.location,source:record.source,reference:record.source_ref,
          tag:record.tag,emergencyContact:record.emergency_contact,guardian:record.guardian,reported:formatTime(record.reported_at),
          confirmed:formatTime(record.confirmed_at),deathTime:formatTime(record.death_at),...record.data}).filter(([k,v])=>v!=null&&v!==""&&k!=="documents")
          .map(([k,v])=><div key={k}><dt>{t("mortuary.fields."+k,{defaultValue:label(k)})}</dt><dd>{text(v)}</dd></div>)}</dl>
        {!record.closed_at&&record.clinical==="CONFIRMED"&&<div className="help-strip p-3">
          {record.reference?<p>{t("mortuary.ui.witnessCount",{policy:record.reference,number:record.witnesses})} · {ui("required")} {record.required_docs?.map(valueLabel).join(", ")||"—"}</p>:
            <p>{t("mortuary.blocked")}</p>}
          {record.data&&<p>{ui("recipient")} {record.data.recipient?ui("verified"):valueLabel("PENDING")} · {title("documents")} {record.data.documents?ui("reviewed"):valueLabel("PENDING")} · {metric("Legal hold")} {record.legal_hold?ui("active"):ui("absent")}</p>}
        </div>}
      </section>
      {Object.keys(tabs).map(k=>{
        const group=actions.filter(name=>definitions[name]?.[1]===k);
        if(!group.length)return null;
        return <section className="mort-panel" key={k}><h3>{title(k)}</h3><div className="mort-row">{group.map(actionButton)}</div></section>;
      })}
      {record.property?.length? <section className="mort-panel"><h3>{title("property")}</h3>
        {record.property.map(i=><p key={i.id}>{i.description} · {i.location} · {i.seal} · {i.collected} / {i.quantity} {ui("collected")} {i.missing&&"· "+valueLabel("INVESTIGATING")}</p>)}</section>:null}
      {record.documents?.length?<section className="mort-panel"><h3>{title("documents")}</h3>
        {record.documents.map(doc=><button key={doc.id} className="mort-list" onClick={()=>downloadEvidence(id,doc.id).catch(e=>setError(failure(e)))}>
          <strong><FileDown size={15}/> {valueLabel(doc.kind)}</strong><span>v{doc.version}</span><span>{doc.original?ui("original"):ui("internal")}</span><span>{formatTime(doc.created_at)}</span>
        </button>)}</section>:null}
      <section className="mort-panel"><h3>{title("tasks")}</h3>
        {record.work?.map((job,i)=><p key={i}>{job.workflow} · {job.assignee??label(job.owner_role)} · {job.completed_at?ui("completed")+" "+formatTime(job.completed_at):ui("due")+" "+formatTime(job.due_at)}
          {job.escalated?" · "+ui("escalated"):""}{job.evidence&&<small>{ui("evidence")} {job.evidence}</small>}</p>)}</section>
      <section className="mort-panel"><h3>{title("history")}</h3>
        {record.events.map((event,i)=><details key={i}><summary>{formatTime(event.created_at)} · {label(event.details?.event??event.action)} · {event.staff}</summary>
          <dl>{Object.entries(event.details??{}).map(([k,v])=><div key={k}><dt>{t("mortuary.fields."+k,{defaultValue:label(k)})}</dt><dd>{text(v)}</dd></div>)}</dl></details>)}</section>
    </>}
    {op&&data&&<CaseAction op={op} record={record} register={data} save={save} busy={busy} error={error} cancel={()=>{setError("");setOp(undefined);}}/>}
  </div></PageTransition>;
}
