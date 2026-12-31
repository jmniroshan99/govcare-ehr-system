import { useEffect, useState } from "react";
import { Link } from "react-router-dom";
import { useTranslation } from "react-i18next";
import { useAuthStore } from "../../stores/authStore";
import { register } from "../../services/mortuaryService";
import { canAccessPath } from "../../lib/roleAccess";

export function ReportDeath({admission,patient,emergency=false}:{admission?:string;patient?:string;emergency?:boolean}) {
  const user=useAuthStore(s=>s.profile);
  const {t}=useTranslation();
  if(!user || !["doctor","surgeon","anesthetist","nurse","emergency_staff"].includes(user.role)
    || !canAccessPath(user,"/mortuary"))return null;
  return <Link className="inline-flex items-center rounded-md border border-border px-3 py-2 text-sm font-semibold text-accent"
    to="/mortuary?report=1" state={{admission,patient,emergency}}>{t("mortuary.report")}</Link>;
}
export function WardCustody(){
  const user=useAuthStore(s=>s.profile);
  const {t}=useTranslation();
  const [metrics,setMetrics]=useState<Record<string,number>>();
  useEffect(()=>{
    if(!canAccessPath(user,"/mortuary"))return;
    const abort=new AbortController();
    const update=()=>register({},abort.signal).then(r=>{if(!abort.signal.aborted)setMetrics(r.metrics);}).catch(()=>setMetrics(undefined));
    void update();const timer=setInterval(update,60000);
    return ()=>{abort.abort();clearInterval(timer);};
  },[user]);
  if(!metrics)return null;
  return <section className="rounded-xl border border-border bg-surface p-4">
    <div className="mb-3 flex flex-wrap items-center justify-between gap-2"><h2 className="font-semibold">{t("mortuary.title")}</h2><ReportDeath/></div>
    <div className="grid grid-cols-2 gap-2 md:grid-cols-4">{["Reported today","Confirmation","Awaiting transfer","In transit","Transferred","Bed cleaning","Bed ready","Overdue"].map(key=>
      <Link key={key} className="rounded-lg bg-muted p-3 text-sm" to={"/mortuary?status="+encodeURIComponent(key)}>
        {t("mortuary.metrics."+key,{defaultValue:key})}<strong className="ml-2 text-accent">{metrics[key]}</strong></Link>)}</div>
  </section>;
}
