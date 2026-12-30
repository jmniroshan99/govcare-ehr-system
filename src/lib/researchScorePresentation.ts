/** Presentation scale only. This conversion does not calibrate a model score. */
export function researchScorePercent(score: unknown): number | null {
  return typeof score === "number" && Number.isFinite(score) && score >= 0 && score <= 1 ? score * 100 : null;
}

export function formatResearchScorePercent(score: unknown): string {
  const percent = researchScorePercent(score);
  if (percent == null) return "Unavailable";
  if (percent > 0 && percent < 0.01) return "<0.01%";
  if (percent > 99.99 && percent < 100) return ">99.99%";
  return `${percent.toLocaleString("en", { minimumFractionDigits: 2, maximumFractionDigits: 2 })}%`;
}
