import { DecimalPipe, PercentPipe } from '@angular/common';
import { Component, computed, effect, inject, signal, untracked } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { ExecutionsApiService } from '../../core/api/executions-api.service';
import { ModelsApiService } from '../../core/api/models-api.service';
import { AuditSummary, ExecutionSearchFilter } from '../../core/models/audit.models';
import { ModelSummary } from '../../core/models/rules.models';
import { OTHER_COLOR, formatDay, seriesColors } from '../dashboard/dashboard-charts';
import {
  PieInput,
  addDays,
  categoryColors,
  compareVersions,
  daysBetween,
  isoDay,
  rangeInstants,
  ruleHitGroups,
} from './audit-charts';
import { DailyColumnChart } from './daily-column-chart';
import { DonutChart } from './donut-chart';
import { ExecutionTable } from './execution-table';

export type AuditView = 'summary' | 'rules' | 'dates' | 'all';

type Day = AuditSummary['daily'][number];

const VIEWS: AuditView[] = ['summary', 'rules', 'dates', 'all'];
const STATUS_COLORS = { SUCCEEDED: '#1baf7a', FAILED: '#e34948' };

@Component({
  selector: 'app-audit-page',
  imports: [DecimalPipe, PercentPipe, FormsModule, DonutChart, DailyColumnChart, ExecutionTable],
  templateUrl: './audit-page.html',
  styleUrl: './audit-page.scss',
})
export class AuditPage {
  private readonly api = inject(ExecutionsApiService);
  private readonly modelsApi = inject(ModelsApiService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);

  readonly presets = [7, 30, 90];
  readonly tabs: { id: AuditView; label: string }[] = [
    { id: 'summary', label: 'Summary' },
    { id: 'rules', label: 'By rule' },
    { id: 'dates', label: 'By date' },
    { id: 'all', label: 'All executions' },
  ];
  readonly formatDay = formatDay;

  // ---- state (mirrored into the URL so views are linkable and survive back/forward) ----
  readonly view = signal<AuditView>('summary');
  readonly to = signal(isoDay(new Date()));
  readonly from = signal(addDays(isoDay(new Date()), -29));
  readonly model = signal<string | null>(null);
  readonly selectedDay = signal<string | null>(null);
  readonly ruleVersion = signal<string | null>(null);
  readonly customOpen = signal(false);

  // "All executions" filters
  readonly statusFilter = signal('');
  readonly callerFilter = signal('');
  callerDraft = '';

  // ---- data ----
  readonly models = signal<ModelSummary[]>([]);
  /** Everything in range, all models: feeds the rule list and model colors. */
  readonly overall = signal<AuditSummary | null>(null);
  /** In range and narrowed to the selected model (same object as `overall` when none is selected). */
  readonly scoped = signal<AuditSummary | null>(null);
  readonly loading = signal(true);
  readonly error = signal<string | null>(null);

  private requestSeq = 0;

  constructor() {
    const q = this.route.snapshot.queryParamMap;
    const view = q.get('view') as AuditView | null;
    if (view && VIEWS.includes(view)) this.view.set(view);
    const from = q.get('from');
    const to = q.get('to');
    if (from && to && /^\d{4}-\d{2}-\d{2}$/.test(from) && /^\d{4}-\d{2}-\d{2}$/.test(to) && from <= to) {
      this.from.set(from);
      this.to.set(to);
    }
    this.model.set(q.get('model'));
    this.selectedDay.set(q.get('day'));

    this.modelsApi.listModels().subscribe({ next: (m) => this.models.set(m), error: () => {} });

    effect(() => {
      const range = [this.from(), this.to(), this.model()] as const;
      untracked(() => this.load(...range));
    });

    effect(() => {
      const queryParams = {
        view: this.view() === 'summary' ? null : this.view(),
        from: this.from(),
        to: this.to(),
        model: this.model(),
        day: this.view() === 'dates' ? this.selectedDay() : null,
      };
      untracked(() => this.router.navigate([], { queryParams, replaceUrl: true }));
    });
  }

  private load(from: string, to: string, model: string | null): void {
    const seq = ++this.requestSeq;
    this.loading.set(true);
    this.error.set(null);
    this.api.summary(from, to).subscribe({
      next: (all) => {
        if (seq !== this.requestSeq) return;
        this.overall.set(all);
        if (!model) {
          this.scoped.set(all);
          this.loading.set(false);
        }
      },
      error: () => this.fail(seq),
    });
    if (model) {
      this.api.summary(from, to, model).subscribe({
        next: (s) => {
          if (seq !== this.requestSeq) return;
          this.scoped.set(s);
          this.loading.set(false);
        },
        error: () => this.fail(seq),
      });
    }
  }

