import { ApiError } from '@flow-cortex/api-client';
import i18n from '../../lib/i18n';
import {
  SCHEDULE_FIELDS,
  scheduleProblem,
  type ScheduleEffect,
  type ScheduleRoute,
} from './errorMap';

function refused(status: number, extra: Record<string, unknown> = {}) {
  return new ApiError(status, { status, detail: 'server text', ...extra });
}

interface Row {
  readonly id: string;
  readonly route: ScheduleRoute;
  readonly error: unknown;
  readonly en: string;
  readonly vi: string;
  readonly effect: ScheduleEffect;
  /** Field names the answer names, in order. */
  readonly fields?: readonly string[];
  readonly detail?: string;
  readonly canAcknowledge?: boolean;
}

const FAILED = ['Something went wrong. Try again.', 'Đã xảy ra lỗi. Hãy thử lại.'] as const;
const CHECK_FIELD = ['Check this field.', 'Hãy kiểm tra trường này.'] as const;

// One row per line of the slice 3 error map (design D-6). The count assertion below fails when a row is added or removed.
const ROWS: readonly Row[] = [
  {
    id: 'S3-1',
    route: 'save',
    // Empty server texts, so the per-field fallbacks show.
    error: refused(400, {
      errors: Object.fromEntries(SCHEDULE_FIELDS.map((field) => [field, ''])),
    }),
    en: CHECK_FIELD[0],
    vi: CHECK_FIELD[1],
    effect: 'none',
    fields: SCHEDULE_FIELDS,
  },
  {
    id: 'S3-2',
    route: 'save',
    error: refused(400),
    en: 'Start Product Video from its own page.',
    vi: 'Hãy bắt đầu Product Video từ trang riêng của nó.',
    effect: 'hidePanel',
  },
  {
    id: 'S3-3',
    route: 'save',
    error: refused(404),
    en: 'This workflow is no longer available.',
    vi: 'Quy trình này không còn khả dụng.',
    effect: 'gone',
  },
  {
    id: 'S3-4',
    route: 'read',
    error: refused(404),
    en: 'No schedule yet.',
    vi: 'Chưa có lịch chạy.',
    effect: 'empty',
  },
  {
    id: 'S3-5',
    route: 'pause',
    error: refused(404),
    en: 'This schedule no longer exists.',
    vi: 'Lịch chạy này không còn tồn tại.',
    effect: 'refetch',
  },
  {
    id: 'S3-6',
    route: 'save',
    error: refused(422),
    en: 'This workflow starts from an uploaded file, so it cannot run on a schedule.',
    vi: 'Quy trình này bắt đầu từ một tệp tải lên nên không thể chạy theo lịch.',
    effect: 'hideForm',
  },
  {
    id: 'S3-7',
    route: 'resume',
    error: refused(422, { code: 'WORKFLOW_INCOMPLETE', errors: { step3: 'b', step2: 'a' } }),
    en: 'This workflow cannot run yet: step 2 is not fully configured.',
    vi: 'Quy trình này chưa thể chạy: bước 2 chưa được cấu hình đầy đủ.',
    effect: 'none',
    detail: 'server text',
  },
  {
    id: 'S3-8',
    route: 'runNow',
    error: refused(422, { code: 'CONNECTOR_STEP_NOT_OWNER' }),
    en: 'A step uses a connection that is not yours.',
    vi: 'Có một bước dùng kết nối không phải của bạn.',
    effect: 'none',
    detail: 'server text',
  },
  {
    id: 'S3-9',
    route: 'runNow',
    error: refused(402, { code: 'INSUFFICIENT_CREDITS', balance: 5, required: 10, shortfall: 5 }),
    en: 'Not enough credits to run this now.',
    vi: 'Không đủ credit để chạy ngay lúc này.',
    effect: 'none',
    canAcknowledge: true,
  },
  {
    id: 'S3-10',
    route: 'pause',
    error: refused(503),
    en: 'Schedules are turned off.',
    vi: 'Tính năng lịch chạy đang tắt.',
    effect: 'turnedOff',
  },
  {
    id: 'S3-11',
    route: 'runNow',
    error: refused(503),
    en: 'Running is unavailable right now. Try again later.',
    vi: 'Hiện chưa thể chạy. Hãy thử lại sau.',
    effect: 'retry',
  },
  {
    id: 'S3-12',
    route: 'list',
    error: refused(400, { errors: { status: 'x' } }),
    en: FAILED[0],
    vi: FAILED[1],
    effect: 'none',
  },
  {
    id: 'S3-13',
    route: 'save',
    error: refused(500),
    en: FAILED[0],
    vi: FAILED[1],
    effect: 'none',
  },
];

describe('scheduleProblem', () => {
  it('has one row for each line S3-1 to S3-13 of the error map', () => {
    expect(ROWS).toHaveLength(13);
    expect(ROWS.map((row) => row.id)).toEqual(Array.from({ length: 13 }, (_, i) => `S3-${i + 1}`));
  });

  it.each(ROWS)('$id reads in English and in Vietnamese and follows up as mapped', (row) => {
    for (const locale of ['en', 'vi'] as const) {
      const problem = scheduleProblem(row.error, row.route, i18n.getFixedT(locale));

      expect(problem.message).toBe(row[locale]);
      expect(problem.effect).toBe(row.effect);
      expect(Object.keys(problem.fields)).toEqual(row.fields ?? []);
      expect(problem.detail).toBe(row.detail);
      expect(problem.credits?.canAcknowledge).toBe(row.canAcknowledge);
    }
  });

  it('puts the server text of each named field under that field and falls back per field when it has none', () => {
    const t = i18n.getFixedT('en');

    const problem = scheduleProblem(
      refused(400, { errors: { time: 'Pick a quarter hour.', timezone: '' } }),
      'save',
      t,
    );

    expect(problem.fields).toEqual({ time: 'Pick a quarter hour.', timezone: 'Check this field.' });
  });

  it('offers no acknowledgement action to a run-now refused with a zero balance', () => {
    const problem = scheduleProblem(
      refused(402, { code: 'INSUFFICIENT_CREDITS', balance: 0, required: 10, shortfall: 10 }),
      'runNow',
      i18n.getFixedT('en'),
    );

    expect(problem.credits).toEqual({ canAcknowledge: false });
  });

  it('shows the generic failure for a network error and the server text of an unmapped 4xx', () => {
    const t = i18n.getFixedT('en');

    expect(scheduleProblem(new TypeError('Failed to fetch'), 'save', t).message).toBe(FAILED[0]);
    expect(scheduleProblem(refused(429), 'save', t).message).toBe('server text');
  });

  it('maps a 503 of a read by the route, not by the server text', () => {
    const t = i18n.getFixedT('en');

    expect(scheduleProblem(refused(503, { detail: 'reworded' }), 'fires', t).effect).toBe(
      'turnedOff',
    );
    expect(scheduleProblem(refused(503, { detail: 'reworded' }), 'resume', t).effect).toBe('retry');
  });

  it('shows the server detail of a 422 CAPABILITY_SWITCHED_OFF with no follow-up action', () => {
    for (const route of ['save', 'resume', 'runNow'] as const) {
      const shown = scheduleProblem(
        refused(422, { code: 'CAPABILITY_SWITCHED_OFF' }),
        route,
        i18n.getFixedT('en'),
      );

      expect(shown.message).toBe('server text');
      expect(shown.effect).toBe('none');
      expect(shown.fields).toEqual({});
    }
  });
});
