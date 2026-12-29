import { OTHER_COLOR } from '../dashboard/dashboard-charts';
import {
  addDays,
  arcPath,
  compareVersions,
  daysBetween,
  pieSlices,
  rangeInstants,
  ruleHitGroups,
} from './audit-charts';

describe('audit chart helpers', () => {
  it('does UTC day arithmetic across month ends', () => {
    expect(addDays('2026-10-31', 1)).toBe('2026-11-01');
    expect(addDays('2026-11-01', -1)).toBe('2026-10-31');
    expect(daysBetween('2026-11-01', '2026-11-07')).toBe(7);
    expect(rangeInstants('2026-11-01', '2026-11-01')).toEqual({
      from: '2026-11-01T00:00:00Z',
      to: '2026-11-01T23:59:59.999Z',
    });
  });

  it('builds pie slices largest first, covering the full circle', () => {
    const slices = pieSlices([
      { key: 'a', label: 'A', value: 1, color: '#1' },
      { key: 'b', label: 'B', value: 3, color: '#2' },
      { key: 'z', label: 'Z', value: 0, color: '#3' },
    ]);
    expect(slices.map((s) => s.key)).toEqual(['b', 'a']);
    expect(slices[0].fraction).toBeCloseTo(0.75);
    expect(slices[1].end).toBeCloseTo(2 * Math.PI);
  });

  it('folds the tail into a neutral Other slice instead of inventing hues', () => {
    const items = Array.from({ length: 10 }, (_, i) => ({ key: `k${i}`, label: `K${i}`, value: 10 - i, color: '#c' }));
    const slices = pieSlices(items, 5);
    expect(slices).toHaveLength(5);
    expect(slices[4].key).toBe('__other__');
    expect(slices[4].color).toBe(OTHER_COLOR);
    expect(slices[4].value).toBe(6 + 5 + 4 + 3 + 2 + 1);
  });

  it('draws a full-circle slice as two arcs so SVG does not collapse it', () => {
    const path = arcPath(50, 50, 40, 25, 0, 2 * Math.PI);
    expect(path.match(/A 40 40/g)).toHaveLength(2);
  });

  it('compares versions numerically', () => {
    expect(compareVersions('1.10.0', '1.9.2')).toBeGreaterThan(0);
    expect(compareVersions('1.1', '1.1.0')).toBe(0);
  });

  it('groups rule hits per decision for one version only, rows in table order', () => {
    const groups = ruleHitGroups(
      [
        { modelKey: 'loan', version: '1.1.0', decision: 'Eligibility', rule: 3, count: 4 },
        { modelKey: 'loan', version: '1.1.0', decision: 'Eligibility', rule: 1, count: 9 },
        { modelKey: 'loan', version: '1.0.0', decision: 'Eligibility', rule: 1, count: 50 },
        { modelKey: 'other', version: '1.1.0', decision: 'Eligibility', rule: 1, count: 50 },
      ],
      'loan',
      '1.1.0',
    );
    expect(groups).toHaveLength(1);
    expect(groups[0].rows).toEqual([
      { rule: 1, count: 9 },
      { rule: 3, count: 4 },
    ]);
    expect(groups[0].total).toBe(13);
    expect(groups[0].max).toBe(9);
  });
});
