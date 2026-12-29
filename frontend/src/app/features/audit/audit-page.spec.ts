import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { AuditSummary } from '../../core/models/audit.models';
import { AuditPage } from './audit-page';

const SUMMARY: AuditSummary = {
  from: '2026-11-12',
  to: '2026-11-13',
  total: 10,
  succeeded: 9,
  failed: 1,
  avgDurationMs: 4.2,
  p95DurationMs: 9,
  daily: [
    { date: '2026-11-12', total: 4, failed: 0, byModel: { 'loan-eligibility': 4 } },
    { date: '2026-11-13', total: 6, failed: 1, byModel: { 'loan-eligibility': 2, 'insurance-premium': 4 } },
  ],
  byModel: [
    { modelKey: 'loan-eligibility', total: 6, failed: 1, avgDurationMs: 5 },
    { modelKey: 'insurance-premium', total: 4, failed: 0, avgDurationMs: 3 },
  ],
  byVersion: [
    { modelKey: 'loan-eligibility', version: '1.1.0', total: 6, failed: 1 },
    { modelKey: 'insurance-premium', version: '1.0.0', total: 4, failed: 0 },
  ],
  byCaller: [{ caller: 'analyst', total: 10, failed: 1 }],
  outcomes: [
    {
      modelKey: 'loan-eligibility',
      output: 'Eligibility',
      values: [
        { value: 'APPROVED', count: 4 },
        { value: 'DECLINED', count: 2 },
      ],
    },
  ],
  ruleHits: [
    { modelKey: 'loan-eligibility', version: '1.1.0', decision: 'Eligibility', rule: 1, count: 4 },
    { modelKey: 'loan-eligibility', version: '1.1.0', decision: 'Eligibility', rule: 3, count: 2 },
  ],
};

const EMPTY_PAGE = { items: [], page: 0, size: 6, total: 0 };

describe('AuditPage', () => {
  let httpMock: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [AuditPage],
      providers: [provideRouter([]), provideHttpClient(), provideHttpClientTesting()],
    }).compileComponents();
    httpMock = TestBed.inject(HttpTestingController);
  });

  function flushSearches(): void {
    httpMock.match((r) => r.url === '/api/executions').forEach((r) => r.flush(EMPTY_PAGE));
  }

  async function render() {
    const fixture = TestBed.createComponent(AuditPage);
    fixture.detectChanges();
    httpMock.expectOne('/api/models').flush([]);
    const summary = httpMock.expectOne((r) => r.url === '/api/audit/summary');
    expect(summary.request.params.get('modelKey')).toBeNull();
    summary.flush(SUMMARY);
    fixture.detectChanges();
    await fixture.whenStable();
    flushSearches();
    fixture.detectChanges();
    return fixture;
  }

  it('summarizes the range with KPIs and pie charts', async () => {
    const fixture = await render();
    const el = fixture.nativeElement as HTMLElement;

    expect(el.querySelector('.kpis')?.textContent).toContain('10');
    expect(el.querySelector('.kpis')?.textContent).toContain('90%');
    // By rule, status, callers + one outcome donut.
    expect(el.querySelectorAll('app-donut-chart').length).toBe(4);
    expect(el.querySelectorAll('app-donut-chart path.slice').length).toBeGreaterThanOrEqual(2 + 2 + 1 + 2);
    expect(el.textContent).toContain('Eligibility');
  });

  it('opens the busiest rule in the By rule view and shows its matched rows', async () => {
    const fixture = await render();
    const el = fixture.nativeElement as HTMLElement;

    const tab = [...el.querySelectorAll<HTMLButtonElement>('.tabs button')].find((b) => b.textContent?.includes('By rule'))!;
    tab.click();
    fixture.detectChanges();

    const scoped = httpMock.expectOne((r) => r.url === '/api/audit/summary' && r.params.get('modelKey') === 'loan-eligibility');
    httpMock.match((r) => r.url === '/api/audit/summary').forEach((r) => r.flush(SUMMARY));
    scoped.flush(SUMMARY);
    fixture.detectChanges();
    await fixture.whenStable();
    flushSearches();
    fixture.detectChanges();

    expect(el.querySelectorAll('.rule-card').length).toBe(2);
    expect(el.querySelector('.rule-card.active')?.textContent).toContain('loan-eligibility');
    expect([...el.querySelectorAll('.hit-label')].map((e) => e.textContent?.trim())).toEqual(['Row 1', 'Row 3']);
  });
});