  private fail(seq: number): void {
    if (seq === this.requestSeq) {
      this.error.set('Could not load audit statistics.');
      this.loading.set(false);
    }
  }

  // ---- controls ----
  setView(view: AuditView): void {
    this.view.set(view);
    if (view === 'rules' && !this.model()) {
      const busiest = this.overall()?.byModel[0]?.modelKey;
      if (busiest) this.model.set(busiest);
    }
  }

  setPreset(days: number): void {
    const today = isoDay(new Date());
    this.customOpen.set(false);
    this.to.set(today);
    this.from.set(addDays(today, -(days - 1)));
  }

  readonly activePreset = computed(() => {
    const today = isoDay(new Date());
    if (this.to() !== today) return null;
    const n = daysBetween(this.from(), this.to());
    return this.presets.includes(n) ? n : null;
  });

  setCustomRange(from: string, to: string): void {
    if (!from || !to) return;
    const [a, b] = from <= to ? [from, to] : [to, from];
    if (daysBetween(a, b) > 366) {
      this.error.set('Pick a range of at most 366 days.');
      return;
    }
    this.from.set(a);
    this.to.set(b);
  }

  setModel(modelKey: string | null): void {
    this.model.set(modelKey || null);
    this.ruleVersion.set(null);
  }

  openRule(modelKey: string): void {
    this.setModel(modelKey);
    this.view.set('rules');
  }

  openDay(day: string): void {
    this.selectedDay.set(day);
    this.view.set('dates');
  }

  applyCaller(): void {
    this.callerFilter.set(this.callerDraft.trim());
  }

  // ---- shared derived data ----
  readonly rangeLabel = computed(() => {
    const f = this.from();
    const t = this.to();
    const year = (d: string) => d.slice(0, 4);
    const sameYear = year(f) === year(t);
    return `${formatDay(f)}${sameYear ? '' : ', ' + year(f)} – ${formatDay(t)}, ${year(t)} · ${daysBetween(f, t)} days`;
  });

  readonly colors = computed(() =>
    seriesColors([...this.models().map((m) => m.modelKey), ...(this.overall()?.byModel.map((m) => m.modelKey) ?? [])]),
  );

  colorOf(modelKey: string): string {
    return this.colors().get(modelKey) ?? OTHER_COLOR;
  }

  modelName(modelKey: string): string {
    return this.models().find((m) => m.modelKey === modelKey)?.name ?? modelKey;
  }

  readonly colorFn = (modelKey: string) => this.colorOf(modelKey);
  readonly nameFn = (modelKey: string) => this.modelName(modelKey);

  readonly successRate = computed(() => {
    const s = this.scoped();
    return s && s.total > 0 ? s.succeeded / s.total : null;
  });

  readonly baseFilter = computed<Omit<ExecutionSearchFilter, 'page' | 'size'>>(() => ({
    ...rangeInstants(this.from(), this.to()),
    modelKey: this.model() ?? undefined,
  }));

  // ---- summary view ----
  readonly byRulePie = computed<PieInput[]>(() =>
    (this.overall()?.byModel ?? []).map((m) => ({
      key: m.modelKey,
      label: this.modelName(m.modelKey),
      value: m.total,
      color: this.colorOf(m.modelKey),
    })),
  );

  readonly statusPie = computed<PieInput[]>(() => {
    const s = this.scoped();
    if (!s) return [];
    return [
      { key: 'SUCCEEDED', label: 'Succeeded', value: s.succeeded, color: STATUS_COLORS.SUCCEEDED },
      { key: 'FAILED', label: 'Failed', value: s.failed, color: STATUS_COLORS.FAILED },
    ];
  });

  readonly callerPie = computed<PieInput[]>(() => {
    const callers = this.scoped()?.byCaller ?? [];
    const colors = categoryColors(callers.map((c) => c.caller));
    return callers.map((c) => ({ key: c.caller, label: c.caller, value: c.total, color: colors.get(c.caller)! }));
  });

  readonly versionPie = computed<PieInput[]>(() => {
    const versions = this.scoped()?.byVersion ?? [];
    const colors = categoryColors(versions.map((v) => v.version));
    return versions.map((v) => ({
      key: v.version,
      label: `v${v.version}`,
      value: v.total,
      color: colors.get(v.version)!,
    }));
  });

