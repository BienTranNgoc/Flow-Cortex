import { ApiError } from '@flow-cortex/api-client';
import i18n from '../../../lib/i18n';
import { resumeProblem, type ResumeEffect, type ResumeRoute } from './errorMap';

function refused(status: number, extra: Record<string, unknown> = {}) {
  return new ApiError(status, { status, detail: 'server text', ...extra });
}

interface Row {
  readonly id: string;
  readonly error: unknown;
  readonly route: ResumeRoute;
  readonly en: string;
  readonly vi: string;
  readonly effect: ResumeEffect;
  readonly canAcknowledge?: boolean;
  readonly field?: 'fromStepOrder';
  readonly detail?: string;
}

const STATE = [
  'This run changed. Check it and try again.',
  'Lượt chạy đã thay đổi. Hãy kiểm tra rồi thử lại.',
] as const;
const NOT_NEXT = [
  'Only the first step that has not completed can be executed.',
  'Chỉ có thể thực thi bước đầu tiên chưa hoàn tất.',
] as const;
const OFF = [
  'Running is unavailable right now. Try again later.',
  'Hiện chưa thể chạy. Hãy thử lại sau.',
] as const;
const RUN_GONE = ['This run does not exist.', 'Lượt chạy này không tồn tại.'] as const;
const INCOMPLETE = [
  'This step cannot run yet. Fix the workflow first.',
  'Bước này chưa thể chạy. Hãy hoàn thiện quy trình trước.',
] as const;
const FAILED = ['Something went wrong. Try again.', 'Đã xảy ra lỗi. Hãy thử lại.'] as const;
const CREDITS = [
  'Not enough credits: you have 5, this run needs 10 (short 5).',
  'Không đủ Credit: bạn có 5, lượt chạy này cần 10 (còn thiếu 5).',
] as const;
const CREDITS_NO_AMOUNTS = [
  'Not enough credits for this step.',
  'Không đủ credit cho bước này.',
] as const;

function row(
  id: string,
  error: unknown,
  route: ResumeRoute,
  text: readonly [string, string],
  effect: ResumeEffect = 'none',
  extra: Pick<Row, 'canAcknowledge' | 'field' | 'detail'> = {},
): Row {
  return { id, error, route, en: text[0], vi: text[1], effect, ...extra };
}

// One row per line of the slice 5 error map (design D-6). The count assertion below fails when a row is added or removed.
const ROWS: readonly Row[] = [
  row(
    'S5-1',
    refused(402, { code: 'INSUFFICIENT_CREDITS', balance: 5, required: 10, shortfall: 5 }),
    'retry',
    CREDITS,
    'none',
    { canAcknowledge: true },
  ),
  row('S5-2', refused(422, { code: 'WORKFLOW_INCOMPLETE' }), 'execute', INCOMPLETE, 'none', {
    detail: 'server text',
  }),
  row('S5-3', refused(404, { code: 'workflow.run.notFound' }), 'retry', RUN_GONE, 'gone'),
  row(
    'S5-4',
    refused(404, { code: 'workflow.runStep.notFound' }),
    'reset',
    ['This step does not exist.', 'Bước này không tồn tại.'],
    'refetch',
  ),
  row('S5-5', refused(409, { code: 'workflow.run.notFailed' }), 'retry', STATE, 'refetch'),
  row('S5-6', refused(409, { code: 'workflow.run.notResumable' }), 'execute', STATE, 'refetch'),
  row(
    'S5-7',
    refused(409, { code: 'workflow.runStep.notRetryable' }),
    'retry',
    [
      'This step failed in a way a retry cannot fix.',
      'Bước này lỗi theo cách mà chạy lại không khắc phục được.',
    ],
    'hideRetry',
  ),
  row(
    'S5-8',
    refused(409, { code: 'workflow.runStep.attemptLimit' }),
    'reset',
    ['This step has reached its limit of attempts.', 'Bước này đã hết số lần thử cho phép.'],
    'hideRetryReset',
  ),
  row('S5-9', refused(409, { code: 'workflow.runStep.itemsRunning' }), 'retry', [
    'Some items of this step are still running. Try again when they finish.',
    'Một số mục của bước này vẫn đang chạy. Hãy thử lại khi chúng chạy xong.',
  ]),
  row('S5-10', refused(409, { code: 'workflow.runStep.siblingClipFailed' }), 'retry', [
    'The other clip failed on its own. Reset that clip first.',
    'Đoạn clip còn lại đã tự lỗi. Hãy đặt lại đoạn clip đó trước.',
  ]),
  row('S5-11', refused(409, { code: 'workflow.runStep.notNext' }), 'execute', NOT_NEXT, 'refetch'),
  row(
    'S5-12',
    refused(409, { code: 'workflow.run.retry.objectGone' }),
    'retryRun',
    [
      'The files this run started with have expired.',
      'Các tệp mà lượt chạy này bắt đầu đã hết hạn.',
    ],
    'startNew',
  ),
  row('S5-13', refused(503), 'execute', OFF),
  row('S5-14', refused(409, { code: 'workflow.run.notFinished' }), 'retryRun', STATE, 'refetch'),
  row(
    'S5-15',
    refused(422, { code: 'WORKFLOW_RETRY_FROM_INVALID', errors: { fromStepOrder: 'server text' } }),
    'retryRun',
    [
      'Choose a step whose earlier steps all completed.',
      'Hãy chọn một bước mà mọi bước trước đó đều đã hoàn tất.',
    ],
    'none',
    { field: 'fromStepOrder' },
  ),
  row(
    'S5-16',
    refused(400),
    'retryRun',
    [
      'A Product Video run cannot be retried here.',
      'Không thể chạy lại lượt Product Video tại đây.',
    ],
    'hideControl',
  ),
  row(
    'S5-17',
    refused(402, { code: 'INSUFFICIENT_CREDITS' }),
    'retryRun',
    CREDITS_NO_AMOUNTS,
    'none',
    { canAcknowledge: false },
  ),
  row(
    'S5-18',
    refused(404, { code: 'workflow.notFound' }),
    'retryRun',
    [
      'The workflow of this run no longer exists.',
      'Quy trình của lượt chạy này không còn tồn tại.',
    ],
    'gone',
  ),
  row('S5-19', refused(500), 'retry', FAILED),
];

