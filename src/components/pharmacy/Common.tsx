import { useEffect, useRef, type ReactNode } from "react";
import { ChevronLeft, ChevronRight, X, ClipboardList } from "lucide-react";
import { useTranslation } from "react-i18next";
import "./languages";

export function useText() {
  const { t } = useTranslation("pharmacy");
  return (key: string) =>
    t(key, {
      defaultValue: key.replaceAll("_", " ").replace(/^./, (c) => c.toUpperCase()),
      keySeparator: false,
    });
}
export function Chip({ value }: { value: string }) {
  const t = useText();
  const tone = ["rejected", "cancelled", "critical", "stat", "expired", "out", "urgent"].includes(value)
    ? "danger"
    : [
          "pending",
          "pending_verification",
          "partially_dispensed",
          "clarification_requested",
          "near",
          "low",
        ].includes(value)
      ? "warn"
      : ["verified", "available", "dispensed", "ready"].includes(value)
        ? "good"
        : "info";
  return <span className={"rx-chip " + tone}>{t(value)}</span>;
}
export function Pages({ page, set, total }: { page: number; set: (n: number) => void; total: number }) {
  const t = useText();
  if (total <= 1) return null;
  return (
    <div className="rx-line rx-pages">
      <button aria-label={t("Previous")} disabled={page <= 1} onClick={() => set(page - 1)}>
        <ChevronLeft />
      </button>
      {page} / {total}
      <button aria-label={t("Next")} disabled={page >= total} onClick={() => set(page + 1)}>
        <ChevronRight />
      </button>
    </div>
  );
}
export function Empty({ text, children }: { text: string; children?: ReactNode }) {
  const t = useText();
  return (
    <div className="rx-empty">
      <ClipboardList />
      <p>{t(text)}</p>
      {children}
    </div>
  );
}
export function Modal({
  title,
  children,
  close,
  busy,
}: {
  title: string;
  children: ReactNode;
  close: () => void;
  busy?: boolean;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  const t = useText();
  useEffect(() => {
    const el = ref.current!;
    el.showModal();
    return () => el.close();
  }, []);
  return (
    <dialog
      className="rx-modal"
      ref={ref}
      aria-label={title}
      onCancel={(e) => {
        e.preventDefault();
        if (!busy) close();
      }}
    >
      <div className="rx-line">
        <h2>{title}</h2>
        <button className="push" disabled={busy} onClick={close} aria-label={t("Close")}>
          <X />
        </button>
      </div>
      {children}
    </dialog>
  );
}