  readonly outcomePies = computed(() =>
    (this.scoped()?.outcomes ?? []).map((o) => {
      const colors = categoryColors(o.values.map((v) => v.value));
      return {
        id: `${o.modelKey}/${o.output}`,
        modelKey: o.modelKey,
        output: o.output,
        items: o.values.map((v) => ({ key: v.value, label: v.value, value: v.count, color: colors.get(v.value)! })),
      };
    }),
  );

  readonly activeRuleCount = computed(() => this.scoped()?.byModel.length ?? 0);

  readonly busiestDay = computed(() =>
    (this.scoped()?.daily ?? []).reduce<Day | null>((best, d) => (d.total > (best?.total ?? 0) ? d : best), null),
  );

  readonly sparkMax = computed(() => Math.max(1, ...(this.scoped()?.daily.map((d) => d.total) ?? [1])));

  // ---- by rule view ----
  readonly ruleCards = computed(() => {
    const activity = new Map((this.overall()?.byModel ?? []).map((m) => [m.modelKey, m]));
    const keys = new Set([...this.models().map((m) => m.modelKey), ...activity.keys()]);
    return [...keys]
      .map((key) => {
        const a = activity.get(key);
        return {
          modelKey: key,
          name: this.modelName(key),
          total: a?.total ?? 0,
          failed: a?.failed ?? 0,
          avgDurationMs: a?.avgDurationMs ?? 0,
          color: this.colorOf(key),
        };
      })
      .sort((x, y) => y.total - x.total || x.name.localeCompare(y.name));
  });

  readonly ruleMax = computed(() => Math.max(1, ...this.ruleCards().map((c) => c.total)));

  readonly ruleVersions = computed(() => {
    const model = this.model();
    const versions = new Set(
      (this.scoped()?.ruleHits ?? []).filter((h) => h.modelKey === model).map((h) => h.version),
    );
    return [...versions].sort(compareVersions).reverse();
  });

  readonly activeRuleVersion = computed(() => {
    const chosen = this.ruleVersion();
    const versions = this.ruleVersions();
    return chosen && versions.includes(chosen) ? chosen : (versions[0] ?? null);
  });

  readonly hitGroups = computed(() => {
    const model = this.model();
    const version = this.activeRuleVersion();
    return model && version ? ruleHitGroups(this.scoped()?.ruleHits ?? [], model, version) : [];
  });

  // ---- by date view ----
  /** The clicked day, else the most recent day with activity. */
  readonly activeDay = computed<Day | null>(() => {
    const daily = this.scoped()?.daily ?? [];
    const chosen = daily.find((d) => d.date === this.selectedDay());
    return chosen ?? [...daily].reverse().find((d) => d.total > 0) ?? null;
  });

  readonly dayPie = computed<PieInput[]>(() => {
    const day = this.activeDay();
    if (!day) return [];
    return Object.entries(day.byModel).map(([key, value]) => ({
      key,
      label: this.modelName(key),
      value,
      color: this.colorOf(key),
    }));
  });

  readonly dayFilter = computed<Omit<ExecutionSearchFilter, 'page' | 'size'>>(() => {
    const day = this.activeDay()?.date ?? this.to();
    return { ...rangeInstants(day, day), modelKey: this.model() ?? undefined };
  });

  readonly weekdayTotals = computed(() => {
    const names = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'];
    const totals = names.map((name) => ({ name, total: 0, days: 0 }));
    for (const d of this.scoped()?.daily ?? []) {
      const w = new Date(`${d.date}T00:00:00Z`).getUTCDay();
      totals[w].total += d.total;
      totals[w].days += 1;
    }
    const ordered = [...totals.slice(1), totals[0]]; // Mon..Sun
    const max = Math.max(1, ...ordered.map((t) => (t.days ? t.total / t.days : 0)));
    return ordered.map((t) => ({ ...t, avg: t.days ? t.total / t.days : 0, share: t.days ? t.total / t.days / max : 0 }));
  });

  // ---- all executions view ----
  readonly allFilter = computed<Omit<ExecutionSearchFilter, 'page' | 'size'>>(() => ({
    ...this.baseFilter(),
    status: this.statusFilter() || undefined,
    caller: this.callerFilter() || undefined,
  }));

  share(count: number, total: number): number {
    return total > 0 ? count / total : 0;
  }
}
