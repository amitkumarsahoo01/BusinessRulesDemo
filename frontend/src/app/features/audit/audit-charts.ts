/**
 * Pure helpers for the audit explorer: UTC day arithmetic, pie/donut geometry and rule-hit grouping.
 * Colors come from the dashboard's validated categorical palette (see dashboard-charts.ts).
 */
import { OTHER_COLOR, SERIES_COLORS } from '../dashboard/dashboard-charts';
import { AuditSummary } from '../../core/models/audit.models';

const DAY_MS = 86_400_000;

/** yyyy-MM-dd for a Date, in UTC. */
export function isoDay(date: Date): string {
  return date.toISOString().slice(0, 10);
}

export function addDays(day: string, n: number): string {
  return isoDay(new Date(Date.parse(`${day}T00:00:00Z`) + n * DAY_MS));
}

export function daysBetween(from: string, to: string): number {
  return Math.round((Date.parse(`${to}T00:00:00Z`) - Date.parse(`${from}T00:00:00Z`)) / DAY_MS) + 1;
}

/** Instants covering whole UTC days [from, to] for the execution search (its `to` is inclusive). */
export function rangeInstants(from: string, to: string): { from: string; to: string } {
  return {
    from: `${from}T00:00:00Z`,
    to: new Date(Date.parse(`${addDays(to, 1)}T00:00:00Z`) - 1).toISOString(),
  };
}

export interface PieInput {
  key: string;
  label: string;
  value: number;
  color: string;
}

export interface PieSlice extends PieInput {
  fraction: number;
  start: number; // radians, 0 = 12 o'clock, clockwise
  end: number;
}

/**
 * Slices largest first; anything past `maxSlices - 1` folds into one neutral "Other" slice so a
 * pie never needs more hues than the palette has. Zero values are dropped.
 */
export function pieSlices(items: PieInput[], maxSlices = 7): PieSlice[] {
  const sorted = items.filter((i) => i.value > 0).sort((a, b) => b.value - a.value);
  let kept = sorted;
  if (sorted.length > maxSlices) {
    kept = sorted.slice(0, maxSlices - 1);
    const rest = sorted.slice(maxSlices - 1).reduce((s, i) => s + i.value, 0);
    kept.push({ key: '__other__', label: `Other (${sorted.length - maxSlices + 1})`, value: rest, color: OTHER_COLOR });
  }
  const total = kept.reduce((s, i) => s + i.value, 0);
  let angle = 0;
  return kept.map((i) => {
    const fraction = total > 0 ? i.value / total : 0;
    const slice = { ...i, fraction, start: angle, end: angle + fraction * 2 * Math.PI };
    angle = slice.end;
    return slice;
  });
}

function point(cx: number, cy: number, r: number, angle: number): string {
  return `${(cx + r * Math.sin(angle)).toFixed(3)} ${(cy - r * Math.cos(angle)).toFixed(3)}`;
}

/** SVG path for a donut segment (or a pie wedge when `inner` is 0). A full circle is drawn as two halves. */
export function arcPath(cx: number, cy: number, outer: number, inner: number, start: number, end: number): string {
  if (end - start >= 2 * Math.PI - 1e-6) {
    const mid = start + Math.PI;
    return arcPath(cx, cy, outer, inner, start, mid) + ' ' + arcPath(cx, cy, outer, inner, mid, start + 2 * Math.PI);
  }
  const large = end - start > Math.PI ? 1 : 0;
  const outerArc = `M ${point(cx, cy, outer, start)} A ${outer} ${outer} 0 ${large} 1 ${point(cx, cy, outer, end)}`;
  if (inner <= 0) {
    return `${outerArc} L ${cx} ${cy} Z`;
  }
  return `${outerArc} L ${point(cx, cy, inner, end)} A ${inner} ${inner} 0 ${large} 0 ${point(cx, cy, inner, start)} Z`;
}

/** Fixed color per category value: alphabetical order across the values given, never by rank. */
export function categoryColors(values: string[]): Map<string, string> {
  const colors = new Map<string, string>();
  [...new Set(values)].sort().forEach((v, i) => colors.set(v, i < SERIES_COLORS.length ? SERIES_COLORS[i] : OTHER_COLOR));
  return colors;
}

/** Compare dotted versions numerically ("1.10.0" > "1.9.2"). */
export function compareVersions(a: string, b: string): number {
  const pa = a.split('.').map((p) => parseInt(p, 10) || 0);
  const pb = b.split('.').map((p) => parseInt(p, 10) || 0);
  for (let i = 0; i < Math.max(pa.length, pb.length); i++) {
    const d = (pa[i] ?? 0) - (pb[i] ?? 0);
    if (d !== 0) return d;
  }
  return 0;
}

export interface RuleHitGroup {
  decision: string;
  total: number;
  max: number;
  rows: { rule: number; count: number }[];
}

/**
 * Matched-row counts for one model version, grouped by decision table, rows in table order.
 * Row numbers only make sense within a single version, so versions are never merged.
 */
export function ruleHitGroups(hits: AuditSummary['ruleHits'], modelKey: string, version: string): RuleHitGroup[] {
  const groups = new Map<string, RuleHitGroup>();
  for (const h of hits) {
    if (h.modelKey !== modelKey || h.version !== version) continue;
    const g = groups.get(h.decision) ?? { decision: h.decision, total: 0, max: 0, rows: [] };
    g.rows.push({ rule: h.rule, count: h.count });
    g.total += h.count;
    g.max = Math.max(g.max, h.count);
    groups.set(h.decision, g);
  }
  return [...groups.values()]
    .map((g) => ({ ...g, rows: g.rows.sort((a, b) => a.rule - b.rule) }))
    .sort((a, b) => a.decision.localeCompare(b.decision));
}
