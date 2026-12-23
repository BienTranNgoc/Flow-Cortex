import { axisShare, axisTicks, chartTicks, MAX_SLICES, parseChart, pieSlices } from './chartModel';

const chart = (type: string, rows: unknown[], values = ['n']) =>
  JSON.stringify({ chart: { type, title: 'T', label: 'k', values }, rows });

describe('parseChart', () => {
  it('reads the labels and the numbers, a blank or endless cell as no value', () => {
    const data = parseChart(chart('line', [{ k: 'a', n: 2 }, { k: 'b', n: null }]))!;

    expect(data.type).toBe('line');
    expect(data.points).toEqual([
      { label: 'a', values: [2] },
      { label: 'b', values: [null] },
    ]);
    expect(data.columns).toEqual(['k', 'n']);
    const endless = parseChart('{"chart":{"type":"bar","label":"k","values":["n"]},"rows":[{"k":"a","n":1e999}]}');
    expect(endless?.points[0]?.values).toEqual([null]);
  });

  it('is null for anything that is not a chart', () => {
    for (const text of [undefined, '', 'text', '[]', '{"rows":[]}', chart('radar', []), chart('bar', [], [])]) {
      expect(parseChart(text)).toBeNull();
    }
  });

  it('draws a pie with a negative or an empty total as bars', () => {
    expect(parseChart(chart('pie', [{ k: 'a', n: -1 }, { k: 'b', n: 3 }]))?.type).toBe('bar');
    expect(parseChart(chart('pie', [{ k: 'a', n: 0 }]))?.type).toBe('bar');
    expect(parseChart(chart('pie', [{ k: 'a', n: 1 }]))?.type).toBe('pie');
  });
});

describe('the axis', () => {
  it('uses round steps that cover every value', () => {
    expect(axisTicks(0, 97)).toEqual([0, 20, 40, 60, 80, 100]);
    expect(axisTicks(-3, 7)).toEqual([-4, -2, 0, 2, 4, 6, 8]);
    expect(axisTicks(0, 0.3)).toEqual([0, 0.1, 0.2, 0.3]);
  });

  it('has two ends even when every value is the same or none is there', () => {
    expect(axisTicks(5, 5).length).toBeGreaterThanOrEqual(2);
    expect(chartTicks('line', [{ label: 'a', values: [null] }]).length).toBeGreaterThanOrEqual(2);
  });

  it('gives distinct finite ticks around any finite value, however large or small', () => {
    const max = Number.MAX_VALUE;
    const spans: [number, number][] = [
      [5e12, 5e12],
      [1e17, 1e17],
      [-1e17, -1e17],
      [1e17, 1e17 + 16],
      [5e12, 5e12 + 0.001],
      [max, max],
      [-max, max],
      [0, max],
      [0, Number.MIN_VALUE],
      [Number.MIN_VALUE, Number.MIN_VALUE],
      [0, 0],
    ];
    for (const [min, high] of spans) {
      const ticks = axisTicks(min, high);
      const name = `${min} to ${high}: ${ticks.join(', ')}`;

      expect(ticks.length, name).toBeGreaterThanOrEqual(2);
      expect(ticks.length, name).toBeLessThanOrEqual(12);
      expect(ticks.every(Number.isFinite), name).toBe(true);
      expect(new Set(ticks).size, name).toBe(ticks.length);
      expect(ticks[0]!, name).toBeLessThanOrEqual(min);
      expect(ticks.at(-1)!, name).toBeGreaterThanOrEqual(high);
      for (const value of [min, high]) {
        expect(axisShare(value, ticks), name).toBeGreaterThanOrEqual(0);
        expect(axisShare(value, ticks), name).toBeLessThanOrEqual(1);
      }
    }
  });

  it('starts bars at zero and lets a line start higher', () => {
    const points = [{ label: 'a', values: [1000] }, { label: 'b', values: [1010] }];

    expect(chartTicks('bar', points)[0]).toBe(0);
    expect(chartTicks('line', points)[0]).toBe(1000);
  });
});

describe('pieSlices', () => {
  it('orders the slices by size and joins what has no colour left', () => {
    const points = Array.from({ length: 9 }, (_, i) => ({ label: `l${i}`, values: [i] }));
    const slices = pieSlices(points);

    expect(slices).toHaveLength(MAX_SLICES);
    expect(slices[0]).toEqual({ label: 'l8', value: 8, share: 8 / 36 });
    expect(slices.at(-1)).toMatchObject({ label: null, value: 1 + 2 + 3 });
    expect(slices.reduce((sum, slice) => sum + slice.share, 0)).toBeCloseTo(1);
  });

  it('keeps finite shares when the total is larger than a number can hold', () => {
    const points = Array.from({ length: 8 }, (_, i) => ({ label: `l${i}`, values: [Number.MAX_VALUE] }));
    const slices = pieSlices(points);

    expect(slices[0]?.share).toBeCloseTo(1 / 8);
    expect(slices.at(-1)?.share).toBeCloseTo(3 / 8);
    expect(slices.every((slice) => Number.isFinite(slice.value))).toBe(true);
  });
});