describe('resumeProblem', () => {
  it('has one row for each line S5-1 to S5-19 of the error map', () => {
    expect(ROWS).toHaveLength(19);
    expect(ROWS.map((r) => r.id)).toEqual(Array.from({ length: 19 }, (_, i) => `S5-${i + 1}`));
  });

  it.each(ROWS)('$id reads in English and in Vietnamese and follows up as mapped', (r) => {
    for (const locale of ['en', 'vi'] as const) {
      const shown = resumeProblem(r.error, r.route, i18n.getFixedT(locale));

      expect(shown.message).toBe(r[locale]);
      expect(shown.effect).toBe(r.effect);
      expect(shown.credits?.canAcknowledge).toBe(r.canAcknowledge);
      expect(shown.field).toBe(r.field);
      expect(shown.detail).toBe(r.detail);
    }
  });

  it('reads a 404 and a 409 by their code, never by the server text', () => {
    const t = i18n.getFixedT('en');

    expect(
      resumeProblem(
        refused(409, { code: 'workflow.run.notFailed', detail: 'reworded' }),
        'retry',
        t,
      ).message,
    ).toBe(STATE[0]);
    expect(
      resumeProblem(refused(404, { code: 'workflow.runStep.notFound', detail: 'x' }), 'retry', t)
        .message,
    ).toBe('This step does not exist.');
  });

  it('shows the generic failure for a network error and the server text of an unmapped 4xx', () => {
    const t = i18n.getFixedT('en');

    expect(resumeProblem(new TypeError('Failed to fetch'), 'retry', t).message).toBe(FAILED[0]);
    expect(resumeProblem(refused(429), 'retry', t).message).toBe('server text');
    expect(resumeProblem(refused(409), 'retry', t).message).toBe('server text');
  });

  it('offers no "Run anyway" for a zero balance', () => {
    const t = i18n.getFixedT('en');

    expect(
      resumeProblem(
        refused(402, { code: 'INSUFFICIENT_CREDITS', balance: 0, required: 10, shortfall: 10 }),
        'retry',
        t,
      ).credits,
    ).toEqual({ canAcknowledge: false });
  });

  it.each(['CAPABILITY_SWITCHED_OFF', 'MODEL_UNRESOLVED'])(
    'shows the server detail of a 422 %s with no follow-up action',
    (code) => {
      for (const route of ['retry', 'reset', 'execute', 'retryRun'] as const) {
        const shown = resumeProblem(refused(422, { code }), route, i18n.getFixedT('en'));

        expect(shown.message).toBe('server text');
        expect(shown.effect).toBe('none');
        expect(shown.credits).toBeUndefined();
        expect(shown.field).toBeUndefined();
      }
    },
  );
});
