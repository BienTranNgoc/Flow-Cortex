import { describeVendorWait, etaMinutesText } from './vendorWaitText';

describe('describeVendorWait', () => {
  it('maps each phase to its sentence key', () => {
    expect(describeVendorWait({ phase: 'starting_machine', reportedAt: 't' }).sentenceKey).toBe(
      'workflow.step.activity.wait.starting_machine',
    );
    expect(describeVendorWait({ phase: 'rendering', reportedAt: 't' }).sentenceKey).toBe(
      'workflow.step.activity.wait.rendering',
    );
    expect(describeVendorWait({ phase: 'no_capacity', reportedAt: 't' }).sentenceKey).toBe(
      'workflow.step.activity.wait.no_capacity',
    );
    expect(
      describeVendorWait({ phase: 'in_queue', queuePosition: 3, reportedAt: 't' }),
    ).toMatchObject({ sentenceKey: 'workflow.step.activity.wait.in_queue', params: { n: 3 } });
  });

  it('reads a queue place of 0 or none as the plain queue sentence', () => {
    for (const wait of [
      { phase: 'in_queue', queuePosition: 0, reportedAt: 't' },
      { phase: 'in_queue', reportedAt: 't' },
    ] as const) {
      expect(describeVendorWait(wait).sentenceKey).toBe('workflow.step.activity.wait.in_queue_plain');
    }
  });

  it('asks the member to keep waiting only while the clip has not started rendering', () => {
    const hint = (phase: 'in_queue' | 'starting_machine' | 'no_capacity' | 'rendering') =>
      describeVendorWait({ phase, reportedAt: 't' }).closeHint;

    expect([hint('in_queue'), hint('starting_machine'), hint('no_capacity')]).toEqual([
      true,
      true,
      true,
    ]);
    expect(hint('rendering')).toBe(false);
  });

  it('carries the estimate in whole minutes', () => {
    expect(
      describeVendorWait({
        phase: 'starting_machine',
        etaMinSeconds: 420,
        etaMaxSeconds: 660,
        reportedAt: 't',
      }).eta,
    ).toBe('7–11');
  });
});

describe('etaMinutesText', () => {
  it('rounds both ends up to whole minutes and joins them with an en dash', () => {
    expect(etaMinutesText(420, 660)).toBe('7–11');
    expect(etaMinutesText(61, 119)).toBe('2');
  });

  it('writes a single number when both ends are the same minute', () => {
    expect(etaMinutesText(600, 600)).toBe('10');
    expect(etaMinutesText(30, 50)).toBe('1');
  });

  it('has no estimate when the upper end is 0 or missing', () => {
    expect(etaMinutesText(0, 0)).toBeNull();
    expect(etaMinutesText(undefined, undefined)).toBeNull();
    expect(etaMinutesText(30, undefined)).toBeNull();
  });

  it('uses the upper end alone when the lower end is missing', () => {
    expect(etaMinutesText(undefined, 90)).toBe('2');
  });
});
