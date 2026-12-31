import { ReportDeath } from "../../components/mortuary/WardCustody";
import { CheckCircle2, Search, ShieldCheck } from "lucide-react";
import { useRef, useState } from "react";
import { Link, useLocation } from "react-router-dom";
import { Badge } from "../../components/ui/badge";
import { Button } from "../../components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "../../components/ui/card";
import { useToast } from "../../components/ui/toast-context";
import { PageTransition } from "../../components/motion/PageTransition";
import { SearchableSelect } from "../../components/forms";
import { AdmissionSearchSelector } from "../../components/selectors";
import type { SelectOption } from "../../data/referenceOptions";
import { allocateAdmissionBed, getBedSuggestions, reserveAdmissionBed } from "../../services/wardService";
import type { BedSuggestion } from "../../types/ward";

const WARD_TYPE_OPTIONS: SelectOption[] = [
  ["", "Any suitable ward"], ["GENERAL_MEDICAL_WARD", "General medical ward"], ["SURGICAL_WARD", "Surgical ward"], ["PAEDIATRIC_WARD", "Paediatric ward"], ["INTENSIVE_CARE_UNIT", "Intensive care unit"], ["HIGH_DEPENDENCY_UNIT", "High dependency unit"], ["ISOLATION_WARD", "Isolation ward"],
].map(([value, label]) => ({ value, label }));
const TRANSFER_PRIORITY_OPTIONS: SelectOption[] = [
  ["ROUTINE", "Routine"], ["URGENT", "Urgent"], ["EMERGENCY", "Emergency"], ["ICU_PRIORITY", "ICU priority"], ["ISOLATION_PRIORITY", "Isolation priority"],
].map(([value, label]) => ({ value, label }));

