import {useEffect, useState} from "react";
import {Link,useLocation} from "react-router-dom";
import {useTranslation} from "react-i18next";
import {Archive,ChevronDown} from "lucide-react";
import type {AppUser} from "../../types/ehr";
import {canAccessPath} from "../../lib/roleAccess";
import {useAuthStore} from "../../stores/authStore";
import {apiRequest,DATA_MUTATED_EVENT} from "../../services/apiClient";
import {preloadRoute} from "../../routes/routePreload";

export const sections=[
  ["", "overview","tasks"],
  ["clinical","report","confirmation","incoming","register"],
  ["custody","storage","cleaning","property","family","unclaimed"],
  ["review","documents","legal","postmortem","release"],
  ["oversight","reports","history","settings"]
];
export function allowedTabs(user?:AppUser|null){
  if(!user||!canAccessPath(user,"/mortuary"))return [];
  const role=user.role;
  const has=(permission:string)=>user.permissions?.some(p=>p===permission||p==="*");
  const admin=["super_admin","hospital_admin"].includes(role);
  const monitor=admin||role==="quality_officer";
  const doctor=["doctor","surgeon","anesthetist"].includes(role);
  const custody=["records_officer","mortuary_officer"].includes(role);
  return sections.flatMap(([, ...items])=>items).filter(key=>{
    switch(key){
      case "report":return doctor||["nurse","emergency_staff"].includes(role);
      case "confirmation":return doctor||monitor||["ward_manager","nurse","emergency_staff"].includes(role);
      case "storage":case "cleaning":return monitor||role==="mortuary_officer";
      case "property":case "family":case "release":return custody;
      case "documents":return doctor||custody||role==="pathologist";
      case "legal":case "postmortem":case "unclaimed":return monitor||doctor||custody||role==="pathologist";
      case "reports":return (monitor||custody||role==="ward_manager")&&has("REPORT_VIEW");
      case "settings":return admin&&has("SETTINGS_MANAGE");
      default:return true;
    }
  });
}

export function MortuaryNav({expanded,query,close}:{expanded:boolean;query:string;close:()=>void}){
  const user=useAuthStore(s=>s.profile);
  const {t}=useTranslation();
  const loc=useLocation();
  const active=loc.pathname==="/mortuary";
  const current=new URLSearchParams(loc.search).get("tab")||"overview";
  const [open,setOpen]=useState(active);
  const [pending,setPending]=useState(0);
  const [opened,setOpened]=useState<Record<string,boolean>>({});
  const tabs=allowedTabs(user);
  const title=(key:string)=>t("mortuary.tabs."+key);
  const name=t("nav.mortuary");
  useEffect(()=>{
    if(active){setOpen(true);setOpened({});}
  },[active,current]);
  useEffect(()=>{
    setPending(0);
    if(!canAccessPath(user,"/mortuary"))return;
    let controller:AbortController|undefined;
    const refresh=()=>{
      if(document.hidden)return;
      controller?.abort();
      const {signal}=controller=new AbortController();
      void apiRequest<{pending:number}>("/api/mortuary/badge",{signal,cache:"no-store"})
        .then(r=>{if(!signal.aborted)setPending(r.pending);})
        .catch(()=>{if(!signal.aborted)setPending(0);});
    };
    refresh();
    const timer=setInterval(refresh,60000);
    window.addEventListener(DATA_MUTATED_EVENT,refresh);
    document.addEventListener("visibilitychange",refresh);
    return ()=>{controller?.abort();clearInterval(timer);window.removeEventListener(DATA_MUTATED_EVENT,refresh);document.removeEventListener("visibilitychange",refresh);};
  },[user?.id,user?.hospitalId,user?.role,user?.permissions?.join()]);
  const term=query.trim().toLowerCase();
  const match=(text:string)=>text.toLowerCase().includes(term);
  const all=match(name+" Mortuary");
  const show=open||!!term;
  const label=name+(pending?" · "+pending:"");
  return <div className="my-1 min-w-0">
    <div className={"flex items-center rounded-md hover:bg-accent-surface "+(active?"bg-accent-surface text-accent ring-1 ring-inset ring-accent-border":"")}>
      <Link to="/mortuary" onMouseEnter={()=>preloadRoute("/mortuary")} onClick={()=>{setOpen(true);close();}}
        className={"relative flex min-h-11 min-w-0 flex-1 items-center gap-3 text-sm font-semibold "+(expanded?"pl-3":"justify-center")}
        aria-label={label} title={label} aria-current={active&&current==="overview"?"page":undefined}>
        <Archive size={17} className="shrink-0"/>
        {expanded&&<span className="min-w-0 flex-1 truncate">{name}</span>}
        {!!pending&&<span className={(expanded?"":"absolute right-0 top-0 ")+"rounded-full bg-primary px-1.5 text-[10px] font-bold text-primary-foreground"}>{pending>99?"99+":pending}</span>}
      </Link>
      {expanded&&<button type="button" aria-label={name} aria-expanded={show} disabled={!!term} onClick={()=>setOpen(!show)} className="grid h-11 w-10 place-items-center"><ChevronDown size={16} className={show?"rotate-180":""}/></button>}
    </div>
    {expanded&&show&&<div className="ml-4 border-l border-border pl-2">
      {sections.map(([group,...keys])=>{
        const items=keys.filter(k=>tabs.includes(k)&&(all||match(title(k)+" "+k)||(group&&match(title(group)))));
        if(!items.length)return null;
        const visible=!group||!!term||(opened[group]??(active&&items.includes(current)));
        return <div key={group}>
          {group&&<button type="button" aria-expanded={visible} disabled={!!term} onClick={()=>setOpened(o=>({...o,[group]:!visible}))}
            className="flex min-h-10 w-full items-center justify-between gap-1 px-2 text-left text-xs font-bold text-muted-foreground hover:text-accent">
            {title(group)}<ChevronDown size={14} className={visible?"rotate-180":""}/></button>}
          {visible&&items.map(k=><Link key={k} to={"/mortuary?tab="+k} onClick={close}
            aria-current={active&&current===k?"page":undefined}
            className={"flex min-h-10 items-center rounded-md px-2 py-1 text-sm hover:bg-muted "+(active&&current===k?"bg-accent-surface font-bold text-accent":"")}>
            {title(k)}</Link>)}
        </div>;
      })}
    </div>}
  </div>;
}
