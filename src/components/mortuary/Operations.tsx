import {useState,useRef,useEffect} from "react";
import {Link} from "react-router-dom";
import {useTranslation} from "react-i18next";
import {CircleCheck, Clock, FileDown, ShieldCheck, X, Wrench, Lock, Ban, Package, Sparkles} from "lucide-react";
import {Button} from "../ui/button";
import {elapsed,formatTime,label,reportDownload,saveRouting,type Register,type Slot,type Values} from "../../services/mortuaryService";
import type {Operation} from "./CaseAction";

export function Storage({data,clean,begin,openCase,initial}:{initial:string;data:Register;clean:boolean;begin:(o:Operation)=>void;openCase:(id:string)=>void}){
  const {t}=useTranslation();
  const [search,setSearch]=useState("");
  const [status,setStatus]=useState(clean?"CLEANING":initial);
  const [focus,setFocus]=useState<string>();
  const modal=useRef<HTMLDialogElement>(null);
  const slots=data.slots??[];
  const selected=slots.find(s=>s.id===focus);
  const states={AVAILABLE:CircleCheck,OCCUPIED:Package,RESERVED:Clock,CLEANING:Sparkles,MAINTENANCE:Wrench,OUT_OF_SERVICE:Ban,RESTRICTED:Lock};
  const count=(key:string)=>slots.filter(s=>s.status===key).length;
  const shown=slots.filter(s=>(!status||status===s.status)&&s.location.toLowerCase().includes(search.trim().toLowerCase()));
  const value=(k:string)=>t("mortuary.values."+k);
  useEffect(()=>{if(selected)modal.current?.showModal();},[selected]);
  function tile(s:Slot){
    const Icon=states[s.status as keyof typeof states]??Package;
    return <button key={s.id} data-slot={s.status} onClick={()=>setFocus(s.id)}>
      <span className="mort-row"><Icon size={16}/>{value(s.status)} {s.restricted&&<Lock size={14} aria-label={value("RESTRICTED")}/>}</span>
      <b>{s.location}</b><small>{s.case_no} · {elapsed(s.updated_at)}</small></button>;
  }
  return <section className="mort-panel">
    <div className="mort-row"><h2>{t("mortuary.tabs.storage")} · {slots.length}</h2>
      <span>{value("OCCUPIED")} {slots.length?Math.round(count("OCCUPIED")*100/slots.length):0}%</span>
      {data.canManage&&<Button onClick={()=>begin({name:"SLOT_CREATE"})}>{t("mortuary.actions.SLOT_CREATE")}</Button>}</div>
    <div className="mort-row"><input type="search" aria-label={t("mortuary.fields.location")} placeholder={t("mortuary.ui.location")} value={search} onChange={e=>setSearch(e.target.value)}/>
      {["",...Object.keys(states)].map(k=><button className="mort-chip" key={k} aria-pressed={status===k} onClick={()=>setStatus(k)}>
        {k?value(k):t("mortuary.ui.allLocations")} · {k?count(k):slots.length}</button>)}</div>
    {!shown.length&&<p>{t(slots.length?"mortuary.empty":"mortuary.ui.noLocations")}</p>}
    {[...new Set(shown.map(s=>s.hospital_id))].map(id=><div key={id}>
      <h3 className="mb-2">{shown.find(s=>s.hospital_id===id)?.hospital}</h3><div className="mort-grid">{shown.filter(s=>s.hospital_id===id).map(tile)}</div>
    </div>)}
    {selected&&<dialog className="mort-dialog mort-drawer" ref={modal} onClose={()=>setFocus(undefined)} aria-label={selected.location}>
      <div className="mort-row"><h2 className="flex-1">{selected.hospital}</h2><Button variant="ghost" aria-label={t("mortuary.cancel")} onClick={()=>setFocus(undefined)}><X/></Button></div>
      <h3>{selected.location}</h3><p>{value(selected.status)} · {formatTime(selected.updated_at)} · {elapsed(selected.updated_at)}</p>
      {selected.restricted&&<p>{value("RESTRICTED")}</p>}
      {selected.case_id?<Button onClick={()=>{setFocus(undefined);openCase(selected.case_id!);}}>{selected.case_no}</Button>:data.canManage&&
        <Button onClick={()=>{setFocus(undefined);begin({name:"SLOT_STATUS",slot:selected});}}>{t(selected.status==="CLEANING"?"mortuary.ui.clean":"mortuary.actions.SLOT_STATUS")}</Button>}
    </dialog>}
  </section>;
}

