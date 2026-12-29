import { DecimalPipe, PercentPipe } from '@angular/common';
import { Component, computed, input, output, signal } from '@angular/core';
import { PieInput, PieSlice, arcPath, pieSlices } from './audit-charts';

/**
 * Donut (pie) chart with a legend that carries labels, counts and shares, so identity is never
 * color-only. Hovering a slice or legend row highlights it and shows its numbers in the center.
 */
@Component({
  selector: 'app-donut-chart',
  imports: [DecimalPipe, PercentPipe],
  template: `
    <div class="donut" [class.compact]="compact()">
      <svg
        [attr.viewBox]="'0 0 ' + size + ' ' + size"
        role="img"
        [attr.aria-label]="ariaLabel()"
        (mouseleave)="hovered.set(null)"
      >
        @for (s of slices(); track s.key) {
          <path
            [attr.d]="path(s)"
            [attr.fill]="s.color"
            class="slice"
            [class.whole]="s.fraction >= 0.9999"
            [class.dim]="hovered() !== null && hovered() !== s.key"
            [class.clickable]="clickable()"
            (mouseenter)="hovered.set(s.key)"
            (click)="select(s)"
          >
            <title>{{ s.label }}: {{ s.value }} ({{ s.fraction | percent: '1.0-1' }})</title>
          </path>
        }
        <text class="center-value" [attr.x]="size / 2" [attr.y]="size / 2 - 2" text-anchor="middle">
          {{ (focus()?.value ?? total()) | number }}
        </text>
        <text class="center-label" [attr.x]="size / 2" [attr.y]="size / 2 + 16" text-anchor="middle">
          {{ focus() ? (focus()!.fraction | percent: '1.0-1') : centerLabel() }}
        </text>
      </svg>

      <ul class="legend">
        @for (s of slices(); track s.key) {
          <li
            [class.dim]="hovered() !== null && hovered() !== s.key"
            [class.clickable]="clickable() && s.key !== '__other__'"
            (mouseenter)="hovered.set(s.key)"
            (mouseleave)="hovered.set(null)"
            (click)="select(s)"
          >
            <span class="swatch" [style.background]="s.color"></span>
            <span class="name" [title]="s.label">{{ s.label }}</span>
            <span class="count">{{ s.value | number }}</span>
            <span class="pct">{{ s.fraction | percent: '1.0-0' }}</span>
          </li>
        }
      </ul>
    </div>
  `,
  styles: `
    .donut {
      display: flex;
      align-items: center;
      gap: 1.25rem;
    }
    svg {
      width: 148px;
      height: 148px;
      flex: none;
      overflow: visible;
    }
    .compact svg {
      width: 120px;
      height: 120px;
    }
    .slice {
      stroke: var(--color-surface);
      stroke-width: 2px; /* surface gap between slices */
      transition: opacity 0.12s, transform 0.12s;
      transform-origin: center;
    }
    .slice.whole {
      stroke: none;
    }
    .slice.dim,
    .legend li.dim {
      opacity: 0.35;
    }
    .clickable {
      cursor: pointer;
    }
    .center-value {
      font-size: 22px;
      font-weight: 700;
      fill: var(--color-text);
      font-variant-numeric: tabular-nums;
    }
    .center-label {
      font-size: 11px;
      fill: var(--color-muted);
      text-transform: uppercase;
      letter-spacing: 0.05em;
    }
    .compact .center-value {
      font-size: 26px;
    }
    .compact .center-label {
      font-size: 13px;
    }
    .legend {
      list-style: none;
      margin: 0;
      padding: 0;
      flex: 1;
      min-width: 0;
      display: flex;
      flex-direction: column;
      gap: 0.3rem;
      font-size: 0.8rem;
    }
    .legend li {
      display: grid;
      grid-template-columns: 10px minmax(0, 1fr) auto 2.4rem;
      align-items: center;
      gap: 0.5rem;
      padding: 0.2rem 0.35rem;
      border-radius: 6px;
      transition: opacity 0.12s, background 0.12s;
    }
    .legend li:hover {
      background: #f3f4f6;
    }
    .swatch {
      width: 10px;
      height: 10px;
      border-radius: 3px;
    }
    .name {
      color: #374151;
      line-height: 1.25;
      overflow-wrap: anywhere;
    }
    .count {
      font-weight: 650;
      font-variant-numeric: tabular-nums;
    }
    .pct {
      color: var(--color-muted);
      text-align: right;
      font-variant-numeric: tabular-nums;
    }
    @media (max-width: 520px) {
      .donut {
        flex-direction: column;
        align-items: stretch;
      }
      svg {
        align-self: center;
      }
    }
  `,
})
export class DonutChart {
  readonly items = input.required<PieInput[]>();
  readonly centerLabel = input('total');
  readonly ariaLabel = input('Pie chart');
  readonly compact = input(false);
  readonly maxSlices = input(7);
  readonly clickable = input(false);
  readonly sliceClick = output<string>();

  readonly size = 200;
  readonly hovered = signal<string | null>(null);

  readonly slices = computed(() => pieSlices(this.items(), this.maxSlices()));
  readonly total = computed(() => this.slices().reduce((s, i) => s + i.value, 0));
  readonly focus = computed(() => this.slices().find((s) => s.key === this.hovered()) ?? null);

  path(s: PieSlice): string {
    const r = this.size / 2;
    return arcPath(r, r, r - 4, r * 0.62, s.start, s.end);
  }

  select(s: PieSlice): void {
    if (this.clickable() && s.key !== '__other__') {
      this.sliceClick.emit(s.key);
    }
  }
}
