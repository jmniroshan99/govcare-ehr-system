import {useTranslation} from "react-i18next";
import {Archive,ArrowRight,ArrowRightLeft,CalendarCheck,ChartColumn,ChevronRight,CircleCheck,ClipboardCheck,ClipboardList,
  Clock3,FileText,History,Inbox,LayoutGrid,LockKeyhole,PackageCheck,ScanLine,ShieldCheck,Sparkles,TriangleAlert,UserCheck,Workflow,
  type LucideIcon} from "lucide-react";
import {elapsed,formatTime,label,type Register,type Values} from "../../services/mortuaryService";

type Props={
  data:Register; tabs:string[]; go:(tab:string,extra?:Values)=>void;
  openCase:(id:string)=>void; scan:()=>void; report:()=>void;
};
const stages=[
  ["Confirmation","Awaiting transfer","In transit"],
  ["Received","Stored","Recipient"],
  ["Awaiting collection","Released","Closed"]
];
const colors:Values={OCCUPIED:"#3b91dc",AVAILABLE:"#1cb990",RESERVED:"#d9a037",CLEANING:"#e87630",RESTRICTED:"#a174dc",MAINTENANCE:"#84939e",OUT_OF_SERVICE:"#df5361"};

function Capacity({data,go}:Pick<Props,"data"|"go">){
  const {t}=useTranslation();
  const slots=data.slots??[];
  const counts=Object.fromEntries(Object.keys(colors).map(k=>[k,slots.filter(s=>s.status===k).length]));
  const total=slots.length;
  let used=0;
  const stops=Object.entries(counts).filter(([,n])=>n).map(([key,n])=>{
    const start=used;
    used+=n*100/total;
    return colors[key]+" "+start+"% "+used+"%";
  });
  const dash=(key:string)=>t("mortuary.dash."+key);
  return <section className="mort-panel capacity">
    <div className="mo-heading"><h2><LayoutGrid/>{dash("capacity")}</h2>
      <button onClick={()=>go("storage")}>{dash("board")}<ArrowRight/></button></div>
    <div className="mo-capacity">
      <div className="mo-ring" style={{background:total?"conic-gradient("+stops.join(",")+")":"var(--border-color)"}}>
        <div><b>{total?Math.round(counts.OCCUPIED*100/total)+"%":"—"}</b><small>{t("mortuary.values.OCCUPIED")}</small></div>
      </div>
      <div className="mo-legend">
        <strong>{total?dash("occupied").replace("{n}",String(counts.OCCUPIED)).replace("{total}",String(total)):t("mortuary.ui.noLocations")}</strong>
        {Object.entries(counts).filter(([k,n])=>n||["OCCUPIED","AVAILABLE","RESERVED","CLEANING"].includes(k)).map(([k,n])=>
          <button key={k} onClick={()=>go("storage",{slots:k})}><i style={{background:colors[k]}}/>{t("mortuary.values."+k)}<b>{n}</b></button>)}
      </div>
    </div>
  </section>;
}

