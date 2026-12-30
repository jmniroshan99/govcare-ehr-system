/** Run only on a disposable local PostgreSQL 18 cluster with the web migrations.
 * Start its API on 18402, set BED_QA=isolated, PGPASSWORD and QA_PASS (test account).
 * This writes synthetic fixtures and leaves them in bedqa for restart checks.
 */
import { execFileSync } from "node:child_process";
import { randomUUID } from "node:crypto";
import assert from "node:assert/strict";

assert.equal(process.env.BED_QA, "isolated");
assert(process.env.QA_PASS && process.env.PGPASSWORD);
const database=process.env.BED_QA_DATABASE ?? "bedqa";
assert(/^bedqa(_[a-z0-9]+)?$/.test(database));
const sql = query => execFileSync("psql", ["-w", "-XAtq", "-h", "127.0.0.1", "-p", "18432",
  "-U", "testbed", "-d", database, "-v", "ON_ERROR_STOP=1", "-c", query], {encoding:"utf8"}).trim();
assert.equal(sql("select current_user,current_database(),inet_server_port()"), "testbed|"+database+"|18432");
const run = randomUUID().slice(0,8);
const hospital = sql("select hospital_id from app_users where auth_uid='spring-superadmin'");
assert.match(hospital, /^[0-9a-f-]{36}$/);
const patient = n => sql("insert into patients(hospital_id,patient_no,full_name,date_of_birth,gender) values ('"+hospital+"','BED-"+run+"-"+n+"','Synthetic "+run+" "+n+"','1992-01-01','male') returning id");
const admit = n => sql("insert into admissions(patient_id,hospital_id,admission_no) values ('"+patient(n)+"','"+hospital+"','QA-"+run+"-"+n+"') returning id");
const a = admit(1), b = admit(2), c = admit(3), d = admit(4), e = admit(5);
let token;
async function call(path, body, expected=200, method=body ? "POST" : "GET", auth=token) {
  const res=await fetch("http://127.0.0.1:18402/api/"+path,{
    method,headers:{"Content-Type":"application/json",...(auth?{Authorization:"Bearer "+auth}:{})},
    body:JSON.stringify(body),signal:AbortSignal.timeout(20000),redirect:"error",
  });
  const data=await res.json();
  if(expected===null) return res.status;
  assert.equal(res.status,expected,path+" "+res.status+" "+(data.message??""));
  return data;
}
const login=async role=>(await call("auth/local-login",{email:role+"@govcare.gov.lk",password:process.env.QA_PASS})).token;
token=await login("superadmin");
const path=(id,action)=>"admissions/"+id+"/"+action;
const choices=async (id,requirements={})=>(await call(path(id,"bed-suggestions"),requirements)).items;
const allocate=(id,bedId,status=200,extra={})=>call(path(id,"allocate-bed"),{bedId,...extra},status);
const reserve=(id,bedId,status=200)=>call(path(id,"reserve-bed"),{bedId,reservationMinutes:10},status);
const status=async id=>(await call("beds/"+id)).status;
const done=message=>console.log("PASS",message);
const search=await call("admissions/search?q="+run);
assert(search.items.some(row=>row.id===a),"API database does not match synthetic fixture");
const options=await choices(a);
const matches=options.filter(x=>x.suitable);
assert(matches.length>=12);
const [one,two,three,four,five,six,seven,eight,nine,ten,eleven,twelve]=matches;
const invalid=options.find(x=>x.genderRestriction==="FEMALE");
await allocate(a,invalid.id,422);
await allocate(a,one.id,422,{requirements:{requiredWardType:"NO_MATCH"}});
assert((await choices(a,{isolationRequired:true})).filter(x=>x.suitable).every(x=>x.isolationSupport));
const wards=(await call("wards")).items;
assert(wards.some(w=>w.id===one.wardId));
assert((await call("wards/"+one.wardId+"/rooms")).items.some(r=>r.id===one.roomId));
assert((await call("wards/"+one.wardId+"/available-beds")).items.some(row=>row.id===one.id));
done("admission search, wards, rooms, beds, clinical restrictions");
// Fail a late movement write in this test cluster. The admission and bed were already
// updated earlier in the same transaction, so both changes must disappear.
const constraint="qa_movement_"+run;
sql("alter table patient_movement_history add constraint "+constraint+" check (admission_id <> '"+a+"') not valid");
try {
  const failure=await allocate(a,one.id,null);
  assert(failure>=400);
  assert.equal(await status(one.id),"AVAILABLE");
  assert.equal(sql("select count(*) from patient_bed_assignments where admission_id='"+a+"'"),"0");
  assert.equal(sql("select bed_id is null from admissions where id='"+a+"'"),"t");
} finally {
  sql("alter table patient_movement_history drop constraint "+constraint);
}
done("rollback after a forced movement-history failure");
const r=await reserve(a,one.id);
assert((await choices(a)).some(x=>x.id===one.id && x.reservationId===r.id));
assert(!(await choices(b)).some(x=>x.id===one.id));
await reserve(a,two.id,409);
await allocate(b,one.id,409);
await allocate(a,one.id,409,{reservationId:randomUUID()});
await allocate(a,one.id,200,{reservationId:r.id});
assert.equal(await status(one.id),"OCCUPIED");
assert.equal(sql("select status from bed_reservations where id='"+r.id+"'"),"CONFIRMED");
await allocate(a,two.id,409);
await reserve(a,two.id,409);
await call("beds/"+one.id+"/status",{status:"CLEANING"},409,"PATCH");
assert((await call("wards/"+one.wardId+"/admitted-patients")).items.some(row=>row.admissionId===a));
done("reservation ownership, confirmation, duplicate prevention, occupied bed protection, nurse census");
const race=await Promise.all([allocate(b,two.id,null),allocate(c,two.id,null)]);
assert.deepEqual(race.sort((x,y)=>x-y),[200,409]);
const same=await Promise.all([allocate(d,three.id,null),allocate(d,four.id,null)]);
assert.deepEqual(same.sort((x,y)=>x-y),[200,409]);
done("concurrent requests for one bed and two beds for one admission");
const exp=await reserve(e,five.id);
sql("update bed_reservations set expires_at=now()-interval '1 minute' where id='"+exp.id+"'; update beds set reserved_until=now()-interval '1 minute' where id='"+five.id+"'");
assert((await call("beds/available")).items.some(x=>x.id===five.id));
await allocate(e,five.id,409,{reservationId:exp.id});
assert.equal(sql("select status from bed_reservations where id='"+exp.id+"'"),"EXPIRED");
await allocate(e,five.id);
done("expiry on refresh, stale confirmation refused, direct allocation");
const newPatient=patient(6);
const identity=await call("patients/confirm-identity",{patientIdentifier:newPatient});
assert.equal(identity.patient.id,newPatient);
await call("patients/confirm-identity",{patientIdentifier:"UNKNOWNLETTERS"},404);
const input={patientId:newPatient,identityConfirmationId:identity.confirmationId,wardId:six.wardId,
  bedId:six.id, admissionReason:"Synthetic test",admissionType:"OBSERVATION",priority:"routine"};
