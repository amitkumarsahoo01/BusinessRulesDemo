import { DatePipe } from '@angular/common';
import { Component, effect, inject, input, signal, untracked } from '@angular/core';
import { RouterLink } from '@angular/router';
import { ExecutionsApiService } from '../../core/api/executions-api.service';
import { ExecutionSearchFilter, ExecutionSummary, PageResult } from '../../core/models/audit.models';

/** Paged list of executions for a filter; reloads (back to page 1) whenever the filter changes. */
@Component({
  selector: 'app-execution-table',
  imports: [RouterLink, DatePipe],
  template: `
    @if (loading() && !result()) {
      <p class="muted">Loading…</p>
    } @else if (error()) {
      <p class="muted error">Could not load executions.</p>
    } @else if (!result() || result()!.items.length === 0) {
      <p class="muted">No executions match.</p>
    } @else {
      <div class="table-wrap" [class.busy]="loading()">
        <table class="data-table">
          <thead>
            <tr>
              <th>Executed (UTC)</th>
              @if (showModel()) {
                <th>Rule</th>
              }
              <th>Version</th>
              <th>Caller</th>
              <th>Status</th>
              <th class="num">Duration</th>
            </tr>
          </thead>
          <tbody>
            @for (e of result()!.items; track e.id) {
              <tr>
                <td>
                  <a [routerLink]="['/audit', e.id]">{{ e.executedAt | date: 'MMM d, y, HH:mm:ss' : 'UTC' }}</a>
                </td>
                @if (showModel()) {
                  <td>{{ e.modelKey }}</td>
                }
                <td><span class="ver">v{{ e.version }}</span></td>
                <td>{{ e.caller }}</td>
                <td><span class="status-pill" [class]="e.status.toLowerCase()">{{ e.status }}</span></td>
                <td class="num">{{ e.durationMs }} ms</td>
              </tr>
            }
          </tbody>
        </table>
      </div>
      @if (result()!.total > pageSize()) {
        <div class="pager">
          <button type="button" class="btn" [disabled]="page() === 0" (click)="go(-1)">← Prev</button>
          <span>
            {{ page() * pageSize() + 1 }}–{{ min((page() + 1) * pageSize(), result()!.total) }} of {{ result()!.total }}
          </span>
          <button type="button" class="btn" [disabled]="(page() + 1) * pageSize() >= result()!.total" (click)="go(1)">
            Next →
          </button>
        </div>
      }
    }
  `,
  styles: `
    .muted {
      color: var(--color-muted);
      font-size: 0.85rem;
      margin: 0.5rem 0;
    }
    .muted.error {
      color: var(--color-danger);
    }
    .table-wrap {
      overflow-x: auto;
      transition: opacity 0.15s;
    }
    .table-wrap.busy {
      opacity: 0.55;
    }
    .num {
      text-align: right !important;
      font-variant-numeric: tabular-nums;
    }
    .ver {
      font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
      font-size: 0.78rem;
      color: #4b5563;
    }
    td a {
      color: var(--color-primary);
      text-decoration: none;
      font-weight: 600;
    }
    td a:hover {
      text-decoration: underline;
    }
    .pager {
      display: flex;
      align-items: center;
      justify-content: flex-end;
      gap: 0.75rem;
      margin-top: 0.75rem;
      font-size: 0.8rem;
      color: var(--color-muted);
    }
  `,
})
export class ExecutionTable {
  private readonly api = inject(ExecutionsApiService);

  /** Filter without paging; page and size are owned by the table. */
  readonly filter = input.required<Omit<ExecutionSearchFilter, 'page' | 'size'>>();
  readonly pageSize = input(10);
  readonly showModel = input(true);

  readonly result = signal<PageResult<ExecutionSummary> | null>(null);
  readonly loading = signal(false);
  readonly error = signal(false);
  readonly page = signal(0);

  readonly min = Math.min;

  constructor() {
    effect(() => {
      this.filter();
      this.pageSize();
      untracked(() => {
        this.page.set(0);
        this.load();
      });
    });
  }

  go(delta: number): void {
    this.page.update((p) => Math.max(0, p + delta));
    this.load();
  }

  private seq = 0;

  private load(): void {
    const seq = ++this.seq; // a slower, older response must not overwrite a newer one
    this.loading.set(true);
    this.error.set(false);
    this.api.search({ ...this.filter(), page: this.page(), size: this.pageSize() }).subscribe({
      next: (r) => {
        if (seq !== this.seq) return;
        this.result.set(r);
        this.loading.set(false);
      },
      error: () => {
        if (seq !== this.seq) return;
        this.error.set(true);
        this.loading.set(false);
      },
    });
  }
}