export function Overview({data,tabs,go,openCase,scan,report}:Props){
  const {t}=useTranslation();
  const dash=(k:string)=>t("mortuary.dash."+k);
  const metric=(k:string)=>t("mortuary.metrics."+k,{defaultValue:k});
  const task=(k:string)=>t("mortuary.jobs."+k,{defaultValue:k});
  const m=data.metrics;
  const scoped=data.monitor;
  const filter=(status:string)=>go("register",{status});
  const jobs=(queue:string)=>go("tasks",{queue});
  const cards:[string,number|undefined,LucideIcon,()=>void,string][]=[
    ["active",m.Active,Archive,()=>filter("Active"),"green"],
    ["transfer",m["Awaiting transfer"],ArrowRightLeft,()=>filter("Awaiting transfer"),"amber"],
    ["stored",m.Stored,PackageCheck,()=>filter("Stored"),"blue"],
    data.slots?["available",data.slots.filter(s=>s.status==="AVAILABLE").length,LayoutGrid,()=>go("storage",{slots:"AVAILABLE"}),"green"]:
      ["documents",m.Documents,FileText,()=>filter("Documents"),"green"],
    ["awaiting",m["Awaiting collection"],UserCheck,()=>filter("Awaiting collection"),"purple"],
    ["overdue",data.taskCounts?.overdue,Clock3,()=>jobs("overdue"),"danger"]
  ];
  const buttons:[string,LucideIcon,()=>void][]=[];
  if(data.canReport)buttons.push([t("mortuary.report"),ClipboardCheck,report]);
  if(data.canManage)buttons.push([dash("receive"),Inbox,()=>go("incoming")]);
  if(!scoped)buttons.push([dash("scan"),ScanLine,scan]);
  if(data.canManage)buttons.push([dash("allocate"),LayoutGrid,()=>go("register",{status:"Received"})]);
  if(tabs.includes("family"))buttons.push([dash("verify"),ShieldCheck,()=>go("family",{intent:"verify"})]);
  if(tabs.includes("documents"))buttons.push([dash("documents"),FileText,()=>go("documents")]);
  if(data.canManage)buttons.push([dash("handover"),UserCheck,()=>go("release",{status:"Awaiting collection"})]);
  if(!data.canManage&&tabs.includes("legal"))buttons.push([t("mortuary.tabs.legal"),LockKeyhole,()=>go("legal")]);
  if(scoped)buttons.push([t("mortuary.tabs.incoming"),ArrowRightLeft,()=>go("incoming")]);
  if(tabs.includes("cleaning"))buttons.push([t("mortuary.queues.cleaning"),Sparkles,()=>go("cleaning")]);
  if(tabs.includes("reports"))buttons.push([t("mortuary.tabs.reports"),ChartColumn,()=>go("reports")]);
  if(scoped)buttons.push([t("mortuary.tabs.history"),History,()=>go("history")]);
  const alerts=data.alerts??[];
  const alert=alerts[0];
  return <div className="mo-home">
    <div className="mo-metrics">{cards.map(([key,count,Icon,click,tone])=>
      <button key={key} data-tone={tone} onClick={click} disabled={count==null}>
        <span className="mo-icon"><Icon/></span><span><small>{dash(key)}</small><b>{count??"—"}</b></span><ChevronRight/>
      </button>)}</div>
    {data.alerts&&<section className={"mo-alert "+(alert?"attention":"")}>
      <h2>{alert?<TriangleAlert/>:<CircleCheck/>}{dash("attention")}<b>{alert?.total??0}</b></h2>
      {alert?<button onClick={()=>openCase(alert.case_id)}>{task(alert.workflow)} · {alert.case_no??alert.case_id.slice(0,8)} · {alert.assignee??label(alert.owner_role)} · {elapsed(alert.created_at)}<ChevronRight/></button>
        :<span>{dash("clear")}</span>}
      <button className="mo-link" onClick={()=>jobs("attention")}>{dash("viewAlerts")}<ArrowRight/></button>
    </section>}
    <section className="mort-panel mo-actions">
      <h2>{dash("quick")}</h2>
      {buttons.map(([name,Icon,click])=><button key={name} onClick={click}><Icon/>{name}</button>)}
    </section>
    <div className={"mo-pair"+(data.slots?"":" mo-single")}>
      <section className="mort-panel">
        <div className="mo-heading"><h2><Workflow/>{dash("flow")}</h2>
          <button onClick={()=>filter("Legal hold")}><LockKeyhole/>{metric("Legal hold")} · {m["Legal hold"]}</button></div>
        <div className="mo-stages">{stages.flat().map((k,i)=>
          <button key={k} title={metric(k)} onClick={()=>filter(k)}>
            <span>{String(i+1).padStart(2,"0")}</span>{dash("step"+i)}<b>{m[k]}</b>{i%3!==2&&<ChevronRight/>}
          </button>)}</div>
      </section>
      {data.slots&&<Capacity data={data} go={go}/>}
    </div>
    <div className="mo-pair">
      <section className="mort-panel">
        <div className="mo-heading"><h2><ClipboardList/>{dash(scoped?"pending":"myTasks")}</h2>
          <button onClick={()=>jobs(scoped?"open":"assigned")}>{dash("all")}<ArrowRight/></button></div>
        {data.tasks?.length?data.tasks.map(job=><button key={job.id} className="mo-entry" onClick={()=>openCase(job.case_id)}>
          <span data-tone={job.overdue?"danger":job.priority==="urgent"?"amber":"green"} className="mo-mark">{job.overdue?metric("Overdue"):dash(job.priority)}</span>
          <span><b>{task(job.workflow)}</b><small>{job.case_no??job.case_id.slice(0,8)} · {job.assignee??label(job.owner_role)}</small></span>
          <small>{job.due_at?t("mortuary.ui.due")+" "+formatTime(job.due_at):elapsed(job.created_at)}</small><ChevronRight/></button>)
          :<p className="mo-empty"><CalendarCheck/>{data.tasks?dash("caughtUp"):dash("unavailable")}</p>}
      </section>
      <section className="mort-panel">
        <div className="mo-heading"><h2><History/>{dash("recent")}</h2>
          <button onClick={()=>go("history")}>{dash("all")}<ArrowRight/></button></div>
        {data.history?.length?data.history.map(event=><button key={event.id} className="mo-entry" onClick={()=>openCase(event.case_id)}>
          <i/><span><b>{t("mortuary.events."+event.event,{defaultValue:label(event.event)})}</b><small>{event.case_no??event.case_id.slice(0,8)} · {event.staff}</small></span>
          <small title={formatTime(event.created_at)}>{elapsed(event.created_at)} {dash("ago")}</small><ChevronRight/></button>)
          :<p className="mo-empty"><History/>{data.history?t("mortuary.empty"):dash("unavailable")}</p>}
      </section>
    </div>
  </div>;
}