await call("admissions",{...input,bedId:invalid.id,wardId:invalid.wardId},422);
const created=(await call("admissions",input,201)).admission;
assert.equal(created.bedId,six.id);
await call("admissions",input,409);
await call(path(created.id,"transfer"),{bedId:seven.id,wardId:seven.wardId,reason:"Move"});
assert.equal(await status(six.id),"CLEANING");
assert.equal(await status(seven.id),"OCCUPIED");
await call(path(created.id,"discharge"),{reason:"Synthetic discharge"});
assert.equal(await status(seven.id),"CLEANING");
await allocate(created.id,eight.id,409);
done("identity, atomic admission, direct transfer, discharge, closed admission protection");
const dest=matches.find(x=>x.wardId!==one.wardId && !matches.slice(0,12).includes(x));
const transfer=await call("transfers/internal",{admissionId:a,destinationWardId:dest.wardId,destinationBedId:dest.id,transferReason:"QA transfer",priority:"ROUTINE"},201);
const step=(action,body={})=>call("transfers/internal/"+transfer.id+"/"+action,body,200,"PATCH");
await step("approve"); await step("accept"); await step("reserve-bed",{bedId:dest.id});
await step("start"); await step("complete");
assert.equal(await status(one.id),"CLEANING");
assert.equal(await status(dest.id),"OCCUPIED");
assert.equal((await call(path(a,"bed-assignment"))).bedId,dest.id);
done("ward transfer from request through completion and source bed cleaning");
const f=admit(7);
await call("beds/"+eight.id+"/status",{status:"MAINTENANCE"},200,"PATCH");
await allocate(f,eight.id,409);
assert(!(await choices(f)).some(x=>x.id===eight.id));
await call("beds/"+eight.id+"/status",{status:"AVAILABLE"},200,"PATCH");
const room=twelve.roomId;
sql("update ward_rooms set status='CLOSED' where id='"+room+"'");
try {
  assert(!(await choices(f)).some(x=>x.roomId===room));
  await allocate(f,twelve.id,409);
  assert(!(await call("beds/available")).items.some(x=>x.roomId===room));
} finally { sql("update ward_rooms set status='ACTIVE' where id='"+room+"'"); }
const dashboard=await call("wards/dashboard");
assert.equal(dashboard.summary.availableBeds,(await call("beds/available")).items.length);
assert.equal(dashboard.summary.availableBeds,dashboard.wards.reduce((sum,w)=>sum+w.availableBeds,0));
done("maintenance, room closure, dashboard and availability parity");
const hospital2=sql("insert into hospitals(code,name) values ('Q"+run+"','Synthetic other "+run+"') returning id");
const foreignPatient=patient(8);
const foreign=sql("update patients set hospital_id='"+hospital2+"' where id='"+foreignPatient+"'; insert into admissions(patient_id,hospital_id,admission_no) values ('"+foreignPatient+"','"+hospital2+"','FOREIGN-"+run+"') returning id");
await allocate(foreign,nine.id,400);
const doctor=await login("doctor");
await call("beds/available",undefined,200,"GET",doctor);
await call("beds/available?hospitalId="+hospital2,undefined,403,"GET",doctor);
const portal=await login("patient");
await call(path(f,"allocate-bed"),{bedId:nine.id},403,"POST",portal);
done("hospital boundary, authorized staff access and portal denial");
const events=sql("select count(*) from patient_movement_history where admission_id='"+a+"'");
assert(Number(events)>=2);
assert(Number(sql("select count(*) from audit_logs where action='BED_ALLOCATED'"))>0);
assert(Number(sql("select count(*) from notifications where module='ward_transfer'"))>0);
const hold=await reserve(f,ten.id);
const t=await call("transfers/internal",{admissionId:e,destinationWardId:ten.wardId,destinationBedId:ten.id,transferReason:"Synthetic cancellation",priority:"ROUTINE"},201);
await call("transfers/internal/"+t.id+"/cancel",{reason:"Cancel"},200,"PATCH");
assert.equal((await choices(f))[0].reservationId,hold.id);
await allocate(f,ten.id,200,{reservationId:hold.id});
await call(path(f,"release-bed"),{reason:"Test",discharge:false});
assert.equal(await status(ten.id),"CLEANING");
await allocate(f,eleven.id);
done("movement history, audit, notifications, cancellation ownership, release and reassignment");
const remote=sql("with remote as (insert into wards(hospital_id,ward_code,name,category,ward_type,gender_restriction,age_restriction) values ('"+hospital2+"','T"+run+"','QA ward','icu','INTENSIVE_CARE_UNIT','ANY','ANY') returning id) insert into beds(ward_id,hospital_id,bed_no,bed_code,bed_type,status,gender_restriction,age_restriction) select id,'"+hospital2+"','01','R"+run+"','STANDARD','AVAILABLE','ANY','ANY' from remote returning id");
const facilities=await call("admin/facilities");
assert.equal(facilities.hospitals.find(x=>x.id===hospital2).availableBedCount,1);
const move=await call("transfers/inter-hospital",{sourceAdmissionId:f,destinationHospitalId:hospital2,transferReason:"QA transfer",clinicalSummary:"Synthetic",priority:"ROUTINE"},201);
const next=(action,body={})=>call("transfers/inter-hospital/"+move.id+"/"+action,body,200,"PATCH");
await next("submit"); await next("accept"); await next("reserve-bed",{bedId:remote});
await next("depart"); await next("arrive"); await next("confirm-admission"); await next("complete");
assert.equal(await status(eleven.id),"CLEANING");
assert.equal(await status(remote),"OCCUPIED");
done("facility totals and inter-hospital bed transfer");
console.log("Verified synthetic run",run);
