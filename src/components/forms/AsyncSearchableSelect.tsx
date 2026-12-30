import { Check, LoaderCircle, RotateCcw, Search, X } from "lucide-react";
import { useEffect, useId, useMemo, useRef, useState } from "react";
import type { SelectOption } from "../../data/referenceOptions";
import { useDebouncedValue } from "../../hooks/useDebouncedValue";
import { cn } from "../../lib/utils";
import { Input } from "../ui/input";
import { Button } from "../ui/button";
import { useAdaptiveDropdownPlacement } from "./useAdaptiveDropdownPlacement";

export type AsyncSearchableSelectProps = {
  id?: string;
  value?: string;
  selectedOption?: SelectOption | null;
  onChange: (value: string, option?: SelectOption) => void;
  loadOptions: (query: string) => Promise<SelectOption[]>;
  placeholder?: string;
  minQueryLength?: number;
  clearOnEdit?: boolean;
  disabled?: boolean;
  required?: boolean;
  invalid?: boolean;
  ariaDescribedBy?: string;
  emptyMessage?: string;
  className?: string;
};

export function AsyncSearchableSelect({
  id,
  value = "",
  selectedOption,
  onChange,
  loadOptions,
  placeholder = "Type to search…",
  minQueryLength = 2,
  clearOnEdit = false,
  disabled,
  required,
  invalid,
  ariaDescribedBy,
  emptyMessage = "No results found.",
  className,
}: AsyncSearchableSelectProps) {
  const generatedId = useId();
  const inputId = id ?? generatedId;
  const wrapperRef = useRef<HTMLDivElement>(null);
  const [query, setQuery] = useState(selectedOption?.label ?? "");
  const [options, setOptions] = useState<SelectOption[]>(selectedOption ? [selectedOption] : []);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [open, setOpen] = useState(false);
  const [activeIndex, setActiveIndex] = useState(0);
  const { menuPlacement, menuListMaxHeight } = useAdaptiveDropdownPlacement(open, wrapperRef);
  const request = useRef(0);
  const debounced = useDebouncedValue(query, 300);
  const searchTerm = clearOnEdit ? query : debounced;

  const selected = useMemo(
    () => options.find((item) => item.value === value) ?? selectedOption ?? null,
    [options, selectedOption, value],
  );

  async function runSearch(term: string) {
    const ticket = ++request.current;
    const normalised = term.trim();
    if (normalised.length < minQueryLength) {
      setLoading(false);
      setOptions(selectedOption ? [selectedOption] : []);
      setError("");
      return;
    }
    setLoading(true);
    setError("");
    try {
      const next = await loadOptions(normalised);
      if (ticket !== request.current) return;
      setOptions(next.filter((item, index, values) => values.findIndex((candidate) => candidate.value === item.value) === index));
    } catch (cause) {
      if (ticket !== request.current) return;
      setError(cause instanceof Error ? cause.message : "Search failed.");
      setOptions([]);
    } finally {
      if (ticket === request.current) setLoading(false);
    }
  }

  useEffect(() => {
    if (!clearOnEdit) {
      void runSearch(searchTerm);
      return;
    }
    if (value) return;
    const timer = window.setTimeout(() => void runSearch(searchTerm), 300);
    return () => { window.clearTimeout(timer); request.current++; };
    // loadOptions is intentionally controlled by the parent; the debounced term is the search trigger.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [clearOnEdit, searchTerm, value]);

  useEffect(() => {
    if (selectedOption && !query) setQuery(selectedOption.label);
  }, [query, selectedOption]);

  useEffect(() => {
    const listener = (event: MouseEvent) => {
      if (!wrapperRef.current?.contains(event.target as Node)) setOpen(false);
    };
    document.addEventListener("mousedown", listener);
    return () => document.removeEventListener("mousedown", listener);
  }, []);

  useEffect(() => setActiveIndex(0), [options, query]);

  function select(option: SelectOption) {
    if (option.disabled) return;
    onChange(option.value, option);
    setQuery(option.label);
    setOpen(false);
  }

  function moveActive(direction: 1 | -1) {
    if (!options.length) return;
    setActiveIndex((current) => {
      let next = current;
      for (let attempt = 0; attempt < options.length; attempt += 1) {
        next = (next + direction + options.length) % options.length;
        if (!options[next]?.disabled) return next;
      }
      return current;
    });
  }

  return (
    <div ref={wrapperRef} className={cn("relative", open && "z-50", className)}>
      <div className="relative">
        <Search className="pointer-events-none absolute left-3 top-3.5 h-4 w-4 text-muted-foreground" />
        <Input
          id={inputId}
          role="combobox"
          aria-haspopup="listbox"
          aria-expanded={open}
          aria-controls={`${inputId}-listbox`}
          aria-activedescendant={open && options[activeIndex] ? `${inputId}-option-${activeIndex}` : undefined}
          aria-invalid={invalid || undefined}
          aria-describedby={ariaDescribedBy}
          aria-required={required || undefined}
          value={query}
          disabled={disabled}
          required={required}
          placeholder={placeholder}
          className="pl-9 pr-16"
          autoComplete="off"
          onFocus={() => setOpen(true)}
          onChange={(event) => {
            setQuery(event.target.value);
            setOpen(true);
            if (clearOnEdit) {
              request.current++;
              setOptions([]);
              setLoading(false);
            }
            if (!event.target.value || (clearOnEdit && value)) onChange("");
          }}
          onKeyDown={(event) => {
            if (event.key === "ArrowDown") { event.preventDefault(); setOpen(true); moveActive(1); }
            if (event.key === "ArrowUp") { event.preventDefault(); setOpen(true); moveActive(-1); }
            if (event.key === "Enter" && open && options[activeIndex]) { event.preventDefault(); select(options[activeIndex]); }
            if (event.key === "Escape") setOpen(false);
          }}
        />
        <span className="absolute right-2 top-2.5 flex items-center gap-1">
          {loading && <LoaderCircle className="h-4 w-4 animate-spin text-muted-foreground" />}
          {value && !disabled && (
            <button
              type="button"
              aria-label="Clear selected value"
              className="rounded p-1 text-muted-foreground hover:bg-muted hover:text-foreground"
              onClick={() => { onChange(""); setQuery(""); setOptions([]); setOpen(false); }}
            >
              <X className="h-4 w-4" />
            </button>
          )}
        </span>
      </div>

      {open && !disabled && (
        <div className={cn("absolute z-50 w-full min-w-[300px] rounded-lg border border-border bg-surface p-2 shadow-2xl dark:border-border dark:bg-surface", menuPlacement === "above" ? "bottom-full mb-1" : "top-full mt-1")} data-placement={menuPlacement}>
          {error && (
            <div className="flex items-center justify-between gap-2 rounded-md bg-danger-surface px-3 py-2 text-xs text-danger dark:bg-danger-solid dark:text-danger" role="alert">
              <span>{error}</span>
              <Button type="button" variant="outline" className="min-h-7 px-2 py-1 text-xs" onClick={() => void runSearch(query)}>
                <RotateCcw className="h-3.5 w-3.5" />Retry
              </Button>
            </div>
          )}
          {!error && query.trim().length < minQueryLength && (
            <p className="px-3 py-3 text-sm text-muted-foreground">Enter at least {minQueryLength} characters.</p>
          )}
          {!error && query.trim().length >= minQueryLength && !loading && options.length === 0 && (
            <p className="px-3 py-3 text-sm text-muted-foreground">{emptyMessage}</p>
          )}
          <div id={`${inputId}-listbox`} role="listbox" className="overflow-y-auto overscroll-contain" style={{ maxHeight: menuListMaxHeight }}>
            {options.map((option, index) => (
              <button
                id={`${inputId}-option-${index}`}
                type="button"
                role="option"
                aria-selected={option.value === value}
                disabled={option.disabled}
                key={option.value}
                className={cn(
                  "flex w-full items-start justify-between gap-3 rounded-md px-3 py-2 text-left text-sm hover:bg-accent-surface focus:bg-accent-surface disabled:cursor-not-allowed disabled:opacity-disabled dark:hover:bg-accent-solid dark:focus:bg-accent-solid",
                  index === activeIndex && "bg-accent-surface dark:bg-accent-solid",
                )}
                onMouseEnter={() => setActiveIndex(index)}
                onClick={() => select(option)}
              >
                <span>
                  <span className="block font-semibold">{option.label}</span>
                  {option.description && <span className="block text-xs text-muted-foreground">{option.description}</span>}
                </span>
                {option.value === value && <Check className="mt-0.5 h-4 w-4 shrink-0 text-accent" />}
              </button>
            ))}
          </div>
          {selected && <p className="mt-1 border-t border-border px-3 py-2 text-xs text-muted-foreground">Selected: {selected.label}</p>}
        </div>
      )}
    </div>
  );
}
