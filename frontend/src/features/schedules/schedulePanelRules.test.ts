import {
  DAYS_OF_MONTH,
  EMPTY_FORM,
  INPUT_LIMIT,
  TIME_OPTIONS,
  buildPayload,
  formFromSchedule,
  formatNextRun,
  overInputLimit,
  timeZoneOptions,
} from './schedulePanelRules';
import { schedule } from './schedulesFixtures';

describe('buildPayload', () => {
  it('drops dayOfWeek and dayOfMonth for a daily schedule', () => {
    const body = buildPayload({ ...EMPTY_FORM, frequency: 'daily', dayOfWeek: 'friday', dayOfMonth: 9 });

    expect(body).toEqual({
      frequency: 'daily',
      time: '08:00',
      timezone: 'Asia/Ho_Chi_Minh',
      active: true,
      acknowledgeCost: false,
    });
  });

  it('keeps dayOfWeek and drops dayOfMonth for a weekly schedule', () => {
    const body = buildPayload({
      ...EMPTY_FORM,
      frequency: 'weekly',
      dayOfWeek: 'monday',
      dayOfMonth: 9,
      time: '08:15',
    });

    expect(body).toMatchObject({ frequency: 'weekly', dayOfWeek: 'monday', time: '08:15' });
    expect(body).not.toHaveProperty('dayOfMonth');
  });

  it('keeps dayOfMonth and drops dayOfWeek for a monthly schedule, and sends input only when typed', () => {
    const monthly = buildPayload({ ...EMPTY_FORM, frequency: 'monthly', dayOfMonth: 28, input: 'hi' });

    expect(monthly).toMatchObject({ frequency: 'monthly', dayOfMonth: 28, input: 'hi' });
    expect(monthly).not.toHaveProperty('dayOfWeek');
    expect(buildPayload(EMPTY_FORM)).not.toHaveProperty('input');
  });
});

describe('the form choices', () => {
  it('offers a 15-minute grid: 96 times, every minute 00, 15, 30 or 45', () => {
    expect(TIME_OPTIONS).toHaveLength(96);
    for (const time of TIME_OPTIONS) expect(time).toMatch(/^([01]\d|2[0-3]):(00|15|30|45)$/);
  });

  it('offers the days 1 to 28 and no 29, 30 or 31', () => {
    expect(DAYS_OF_MONTH[0]).toBe(1);
    expect(DAYS_OF_MONTH.at(-1)).toBe(28);
    expect(DAYS_OF_MONTH).toHaveLength(28);
  });

  it('refuses an input of 10001 characters and accepts 10000', () => {
    expect(overInputLimit('x'.repeat(INPUT_LIMIT))).toBe(false);
    expect(overInputLimit('x'.repeat(INPUT_LIMIT + 1))).toBe(true);
  });
});

describe('formFromSchedule, timeZoneOptions and formatNextRun', () => {
  it('starts from the empty form without a schedule and from the saved values with one', () => {
    expect(formFromSchedule(null)).toBe(EMPTY_FORM);
    expect(
      formFromSchedule(schedule({ frequency: 'weekly', dayOfWeek: 'sunday', status: 'paused', input: 'go' })),
    ).toMatchObject({ frequency: 'weekly', dayOfWeek: 'sunday', active: false, input: 'go' });
  });

  it('defaults to Asia/Ho_Chi_Minh, offers UTC, and keeps a saved zone the browser list lacks', () => {
    const zones = timeZoneOptions('Mars/Olympus');

    expect(zones).toContain('Asia/Ho_Chi_Minh');
    expect(zones).toContain('UTC');
    expect(zones).toContain('Mars/Olympus');
    expect(EMPTY_FORM.timezone).toBe('Asia/Ho_Chi_Minh');
  });

  it('reads the wall clock of nextRunLocal as it is, without converting to the browser zone', () => {
    expect(formatNextRun('2026-11-17T08:00:00+07:00')).toBe('2026-11-17 08:00');
    expect(formatNextRun(null)).toBeNull();
  });
});
