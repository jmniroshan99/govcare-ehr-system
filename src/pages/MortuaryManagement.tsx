import { useEffect, useRef, useState } from "react";
import { useLocation, useSearchParams, Link } from "react-router-dom";
import { useTranslation } from "react-i18next";
import { ArrowLeft, ChevronRight, RefreshCw, ShieldCheck, ScanLine, LayoutGrid, List, Clock, Lock } from "lucide-react";
import { PageTransition } from "../components/motion/PageTransition";
import { Button } from "../components/ui/button";
import { CaseAction, type Operation } from "../components/mortuary/CaseAction";
import { allowedTabs, sections } from "../components/mortuary/MortuaryNav";
import { Settings, Reports, Storage } from "../components/mortuary/Operations";
import { CaseWorkspace } from "../components/mortuary/CaseWorkspace";
import { caseDetail, commit, elapsed, formatTime, label, register, type RecordDetail, type Register, type Values } from "../services/mortuaryService";
import { useAuthStore } from "../stores/authStore";
import {canAccessPath} from "../lib/roleAccess";
import "./mortuary.css";

const defaults:Values={report:"Reported today",confirmation:"Confirmation",incoming:"In transit",legal:"Legal hold",postmortem:"Post-mortem",
  documents:"Documents",family:"Recipient",property:"Property",release:"Ready for review",unclaimed:"Unclaimed"};
const queues=["open","mine","unassigned","today","overdue","approval","legal","documents","collection","cleaning","completed"];
const stages=["Confirmation","Awaiting transfer","In transit","Received","Stored","Documents","Recipient","Ready for review","Awaiting collection","Released","Closed"];
const failure=(e:unknown)=>e instanceof Error?e.message:"Unable to load records.";