export function Reports({data,filters}:{data:Register;filters:Values}){
  const {t}=useTranslation();
  const [busy,setBusy]=useState(false);
  const [error,setError]=useState("");
  const rows=data.analytics??[];
  async function download(format:string){
    setBusy(true);setError("");
    try{await reportDownload({...filters,format});}
    catch(e){setError((e as Error).message);}
    finally{setBusy(false);}
  }
  return <section className="mort-panel"><div className="mort-row"><h2 className="flex-1">{t("mortuary.tabs.reports")}</h2>
    {data.canExport&&["pdf","xlsx","csv"].map(f=><Button disabled={busy} key={f} variant="outline" onClick={()=>download(f)}><FileDown size={16}/>{f.toUpperCase()}</Button>)}</div>
    {error&&<p role="alert">{error}</p>}
    <small>{t("mortuary.ui.cohort")}</small>
    <div className="mort-charts">{[...new Set(rows.map(r=>r.category))].map(k=>{
      const values=rows.filter(r=>r.category===k);
      const max=Math.max(1,...values.map(r=>r.amount??0));
      return <article key={k}><h3>{t("mortuary.chart."+k,{defaultValue:k})}</h3>
        {values.map((v,i)=><div key={i} className="my-2">
          <div className="flex justify-between gap-2"><span>{k==="Storage"?t("mortuary.values."+v.label):["Cases","Capacity","Hours"].includes(k)?t("mortuary.chart."+v.label,{defaultValue:v.label}):v.label}</span><b>{v.amount??"—"}</b></div>
          <progress className="w-full" max={k==="Capacity"?100:max} value={v.amount??0}/></div>)}</article>;
    })}</div></section>;
}

export function Settings({data,refresh}:{data:Register;refresh:()=>void}){
  const {t}=useTranslation();
  const ui=(key:string)=>t("mortuary.ui."+key);
  const [busy,setBusy]=useState(false);
  const [error,setError]=useState("");
  const [saved,setSaved]=useState(false);
  const settings=data.settings;
  if(!settings)return <section className="mort-panel">{t("mortuary.fields.hospital")} · {ui("choose")}</section>;
  const rule=settings.routing[0];
  const site=settings.id;
  const slots=data.slots?.filter(s=>s.hospital_id===site)??[];
  const officer=(id?:string)=>settings.staff.find(s=>s.id===id)?.full_name??id??ui("unassigned");
  async function save(e:React.FormEvent<HTMLFormElement>){
    e.preventDefault();setError("");setBusy(true);setSaved(false);
    const values=Object.fromEntries(new FormData(e.currentTarget)) as Values;
    try{
      await saveRouting({...values,facility:site,requestId:crypto.randomUUID(),revision:String(rule?.revision??0)});
      setSaved(true);refresh();
    }catch(e){setError((e as Error).message);}
    finally{setBusy(false);}
  }
  return <section className="mort-panel">
    <div className="mort-row"><ShieldCheck size={18}/><h2>{data.facilities.find(f=>f.id===site)?.name}</h2>
      <Link className="text-accent underline" to={"/mortuary?tab=storage&facility="+site}>{t("mortuary.tabs.storage")} · {slots.length}</Link></div>
    <h3>{ui("policy")}</h3>
    {(!settings.versions.length||settings.versions[0].operation==="DELETE"||settings.versions[0].snapshot.valid_until<new Date().toLocaleDateString("sv-SE",{timeZone:"Asia/Colombo"}))&&<p role="alert">{t("mortuary.blocked")}</p>}
    {settings.versions.map(({revision,operation,recorded_at,snapshot:s,approvers,legal_officers},i)=>
      <details key={revision} open={i===0}><summary>v{revision} · {s.reference} · {operation} · {formatTime(recorded_at)}</summary>
        <dl>{Object.entries({...s,approvers,legal_officers}).map(([k,v])=><div key={k}><dt>{label(k)}</dt><dd>{Array.isArray(v)?v.map(name=>t("mortuary.values."+name)).join(", "):String(v??"—")}</dd></div>)}</dl>
      </details>)}
    <form key={rule?.revision??0} onSubmit={save}>
      <h3>{ui("routing")}</h3><small>{ui("routingNote")}</small>
      <fieldset disabled={busy} className="mort-fields">
        {(["officer","records"] as const).map(key=><label key={key}>{ui(key)}
          <select name={key} defaultValue={rule?.[key]??""}><option value="">{ui("unassigned")}</option>
            {settings.staff.filter(s=>s.role===(key==="officer"?"mortuary_officer":"records_officer")).map(s=><option key={s.id} value={s.id}>{s.full_name}</option>)}</select></label>)}
        <label className="wide">{t("mortuary.fields.reason")}<input required name="reason" maxLength={500}/></label>
        <label className="confirm"><input type="checkbox" name="reminders" value="true" defaultChecked={rule?.reminders}/>{ui("reminders")}</label>
        <label className="confirm"><input required type="checkbox" name="confirmed" value="true"/>{t("mortuary.confirm")}</label>
      </fieldset>
      <Button type="submit" disabled={busy}>{t("mortuary.save")}</Button>
    </form>
    {saved&&<p role="status">{t("mortuary.saved")}</p>}{error&&<p role="alert">{error}</p>}
    {settings.routing.map(r=><details key={r.revision}><summary>v{r.revision} · {r.staff} · {formatTime(r.created_at)}</summary>
      <p>{officer(r.officer)} · {officer(r.records)} · {ui("reminders")} {r.reminders?"✓":"—"} · {r.reason}</p></details>)}
  </section>;
}
