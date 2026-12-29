import { Component, computed, input, output, signal } from '@angular/core';
import { AuditSummary } from '../../core/models/audit.models';
import { formatDay, labelEvery, niceScale } from '../dashboard/dashboard-charts';

type Day = AuditSummary['daily'][number];

/** Stacked executions-per-day columns (one color per rule) with hover tooltip; clicking a day selects it. */
@Component({
  selector: 'app-daily-column-chart',
  template: `
    <div class="chart" (mouseleave)="hovered.set(null)">
      <div class="y-axis" aria-hidden="true">
        @for (t of scale().ticks; track t) {
          <span [style.bottom.%]="(t / scale().max) * 100">{{ t }}</span>
        }
      </div>
      <div class="plot">
        @for (t of scale().ticks; track t) {
          <div class="gridline" [class.baseline]="t === 0" [style.bottom.%]="(t / scale().max) * 100"></div>
        }
        <div class="columns" [class.dense]="daily().length > 45">
          @for (day of daily(); track day.date; let i = $index) {
            <button
              type="button"
              class="col-hit"
              [class.selected]="selected() === day.date"
              [class.dimmed]="hovered() !== null && hovered() !== i"
              (mouseenter)="hovered.set(i)"
              (focus)="hovered.set(i)"
              (blur)="hovered.set(null)"
              (click)="dayClick.emit(day.date)"
              [attr.aria-label]="formatDay(day.date, true) + ': ' + day.total + ' executions'"
            >
              <span class="stack" [style.height.%]="(day.total / scale().max) * 100">
                @for (seg of segments(day); track seg.modelKey) {
                  <span class="seg" [style.flex-grow]="seg.count" [style.background]="seg.color"></span>
                }
              </span>
            </button>
          }
        </div>
        @if (hoveredDay(); as hd) {
          <div class="tooltip" [style]="tooltipStyle(hovered()!)">
            <strong>{{ formatDay(hd.date, true) }}</strong>
            <div class="tt-total">{{ hd.total }} execution{{ hd.total === 1 ? '' : 's' }}</div>
            @for (seg of segments(hd); track seg.modelKey) {
              <div class="tt-row">
                <span class="swatch" [style.background]="seg.color"></span>{{ nameOf()(seg.modelKey) }}<b>{{ seg.count }}</b>
              </div>
            }
            @if (hd.failed > 0) {
              <div class="tt-failed">{{ hd.failed }} failed</div>
            }
          </div>
        }
      </div>
      <div class="x-axis" aria-hidden="true">
        @for (day of daily(); track day.date; let i = $index) {
          <span>{{ showLabel(i) ? formatDay(day.date) : '' }}</span>
        }
      </div>
    </div>
  `,
  styles: `
    .chart { display: grid; grid-template-columns: 2.25rem 1fr; grid-template-rows: 240px auto; }
    .y-axis { position: relative; font-size: 0.7rem; color: var(--color-muted); font-variant-numeric: tabular-nums; }
    .y-axis span { position: absolute; right: 0.5rem; transform: translateY(50%); }
    .plot { position: relative; }
    .gridline { position: absolute; left: 0; right: 0; border-top: 1px solid #f0f1f3; }
    .gridline.baseline { border-top-color: #d1d5db; }
    .columns { position: absolute; inset: 0; display: flex; align-items: flex-end; gap: 2px; }
    .col-hit {
      flex: 1; height: 100%; display: flex; align-items: flex-end; justify-content: center;
      border: none; background: none; padding: 0; cursor: pointer; border-radius: 4px 4px 0 0;
      transition: opacity 0.12s, background 0.12s;
    }
    .col-hit.selected { background: rgba(79, 70, 229, 0.08); }
    .col-hit.selected .stack, .col-hit:focus-visible .stack { outline: 2px solid var(--color-primary); outline-offset: 2px; }
    .col-hit.dimmed { opacity: 0.45; }
    .stack {
      width: min(100%, 22px); display: flex; flex-direction: column; gap: 2px; /* surface gap */
      border-radius: 4px 4px 0 0; overflow: hidden; min-height: 0;
    }
    .columns.dense .stack { gap: 1px; border-radius: 2px 2px 0 0; }
    .seg { flex-basis: 0; min-height: 2px; }
    .x-axis { grid-column: 2; display: flex; gap: 2px; padding-top: 0.4rem; }
    .x-axis span {
      flex: 1; min-width: 0; font-size: 0.68rem; color: var(--color-muted);
      white-space: nowrap; display: flex; justify-content: center;
    }
    .tooltip {
      position: absolute; top: 0; min-width: 10rem; background: #111827; color: #f9fafb;
      border-radius: 8px; padding: 0.55rem 0.7rem; font-size: 0.75rem; pointer-events: none;
      box-shadow: 0 8px 20px rgba(0, 0, 0, 0.2); z-index: 2;
    }
    .tt-total { color: #d1d5db; margin: 0.1rem 0 0.35rem; }
    .tt-row { display: flex; align-items: center; gap: 0.4rem; }
    .tt-row b { margin-left: auto; padding-left: 0.75rem; font-variant-numeric: tabular-nums; }
    .tt-failed { margin-top: 0.3rem; color: #fca5a5; }
    .swatch { display: inline-block; width: 10px; height: 10px; border-radius: 3px; flex: none; }
  `,
})
export class DailyColumnChart {
  readonly daily = input.required<Day[]>();
  readonly colorOf = input.required<(modelKey: string) => string>();
  readonly nameOf = input.required<(modelKey: string) => string>();
  readonly selected = input<string | null>(null);
  readonly dayClick = output<string>();

  readonly hovered = signal<number | null>(null);
  readonly formatDay = formatDay;

  readonly scale = computed(() => niceScale(Math.max(0, ...this.daily().map((d) => d.total))));
  readonly labelStep = computed(() => labelEvery(this.daily().length, 10));
  readonly hoveredDay = computed(() => {
    const i = this.hovered();
    return i === null ? null : (this.daily()[i] ?? null);
  });

  /** Top of the column first, so the rounded cap sits on the top segment. */
  segments(day: Day): { modelKey: string; count: number; color: string }[] {
    return Object.entries(day.byModel)
      .filter(([, count]) => count > 0)
      .sort(([a], [b]) => a.localeCompare(b))
      .map(([modelKey, count]) => ({ modelKey, count, color: this.colorOf()(modelKey) }))
      .reverse();
  }

  showLabel(index: number): boolean {
    return (this.daily().length - 1 - index) % this.labelStep() === 0;
  }

  /** Beside the hovered column, on whichever side has room, so it never covers the bar being read. */
  tooltipStyle(index: number): Record<string, string> {
    const n = this.daily().length || 1;
    const offset = (0.5 / n) * 100 + 1;
    const center = ((index + 0.5) / n) * 100;
    return center < 50 ? { left: `${center + offset}%` } : { right: `${100 - center + offset}%` };
  }
}
