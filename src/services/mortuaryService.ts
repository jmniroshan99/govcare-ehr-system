import { apiDownload, apiRequest } from "./apiClient";
export type Values = Record<string,string>;
export type Slot = {id:string;hospital_id:string;location:string;case_id?:string;case_no?:string;version:number;status:string;restricted:boolean;hospital:string;updated_at:string};
export type Entry = {
  id:string;case_no?:string;reported_at:string;clinical:string;custody:string;release:string;closed_at?:string;legal_hold:boolean;
  version:number;hospital:string;ward?:string;bed_code?:string;admission_no?:string;source:string;full_name?:string;patient_no?:string;
  department?:string;death_at?:string;custodian?:string;reviewed?:boolean;blocked?:boolean;verified?:boolean;next_task?:string;dispatched_at?:string;released_at?:string;slot_status?:string;bed_ready_at?:string;
  location?:string;stored_at?:string;overdue:boolean;clinician:string;received_at?:string;bed_id?:string;admission_id?:string;
};
export type RecordDetail = Entry & {
  work:{workflow:string;owner_role:string;assignee?:string;completed_at?:string;due_at?:string;evidence?:string;escalated:boolean}[];
  actions:string[];events:{action:string;staff:string;created_at:string;details?:Values}[];
  data?:Values;documents?:{id:string;kind:string;version:number;created_at:string;original:boolean}[];
  property?:{id:string;description:string;quantity:number;collected:number;missing:boolean;seal:string;location:string}[];
  tag?:string;reference?:string;missing_docs?:string[];required_docs?:string[];witnesses?:number;emergency_contact?:unknown;guardian?:string;
  custodian?:string;age?:number;gender?:string;room?:string;department?:string;consultant?:string;death_at?:string;
  confirmed_at?:string;reported_by?:string;source_ref?:string;
};
export type Register = {
  canExport:boolean;
  facilities:{id:string;name:string}[];
  alerts?:Register["tasks"];
  taskCounts?:{overdue:number;pending:number};
  options:{hospital_id:string;department?:string;ward?:string}[];
  history?:{id:string;case_id:string;case_no?:string;staff:string;actor_role:string;event:string;created_at:string;total:number}[];
  analytics?:{category:string;label:string;amount:number|null}[];
  settings?:{
    id:string;staff:{id:string;full_name:string;role:string}[];
    versions:{revision:number;operation:string;recorded_at:string;approvers?:string;legal_officers?:string;
      snapshot:{reference:string;valid_until:string;approved_by:string;witnesses:number;retention_reference:string;due_minutes?:number;escalate_minutes?:number;allow_external:boolean;required_documents:string[]}}[];
    routing:{officer?:string;records?:string;revision:number;reason:string;created_at:string;reminders:boolean;staff:string}[];
  };
  canExternal:boolean;canReport:boolean;canManage:boolean;monitor:boolean;
  metrics:Record<string,number>;items:Entry[];slots?:Slot[];
  staff?:{id:string;full_name:string;role:string}[];
  tasks:{id:string;total:number;owner_id?:string;completed_at?:string;evidence?:string;escalation_history?:{event:string;at:string}[];case_id:string;case_no:string;workflow:string;owner_role:string;assignee?:string;due_at?:string;
    created_at:string;priority:string;escalated:boolean;overdue:boolean}[];
};
const root="/api/mortuary";
export const register=(filters:Values={},signal?:AbortSignal)=>apiRequest<Register>(root+"?"+new URLSearchParams(filters),{signal,cache:"no-store"});
export const caseDetail=(id:string,signal?:AbortSignal)=>apiRequest<RecordDetail>(root+"/"+encodeURIComponent(id),{signal,cache:"no-store"});
export const commit=(values:Values)=>apiRequest<{case_id?:string;slot?:string}>(root,{method:"POST",body:JSON.stringify(values)});
export async function downloadEvidence(id:string,document:string){
  return saveDownload(root+"/"+id+"/documents/"+document);
}
export const saveRouting=(values:Values)=>apiRequest<void>(root+"/routing",{method:"POST",body:JSON.stringify(values)});
export const reportDownload=(values:Values)=>saveDownload(root+"/reports?"+new URLSearchParams(values));
async function saveDownload(path:string){
  const {blob,filename}=await apiDownload(path);
  const url=URL.createObjectURL(blob);
  const a=window.document.createElement("a");a.href=url;a.download=filename;a.click();
  window.setTimeout(()=>URL.revokeObjectURL(url),1500);
}
export const formatTime=(raw?:string)=>raw?new Date(raw).toLocaleString("en-GB",{dateStyle:"medium",timeStyle:"short",timeZone:"Asia/Colombo"}):"—";
export const elapsed=(raw:string,end?:string)=>{const n=Math.max(0,Math.floor(((end?Date.parse(end):Date.now())-Date.parse(raw))/60000));return Math.floor(n/60)+"h "+n%60+"m";};
export const label=(name:string)=>name.replace(/([a-z])([A-Z])/g,"$1 $2").replaceAll("_"," ").toLowerCase().replace(/^./,c=>c.toUpperCase());