export function MortuaryManagement(){
  const user=useAuthStore(s=>s.profile);
  return <Workspace key={user?.id+":"+user?.hospitalId+":"+user?.role}/>;
}
function Workspace(){
  const {t}=useTranslation();
  const user=useAuthStore(s=>s.profile);
  const tabs=allowedTabs(user);
  const [params,setParams]=useSearchParams();
  const location=useLocation();
  const requested=params.get("tab")??(params.has("status")?"register":"overview");
  const tab=tabs.includes(requested)?requested:"overview";
  const id=params.get("case")??"";
  const queue=params.get("queue")??"open";
  const status=params.get("status")??defaults[tab]??"All";
  const page=Math.max(0,Number.parseInt(params.get("page")??"0",10)||0);
  const [cycle,setCycle]=useState(0);
  const [data,setData]=useState<Register>();
  const [item,setItem]=useState<RecordDetail>();
  const [op,setOp]=useState<Operation>();
  const [error,setError]=useState("");
  const [notice,setNotice]=useState("");
  const [busy,setBusy]=useState(false);
  const [loading,setLoading]=useState(false);
  const [cards,setCards]=useState(false);
  const [quickCase,setQuickCase]=useState("");
  const [updated,setUpdated]=useState("");
  const [filters,setFilters]=useState<Values>({});
  const attempted=useRef("");
  const input=useRef<HTMLInputElement>(null);
  const record=item?.id===id?item:undefined;
  const refresh=()=>setCycle(n=>n+1);
  const metric=(key:string)=>t("mortuary.metrics."+key,{defaultValue:key});
  const ui=(key:string)=>t("mortuary.ui."+key);
  const title=(key:string)=>t("mortuary.tabs."+key);
  const value=(key:string)=>t("mortuary.values."+key,{defaultValue:label(key)});
  const facility=params.get("facility")||filters.facility||"";
  const applied:Values={facility};
  if(!["storage","cleaning","settings"].includes(tab)){
    for(const field of ["department","ward","from","to",...(tab==="reports"?[]:["q","officer","location"])])
      if(filters[field])applied[field]=filters[field];
  }
  const query=JSON.stringify({...applied,tab,queue,status,page:String(page)});
  useEffect(()=>{
    const a=new AbortController();
    setLoading(true);setError("");setOp(undefined);setQuickCase("");
    Promise.all([register(JSON.parse(query),a.signal),id?caseDetail(id,a.signal):undefined])
      .then(([list,row])=>{
        if(a.signal.aborted)return;
        setData(list);setItem(row);setUpdated(new Date().toISOString());
        if(list.canReport && params.has("report") && !id && attempted.current!==location.key){
          attempted.current=location.key;setOp({...location.state,name:"REPORT"});
        }
      })
      .catch(e=>{if(!a.signal.aborted){setError(failure(e));setItem(undefined);setData(undefined);}})
      .finally(()=>{if(!a.signal.aborted)setLoading(false);});
    return ()=>a.abort();
  },[id,query,cycle,location.key]);
  useEffect(()=>{
    if(op||busy||id||tab==="settings")return;
    const timer=setInterval(()=>{if(!document.hidden)refresh();},60000);
    return ()=>clearInterval(timer);
  },[op,busy,id,tab]);
  function go(key:string,extra:Values={}){
    setParams({tab:key,...extra});setError("");setNotice("");setOp(undefined);
  }
  function update(values:Values){
    const next=new URLSearchParams(params);
    next.delete("report");
    for(const [k,v] of Object.entries(values))v?next.set(k,v):next.delete(k);
    setParams(next);setNotice("");setOp(undefined);
  }
  function openCase(caseId:string){
    update({case:caseId,tab});setError("");window.scrollTo(0,0);
  }
  function begin(operation:Operation){setOp(operation);setError("");setNotice("");}
  async function save(v:Values){
    if(busy)return;
    setBusy(true);setError("");
    try{
      const response=await commit(v);
      setOp(undefined);
      if(response.case_id&&!v.action.startsWith("SLOT")&&v.action!=="CLAIM")openCase(response.case_id);
      setNotice(t("mortuary.saved"));refresh();
    }catch(e){
      if((e as {status?:number}).status===409){
        setOp(undefined);setNotice(failure(e));refresh();
      }else setError(failure(e));
    }finally{setBusy(false);}
  }
  const count=tab==="history"?data?.history?.[0]?.total??0:tab==="tasks"?data?.tasks?.[0]?.total??0:data?.metrics[status]??0;
  const special=["settings","storage","cleaning"].includes(tab);
  const registerView=!special&&!["reports","history","tasks"].includes(tab);
  const permitted=tabs.includes(requested);
  const pager=count>20||page>0?<footer><Button variant="outline" disabled={!page} onClick={()=>update({page:String(page-1)})}>{ui("previous")}</Button>
      {page+1} / {Math.max(1,Math.ceil(count/20))}<Button disabled={(page+1)*20>=count} onClick={()=>update({page:String(page+1)})}>{ui("next")}</Button></footer>:null;
  return <PageTransition><div className="mort space-y-4">
    <header className="page-hero flex flex-wrap items-center justify-between gap-3">
      <div><p className="flex items-center gap-2 text-xs font-semibold text-accent"><ShieldCheck size={16}/> {t("mortuary.restricted")}</p>
        <h1 className="text-2xl font-bold">{t("mortuary.title")}</h1><small>{ui("subtitle")}</small></div>
      <div className="mort-row">{updated&&<small>{ui("updated")} · {formatTime(updated)}</small>}
        {data?.canReport&&!id&&<Button disabled={loading||busy} onClick={()=>begin({name:"REPORT"})}>{t("mortuary.report")}</Button>}
        <Button variant="outline" disabled={busy||loading} onClick={refresh}><RefreshCw size={16}/>{t("mortuary.refresh")}</Button></div>
    </header>
    <nav aria-label={t("mortuary.title")}>
      {["overview","tasks","register","incoming","storage","release","reports"].filter(k=>tabs.includes(k)).map(k=>
        <button key={k} aria-pressed={tab===k} onClick={()=>go(k)}>{title(k)}</button>)}
      <select value={tab} aria-label={ui("workspace")} onChange={e=>go(e.target.value)}>
        {sections.map(([group,...items])=>items.some(k=>tabs.includes(k))&&<optgroup key={group} label={group?title(group):t("mortuary.title")}>
          {items.filter(k=>tabs.includes(k)).map(k=><option key={k} value={k}>{title(k)}</option>)}</optgroup>)}
      </select>
    </nav>
    {!permitted&&<p role="alert">{ui("restrictedTab")}</p>}
    {error&&!op&&<p role="alert">{error}</p>}
    {notice&&<p role="status">{notice}</p>}
    {loading&&!record&&<div role="status" className="mort-loading">{t("mortuary.loading")}</div>}
    {id&&<Button variant="ghost" onClick={()=>update({case:""})}><ArrowLeft size={16}/>{t("mortuary.back")}</Button>}
    {!id&&<section className="mort-panel">
      <form key={tab+JSON.stringify(applied)+status} className="mort-filters" onSubmit={e=>{
        e.preventDefault();const values=Object.fromEntries(new FormData(e.currentTarget)) as Values;
        const chosen=values.status;delete values.status;setFilters(values);update({page:"",facility:"",status:chosen||""});
      }}>
        {!special&&tab!=="reports"&&<label>{t("mortuary.search")}<input type="search" ref={input} name="q" defaultValue={filters.q} placeholder={data?.monitor?ui("caseNumber"):ui("search")}/></label>}
        <label>{t("mortuary.fields.hospital")}<select name="facility" key={data?.facilities?.length} defaultValue={facility}>
          <option value="">{metric("All")}</option>{data?.facilities?.map(f=><option key={f.id} value={f.id}>{f.name}</option>)}</select></label>
        {!special&&<>
          {["department","ward"].map(k=><label key={k}>{t("mortuary.fields."+k)}<input list={"mort-"+k} name={k} defaultValue={filters[k]}/>
            <datalist id={"mort-"+k}>{[...new Set(data?.options?.map(v=>v[k as "ward"|"department"]).filter(Boolean))].map(v=><option key={v} value={v}/>)}</datalist></label>)}
          {["from","to"].map(k=><label key={k}>{t("mortuary.fields."+k)}<input type="date" name={k} defaultValue={filters[k]}/></label>)}
          {registerView&&<label>{t("mortuary.status")}<select key={Object.keys(data?.metrics??{}).length} name="status" defaultValue={status}>
            {Object.keys(data?.metrics??{}).map(k=><option key={k} value={k}>{metric(k)}</option>)}</select></label>}
          {tab!=="reports"&&["officer","location"].map(k=><label key={k}>{t("mortuary.fields."+k)}<input type="search" name={k} defaultValue={filters[k]}/></label>)}
        </>}
        <div className="mort-row"><Button type="submit">{t("mortuary.apply")}</Button><Button variant="ghost" onClick={e=>{e.currentTarget.form?.reset();setFilters({});go(tab);}}>{t("mortuary.clear")}</Button></div>
      </form>
    </section>}
    {data&&!id&&<>
      {tab==="overview"&&<>
        <section className="mort-panel"><div className="mort-row"><h2 className="flex-1">{ui("workflow")}</h2>
          {data.items.length>0&&<select value={quickCase} aria-label={ui("quick")} onChange={e=>{
            const selected=e.target.value;setQuickCase(selected);if(selected)openCase(selected);
          }}><option value="">{ui("quick")}</option>{data.items.map(r=><option key={r.id} value={r.id}>{r.case_no??r.admission_no??r.id.slice(0,8)} · {r.next_task??ui("review")}</option>)}</select>}

          {!data.monitor&&<Button variant="outline" onClick={()=>input.current?.focus()}><ScanLine size={16}/>{t("mortuary.fields.tag")}</Button>}
          <Button variant="outline" onClick={()=>go("tasks",{queue:data.monitor?"open":"mine"})}><Clock size={16}/>{title("tasks")}</Button></div>
          <div className="mort-flow">{stages.map(k=><button key={k} onClick={()=>go("register",{status:k})}><strong>{data.metrics[k]}</strong>{metric(k)}<ChevronRight size={15}/></button>)}</div>
        </section>
        <section className="mort-grid mort-numbers">
          {Object.entries(data.metrics).filter(([k])=>k!=="All"&&!stages.includes(k)).map(([k,n])=>
            <button key={k} onClick={()=>go("register",{status:k})}><span>{metric(k)}</span><strong>{n}</strong></button>)}
          {data.slots&&<button onClick={()=>go("storage",{slots:"AVAILABLE"})}><span>{metric("Available slots")}</span><strong>{data.slots.filter(s=>s.status==="AVAILABLE").length}</strong></button>}
          {data.slots&&<button onClick={()=>go("cleaning")}><span>{title("cleaning")}</span><strong>{data.slots.filter(s=>s.status==="CLEANING").length}</strong></button>}
        </section></>}
      {tab==="tasks"&&<section className="mort-panel">
        <h2>{title("tasks")} · {count}</h2>
        <div className="mort-row">{queues.map(k=><button className="mort-chip" key={k} aria-pressed={queue===k} onClick={()=>update({queue:k,page:""})}>{t("mortuary.queues."+k)}</button>)}</div>
        {!data.tasks?.length&&<p>{t("mortuary.empty")}</p>}
        {data.tasks?.map(task=><article className="mort-list" key={task.id}>
          <div><b>{task.workflow}</b><small>{task.case_no??metric("Confirmation")} · {task.id.slice(0,8)}</small></div>
          <div>{task.assignee??ui("unassigned")}<small>{label(task.owner_role)} · {task.priority}</small>{formatTime(task.created_at)}</div>
          <div className={task.overdue?"text-danger":""}>{task.completed_at?ui("completed"):task.escalated?ui("escalated"):task.overdue?metric("Overdue"):value("PENDING")} · {elapsed(task.created_at,task.completed_at)}
            <small>{task.completed_at?formatTime(task.completed_at):ui("due")+" "+formatTime(task.due_at)}</small>
            {task.escalation_history?.map((e,i)=><small key={i}>{label(e.event)} · {formatTime(e.at)}</small>)}</div>
          <div className="mort-row">
            {task.workflow==="Bed cleaning"&&!task.completed_at&&canAccessPath(user,"/wards/bed-board")?<Link className="text-accent underline" to="/wards/bed-board">{ui("clean")}</Link>
              :task.workflow==="Storage cleaning"&&!task.completed_at&&tabs.includes("cleaning")?<Button variant="outline" onClick={()=>go("cleaning")}>{ui("clean")}</Button>
              :<Button variant="outline" onClick={()=>openCase(task.case_id)}>{ui("review")}<ChevronRight size={15}/></Button>}
            {!task.owner_id&&!task.completed_at&&task.owner_role===user?.role&&<Button disabled={busy} onClick={()=>void save({caseId:task.case_id,action:"CLAIM",taskId:task.id,confirmed:"true",requestId:crypto.randomUUID()})}>{ui("claim")}</Button>}
          </div></article>)}{pager}
      </section>}
      {tab==="history"&&<section className="mort-panel"><h2>{title(tab)} · {count}</h2>
        {!data.history?.length&&<p>{t("mortuary.empty")}</p>}
        {data.history?.map(e=><button key={e.id} className="mort-list" onClick={()=>openCase(e.case_id)}>
          <span>{formatTime(e.created_at)}</span><b>{e.case_no??metric("Confirmation")}</b><span>{label(e.event)}</span><span>{e.staff} · {label(e.actor_role)}</span></button>)}{pager}</section>}
      {tab==="reports"&&<Reports data={data} filters={applied}/>}
      {tab==="settings"&&<Settings key={data.settings?.id} data={data} refresh={refresh}/>}
      {(tab==="storage"||tab==="cleaning")&&<Storage key={tab+params.get("slots")} initial={params.get("slots")??""} data={data} clean={tab==="cleaning"} begin={begin} openCase={openCase}/>}
      {registerView&&<section className="mort-panel">
        <div className="mort-row"><h2 className="flex-1">{title(tab==="overview"?"register":tab)} · {count}</h2>
          {tab==="release"&&["Ready for review","Awaiting collection","Released"].map(k=><button key={k} className="mort-chip" aria-pressed={status===k} onClick={()=>update({status:k,page:""})}>{metric(k)}</button>)}
          <Button variant="ghost" onClick={()=>setCards(!cards)}>{cards?<List size={17}/>:<LayoutGrid size={17}/>}{ui(cards?"table":"cards")}</Button></div>
        <div className={cards?"mort-grid mort-cards":"mort-register"}>
          {!cards&&<div className="mort-line mort-columns">{["caseNumber","site","custody","documentation","nextStep"].map(k=><span key={k}>{ui(k)}</span>)}</div>}
          {data.items.map(row=><button key={row.id} className="mort-line" onClick={()=>openCase(row.id)}>
            <span><strong>{row.case_no??metric("Confirmation")}</strong><small>{row.full_name} {row.patient_no??row.admission_no}</small>
              <small>{row.death_at?t("mortuary.fields.deathTime"):t("mortuary.fields.reported")} · {formatTime(row.death_at??row.reported_at)}</small></span>
            <span>{row.hospital}<small>{[row.department,row.ward??row.source,row.bed_code].filter(Boolean).join(" · ")}</small></span>
            <span>{row.closed_at?metric("Closed"):row.clinical==="REPORTED"?metric("Confirmation"):row.custody==="WARD"?metric("Awaiting transfer"):value(row.custody)}
              <small>{row.location} · {elapsed(row.released_at??row.stored_at??row.received_at??row.dispatched_at??row.reported_at,row.closed_at)}</small><small>{row.custodian??row.clinician}</small></span>
            <span>{row.legal_hold?<b className="mort-row text-danger"><Lock size={14}/>{metric("Legal hold")}</b>:value(row.release)}
              <small>{row.reviewed?ui("reviewed"):metric("Documents")}</small></span>
            <span className="text-accent">{row.next_task??ui("review")}{row.overdue&&<small className="text-danger">{metric("Overdue")}</small>}<ChevronRight size={15}/></span>
          </button>)}
        </div>
        {!data.items.length&&<p>{t("mortuary.empty")}</p>}{pager}
      </section>}
    </>}
    {record&&<CaseWorkspace key={record.id} record={record} origin={tab} busy={busy||loading} begin={name=>begin({name})}/>}
    {op&&data&&<CaseAction op={op} record={record} register={data} save={save} busy={busy} error={error} cancel={()=>{setError("");setOp(undefined);}}/>}
  </div></PageTransition>;
}
