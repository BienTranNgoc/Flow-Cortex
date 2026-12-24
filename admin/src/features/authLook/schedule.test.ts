import type { AuthLookHistoryEntry, AuthLookValues } from '@flow-cortex/api-client';
import { ApiError } from '@flow-cortex/api-client';
import {
  changeKind,
  checkTimes,
  endReading,
  fromVnInput,
  prefill,
  readRefusal,
  toVnInput,
} from './schedule';

const NOW = Date.parse('2026-12-23T09:00:00Z');

afterEach(() => {
  vi.unstubAllEnvs();
});

describe('Vietnam time input', () => {
  it('reads and writes the wall clock at UTC+7 in a Tokyo browser', () => {
    vi.stubEnv('TZ', 'Asia/Tokyo');
    expect(fromVnInput('2026-12-25T00:00')).toBe(Date.parse('2026-12-24T17:00:00Z'));
    expect(toVnInput(Date.parse('2026-12-24T17:00:00Z'))).toBe('2026-12-25T00:00');
    expect(fromVnInput('')).toBeNull();
  });

  it('reads a midnight end as the end of the day before', () => {
    expect(endReading(Date.parse('2027-01-01T17:00:00Z'))).toEqual({
      wholeDay: true,
      value: '01/01/2027',
    });
    expect(endReading(Date.parse('2027-01-01T18:00:00Z')).wholeDay).toBe(false);
  });
});

describe('prefill', () => {
  it('fills the season dates and leaves a past time empty', () => {
    expect(prefill('christmas', NOW)).toEqual({
      start: '2026-12-24T00:00',
      end: '2027-01-02T00:00',
    });
    expect(prefill('tet', NOW)).toEqual({ start: '2027-01-25T00:00', end: '2027-02-13T00:00' });
    expect(prefill('christmas', Date.parse('2027-03-01T00:00:00Z'))).toEqual({
      start: '',
      end: '',
    });
    expect(prefill('tet', Date.parse('2027-02-01T00:00:00Z'))).toEqual({
      start: '',
      end: '2027-02-13T00:00',
    });
  });
});

describe('checkTimes', () => {
  const check = (start: string, end: string) => checkTimes({ value: start }, NOW, end, NOW);

  it('names each problem on its own field', () => {
    expect(check('', '')).toEqual({ start: 'startRequired', end: 'endRequired' });
    expect(check('2026-12-23T10:00', '2027-01-02T00:00')).toEqual({ start: 'startPast' });
    expect(check('2026-12-24T00:00', '2026-12-23T14:00')).toEqual({ end: 'endPast' });
    expect(check('2027-02-13T00:00', '2027-01-25T00:00')).toEqual({ end: 'endBeforeStart' });
    expect(check('2026-12-24T00:00', '2027-01-02T00:00')).toEqual({});
  });

  it('asks for no start when the period starts now', () => {
    expect(checkTimes(null, NOW, '2027-01-02T00:00', NOW)).toEqual({});
  });
});

describe('readRefusal', () => {
  const api = (status: number, problem: object) => new ApiError(status, problem);

  it('calls a lost connection or a server failure unconfirmed', () => {
    expect(readRefusal(new TypeError('Failed to fetch'))).toEqual({ kind: 'unconfirmed' });
    expect(readRefusal(api(502, {}))).toEqual({ kind: 'unconfirmed' });
  });

  it('maps each refusal code', () => {
    expect(readRefusal(api(422, { code: 'auth_look_end_past' }))).toEqual({
      kind: 'field',
      field: 'end',
      problem: 'endPast',
    });
    expect(readRefusal(api(409, { code: 'auth_look_overlap' }))).toMatchObject({
      kind: 'overlap',
      period: null,
    });
    expect(readRefusal(api(409, { code: 'auth_look_not_editable' }))).toEqual({ kind: 'changed' });
    expect(readRefusal(api(404, {}))).toEqual({ kind: 'changed' });
    expect(readRefusal(api(401, {}))).toEqual({ kind: 'session' });
    expect(readRefusal(api(403, {}))).toEqual({ kind: 'forbidden' });
  });
});

describe('changeKind', () => {
  const at = '2026-12-23T09:00:00Z';
  const values = (startsAt: string, endsAt: string): AuthLookValues => ({
    look: 'christmas',
    startsAt,
    endsAt,
  });
  const entry = (
    previousValue: AuthLookValues | null,
    newValue: AuthLookValues | null,
  ): AuthLookHistoryEntry => ({ previousValue, newValue, changedBy: null, changedAt: at });
  const running = values('2026-12-23T08:00:00Z', '2027-01-01T17:00:00Z');

  it('reads the kind from the values and the change time', () => {
    expect(changeKind(entry(null, values(at, '2027-01-01T17:00:00Z')))).toBe('turnedOn');
    expect(changeKind(entry(null, values('2027-01-01T17:00:00Z', '2027-01-02T17:00:00Z')))).toBe(
      'scheduled',
    );
    expect(changeKind(entry(running, values(running.startsAt, at)))).toBe('endedNow');
    expect(changeKind(entry(running, values(running.startsAt, '2026-12-27T00:00:00Z')))).toBe(
      'endChanged',
    );
    expect(changeKind(entry(running, null))).toBe('deleted');
  });
});
