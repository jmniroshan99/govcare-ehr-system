import {useEffect,useRef,useState,type RefObject} from "react";
import {useTranslation} from "react-i18next";
import {Search,SlidersHorizontal,X} from "lucide-react";
import {Button} from "../ui/button";
import type {Register,Values} from "../../services/mortuaryService";

function day(offset=0){
  const today=new Date().toLocaleDateString("sv-SE",{timeZone:"Asia/Colombo"});
  const dt=new Date(today+"T00:00:00Z");dt.setUTCDate(dt.getUTCDate()+offset);
  return dt.toISOString().slice(0,10);
}
function dates(preset:string){
  const today=day();
  if(preset==="all")return {from:"",to:""};
  if(preset==="yesterday")return {from:day(-1),to:day(-1)};
  return {from:preset==="month"?today.slice(0,8)+"01":day(preset==="week"?-6:preset==="last30"?-29:0),to:today};
}

export function RegisterFilters({data,applied,status,input,apply}:{
  data:Register;applied:Values;status:string;input:RefObject<HTMLInputElement|null>;apply:(values:Values,status:string)=>void;
}){
  const {t}=useTranslation();
  const dash=(k:string)=>t("mortuary.dash."+k);
  const field=(k:string)=>t("mortuary.fields."+k);
  const [draft,setDraft]=useState<Values>({...applied,status});
  const [more,setMore]=useState(false);
  const [preset,setPreset]=useState(applied.from||applied.to?"custom":"all");
  const [message,setMessage]=useState("");
  const timer=useRef<ReturnType<typeof setTimeout>|undefined>(undefined);
  const key=JSON.stringify({...applied,status});
  useEffect(()=>{
    const values=JSON.parse(key);
    setDraft(values);
    if(!values.from&&!values.to)setPreset("all");
    else if(preset==="all")setPreset("custom");
    return ()=>clearTimeout(timer.current);
  },[key]);
  const options=data.options.filter(o=>!draft.facility||o.hospital_id===draft.facility);
  const update=(v:Values)=>{clearTimeout(timer.current);setDraft(s=>({...s,...v}));setMessage("");};
  function submit(next:Values){
    clearTimeout(timer.current);
    if(next.from&&next.to&&next.to<next.from){setMessage(dash("invalid"));return;}
    setMessage("");
    const {status:chosen,...values}=next;
    apply(values,chosen||"All");
  }
  function clear(){
    update({});setDraft({status:"All"});setPreset("all");setMore(false);submit({status:"All"});
  }
  const extra=["department","ward","officer","location"];
  return <form className="mo-filters" onSubmit={e=>{e.preventDefault();submit(draft);}}>
    <div className="mo-tools">
      <label className="mo-search"><Search size={17}/><input ref={input} type="search" name="q" autoComplete="off"
        aria-label={t("mortuary.search")} placeholder={data.monitor?dash("caseSearch"):t("mortuary.ui.search")} value={draft.q??""}
        onChange={e=>{const q=e.target.value;update({q});timer.current=setTimeout(()=>submit({...draft,q}),450);}}/></label>
      <select name="facility" aria-label={field("hospital")} value={draft.facility??""}
        onChange={e=>update({facility:e.target.value,department:"",ward:"",officer:"",location:""})}>
        <option value="">{dash("hospitals")}</option>{data.facilities.map(f=><option key={f.id} value={f.id}>{f.name}</option>)}</select>
      <select name="status" aria-label={t("mortuary.status")} value={draft.status} onChange={e=>update({status:e.target.value})}>
        {Object.keys(data.metrics).map(k=><option key={k} value={k}>{k==="All"?dash("statuses"):t("mortuary.metrics."+k,{defaultValue:k})}</option>)}</select>
      <select aria-label={dash("range")} value={preset} onChange={e=>{const k=e.target.value;setPreset(k);update(k==="custom"?{}:dates(k));}}>
        {["all","today","yesterday","week","last30","month","custom"].map(k=><option key={k} value={k}>{dash(k==="all"?"range":k)}</option>)}</select>
      <button className="mo-outline" type="button" aria-expanded={more} onClick={()=>setMore(!more)}><SlidersHorizontal size={16}/>{dash("filters")}</button>
      <Button type="submit">{t("mortuary.apply")}</Button>
      <button type="button" onClick={clear}>{t("mortuary.clear")}</button>
    </div>
    {(more||preset==="custom")&&<div className="mo-extra">
      {preset==="custom"&&["from","to"].map(k=><label key={k}>{field(k)}<input type="date" name={k} value={draft[k]??""} onChange={e=>update({[k]:e.target.value})}/></label>)}
      {more&&extra.map(k=>{
        const choices=k==="department"?options.map(o=>o.department):k==="ward"?options.filter(o=>!draft.department||o.department===draft.department).map(o=>o.ward):
          k==="location"?data.slots?.filter(s=>!draft.facility||s.hospital_id===draft.facility).map(s=>s.location):data.staff?.map(s=>s.full_name);
        return <label key={k}>{field(k)}<input list={"mort-"+k} name={k} type="search" value={draft[k]??""} onChange={e=>update({[k]:e.target.value,...(k==="department"?{ward:""}:{})})}/>
          <datalist id={"mort-"+k}>{[...new Set(choices?.filter(Boolean))].map(v=><option value={v} key={v}/>)}</datalist></label>;
      })}
    </div>}
    {message&&<p role="alert">{message}</p>}
    <div className="mort-row">{extra.filter(k=>applied[k]).map(k=><button type="button" key={k} className="mort-chip"
      onClick={()=>submit({...draft,[k]:"",...(k==="department"?{ward:""}:{})})}>{field(k)} · {applied[k]} <X size={14}/></button>)}</div>
  </form>;
}