export function BedAllocation() {
  const { showToast } = useToast();
  const initial = useLocation().state?.admission as SelectOption | undefined;
  const [selection, setSelection] = useState<SelectOption | undefined>(initial);
  const admissionId = selection?.value ?? "";
  const assigned = Boolean(selection?.meta?.bed_id);
  const [wardType, setWardType] = useState("");
  const [priority, setPriority] = useState("ROUTINE");
  const [isolation, setIsolation] = useState(false);
  const [oxygen, setOxygen] = useState(false);
  const [ventilator, setVentilator] = useState(false);
  const [suggestions, setSuggestions] = useState<BedSuggestion[]>([]);
  const [operation, setOperation] = useState("");
  const [message, setMessage] = useState("");
  const [complete, setComplete] = useState(false);
  const pending = useRef(false);
  const busy = Boolean(operation);
  const reserved = suggestions.find(b => b.reservationId);

  function clearResults() {
    setSuggestions([]);
    setMessage("");
  }

  async function run(action: "search" | "reserve" | "allocate", bed?: BedSuggestion) {
    if (!admissionId || assigned || pending.current) return;
    pending.current = true;
    setOperation(action);
    setMessage("");
    const requirements = {
      requiredWardType: wardType || undefined, isolationRequired: isolation,
      oxygenRequired: oxygen, ventilatorRequired: ventilator, accessibleRequired: false,
    };
    let saved = false;
    try {
      if (bed && action === "allocate") {
        await allocateAdmissionBed(admissionId, bed.id, bed.reservationId, requirements);
        const confirmation = `Bed ${bed.bedCode} in ${bed.wardName} allocated to ${selection?.label}.`;
        setSuggestions([]);
        setComplete(true);
        setMessage(confirmation);
        showToast(confirmation, "success");
        return;
      }
      if (bed && action === "reserve") {
        await reserveAdmissionBed(admissionId, bed.id, priority, 30, requirements);
        saved = true;
        showToast(`Bed ${bed.bedCode} reserved. Confirm allocation before it expires.`, "success");
      }
      const items = await getBedSuggestions(admissionId, requirements);
      const own = items.find(item => item.reservationId);
      const matches = own ? [own] : items.filter(item => item.suitable);
      setSuggestions(matches);
      if (!matches.length) setMessage("No suitable beds are available. Check the requirements or refresh the bed board.");
    } catch (error) {
      setSuggestions([]);
      const detail = error instanceof Error ? error.message : "Unable to load beds. Please refresh.";
      setMessage(saved ? "Reservation saved. Search again to confirm it. " + detail : detail);
      showToast(detail, "danger");
    } finally {
      pending.current = false;
      setOperation("");
    }
  }

  return (
    <PageTransition><div className="space-y-5"><header className="page-hero"><p className="text-sm font-semibold text-accent">Admission workflow</p><h1 className="mt-1 text-2xl font-bold text-foreground">Suitable Bed Allocation</h1><p className="mt-2 text-sm text-muted-foreground">Choose an active admission without a bed. For a new patient, use <Link className="underline" to="/admissions/new">New admission</Link>.</p></header>
      {admissionId && <ReportDeath admission={admissionId}/>}
      <Card><CardHeader><CardTitle>Patient admission requirements</CardTitle></CardHeader><CardContent className="grid gap-4 md:grid-cols-2 xl:grid-cols-4">
        <label className="space-y-1 text-sm font-semibold">Active admission *<AdmissionSearchSelector required disabled={busy} value={admissionId} selectedOption={selection}
          onChange={(_, option) => { clearResults(); setComplete(false); setSelection(option); }} /></label>
        <label className="space-y-1 text-sm font-semibold">Required ward type<SearchableSelect value={wardType} options={WARD_TYPE_OPTIONS} disabled={busy} onChange={value => { clearResults(); setWardType(value); }} clearable={false} /></label>
        <label className="space-y-1 text-sm font-semibold">Priority<SearchableSelect value={priority} options={TRANSFER_PRIORITY_OPTIONS} disabled={busy} onChange={setPriority} clearable={false} /></label>
        <div className="flex flex-wrap items-end gap-4 rounded-md border border-border p-3 text-sm"><label className="flex items-center gap-2"><input type="checkbox" checked={isolation} disabled={busy} onChange={(event) => { clearResults(); setIsolation(event.target.checked); }} /> Isolation required</label><label className="flex items-center gap-2"><input type="checkbox" checked={oxygen} disabled={busy} onChange={(event) => { clearResults(); setOxygen(event.target.checked); }} /> Oxygen required</label><label className="flex items-center gap-2"><input type="checkbox" checked={ventilator} disabled={busy} onChange={(event) => { clearResults(); setVentilator(event.target.checked); }} /> Ventilator required</label></div>
        <Button onClick={() => void run("search")} disabled={busy || !admissionId || assigned || complete}><Search className="h-4 w-4" />{busy ? "Working..." : "Find suitable beds"}</Button>
      </CardContent></Card>
      {selection && <div className="text-sm font-semibold">{selection.label} &middot; {selection.description}</div>}
      {assigned && <Card><CardContent>This admission already has a bed. <Link className="font-semibold text-accent underline" to="/transfers/internal" state={{ admission: selection }}>Request an internal transfer</Link></CardContent></Card>}
      {message && <Card><CardContent role="status" className={complete ? "text-success" : "text-foreground"}>
        {message} {complete && <Link className="underline" to="/wards/bed-board">View bed board</Link>}
      </CardContent></Card>}
      {reserved && <p className="text-sm font-semibold text-accent" role="status">
        Reserved for this admission{reserved.reservedUntil && " until " + new Date(reserved.reservedUntil).toLocaleString()}.
      </p>}
      <section className="grid gap-4 lg:grid-cols-2" aria-busy={busy}>
        {suggestions.map(bed => (
          <Card key={bed.id} className={bed.suitable ? "border-success-border" : "border-warning-border"}>
            <CardHeader><CardTitle className="flex items-center justify-between">
              <span>{bed.bedCode} &middot; {bed.wardName}</span>
              <Badge tone={bed.suitable ? "success" : "warning"}>{bed.reservationId ? "Reserved" : "Score " + bed.score}</Badge>
            </CardTitle></CardHeader>
            <CardContent className="space-y-3">
              <p className="text-sm text-muted-foreground">Room {bed.roomNumber ?? "General"} &middot; {bed.bedType}</p>
              <div className="space-y-1 text-sm">
                {bed.reasons.map(reason => <p key={reason} className="flex gap-2 text-success"><CheckCircle2 className="mt-0.5 h-4 w-4" />{reason}</p>)}
                {bed.warnings.map(warning => <p key={warning} className="text-warning">{warning}</p>)}
              </div>
              <div className="flex flex-wrap gap-2">
                {!reserved && <Button variant="outline" disabled={busy || !bed.suitable} onClick={() => void run("reserve", bed)}><ShieldCheck className="h-4 w-4" />Reserve</Button>}
                <Button disabled={busy || !bed.suitable} onClick={() => void run("allocate", bed)}>Confirm Allocation</Button>
              </div>
            </CardContent>
          </Card>
        ))}
      </section>
    </div></PageTransition>
  );
}
