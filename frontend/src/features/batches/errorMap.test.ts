import { ApiError } from '@flow-cortex/api-client';
import type { TFunction } from 'i18next';
import i18n from '../../lib/i18n';
import {
  BATCH_FIELDS,
  batchProblem,
  type BatchContext,
  type BatchEffect,
  type BatchRoute,
} from './errorMap';

function refused(status: number, extra: Record<string, unknown> = {}) {
  return new ApiError(status, { status, detail: 'server text', ...extra });
}

interface Shape {
  readonly message: string;
  readonly effect: BatchEffect;
  readonly fields: readonly string[];
  readonly detail: string | undefined;
  readonly canAcknowledge: boolean | undefined;
  readonly linkToList: boolean | undefined;
}

interface Row {
  readonly id: string;
  readonly en: string;
  readonly vi: string;
  readonly read: (t: TFunction) => Shape;
  /** What the row does besides the text. */
  readonly want: Omit<Shape, 'message'>;
}

function mapped(
  error: unknown,
  route: BatchRoute,
  ctx: BatchContext = {},
): (t: TFunction) => Shape {
  return (t) => {
    const problem = batchProblem(error, route, t, ctx);
    return {
      message: problem.message,
      effect: problem.effect,
      fields: Object.keys(problem.fields),
      detail: problem.detail,
      canAcknowledge: problem.credits?.canAcknowledge,
      linkToList: problem.linkToList,
    };
  };
}

function expected(overrides: Partial<Shape> = {}): Omit<Shape, 'message'> {
  return {
    effect: 'none',
    fields: [],
    detail: undefined,
    canAcknowledge: undefined,
    linkToList: undefined,
    ...overrides,
  };
}

const FAILED = ['Something went wrong. Try again.', 'Đã xảy ra lỗi. Hãy thử lại.'] as const;
const CREDITS = [
  'Not enough credits for this batch.',
  'Không đủ credit cho lượt chạy hàng loạt này.',
] as const;
const STATE = [
  'This batch is now completed.',
  'Lượt chạy hàng loạt này hiện ở trạng thái completed.',
] as const;

function row(
  id: string,
  en: string,
  vi: string,
  read: (t: TFunction) => Shape,
  want: Omit<Shape, 'message'>,
): Row {
  return { id, en, vi, read, want };
}

const NAMED = (field: string) => ({ errors: { [field]: '' } });

// One row per line of the slice 4 error map (design D-6). The count assertion below fails when a row is added or removed.
const ROWS: readonly Row[] = [
  row(
    'S4-1',
    'Check the rows.',
    'Hãy kiểm tra các dòng.',
    mapped(refused(400, NAMED('rows')), 'create'),
    expected({ fields: ['rows'] }),
  ),
  row(
    'S4-2',
    'Check the name.',
    'Hãy kiểm tra tên.',
    mapped(refused(400, NAMED('name')), 'create'),
    expected({ fields: ['name'] }),
  ),
  row(
    'S4-3',
    'Start Product Video from its own page.',
    'Hãy bắt đầu Product Video từ trang riêng của nó.',
    mapped(refused(400), 'create'),
    expected({ effect: 'hideEntry' }),
  ),
  row(
    'S4-4',
    CREDITS[0],
    CREDITS[1],
    mapped(
      refused(402, { code: 'INSUFFICIENT_CREDITS', balance: 5, required: 10, shortfall: 5 }),
      'create',
    ),
    expected({ canAcknowledge: true }),
  ),
  row(
    'S4-5',
    'This workflow is no longer available.',
    'Quy trình này không còn khả dụng.',
    mapped(refused(404), 'create'),
    expected({ effect: 'gone' }),
  ),
  row(
    'S4-6',
    'You already have 5 unfinished batches. Wait for one to finish or cancel one.',
    'Bạn đang có 5 lượt chạy hàng loạt chưa xong. Hãy chờ một lượt xong hoặc hủy một lượt.',
    mapped(refused(409), 'create'),
    expected({ linkToList: true }),
  ),
  row(
    'S4-7',
    'This workflow starts from an upload, so it cannot run as a batch of text rows.',
    'Quy trình này bắt đầu từ một tệp tải lên nên không thể chạy hàng loạt theo các dòng văn bản.',
    mapped(refused(422, { code: 'workflow.batch.textInputOnly' }), 'create'),
    expected({ effect: 'hideEntry' }),
  ),
  row(
    'S4-8',
    'This workflow cannot run yet: step 2 is not fully configured.',
    'Quy trình này chưa thể chạy: bước 2 chưa được cấu hình đầy đủ.',
    mapped(
      refused(422, { code: 'WORKFLOW_INCOMPLETE', errors: { step3: 'b', step2: 'a' } }),
      'retry',
    ),
    expected({ detail: 'server text' }),
  ),
  row(
    'S4-9',
    'Starting runs is unavailable right now. Try again later.',
    'Hiện chưa thể bắt đầu lượt chạy. Hãy thử lại sau.',
    mapped(refused(503), 'create'),
    expected({ effect: 'retry' }),
  ),
  row(
    'S4-10',
    'This batch does not exist.',
    'Lượt chạy hàng loạt này không tồn tại.',
    mapped(refused(404), 'get'),
    expected({ effect: 'batchGone' }),
  ),
  row(
    'S4-11',
    STATE[0],
    STATE[1],
    (t) => mapped(refused(409), 'pause', { status: 'completed' })(t),
    expected({ effect: 'refetch' }),
  ),
  row(
    'S4-12',
    STATE[0],
    STATE[1],
    (t) => mapped(refused(409), 'resume', { status: 'completed' })(t),
    expected({ effect: 'refetch' }),
  ),
  row(
    'S4-13',
    STATE[0],
    STATE[1],
    (t) => mapped(refused(409), 'cancel', { status: 'completed' })(t),
    expected({ effect: 'refetch' }),
  ),
  row(
    'S4-14',
    'A batch can be retried once it has finished.',
    'Chỉ có thể chạy lại một lượt chạy hàng loạt sau khi nó đã kết thúc.',
    mapped(refused(409), 'retry', { finished: false }),
    expected({ effect: 'refetch' }),
  ),
  row(
    'S4-15',
    'This batch was already retried.',
    'Lượt chạy hàng loạt này đã được chạy lại rồi.',
    mapped(refused(409), 'retry', { finished: true, childFound: true }),
    expected({ effect: 'alreadyRetried' }),
  ),
  row(
    'S4-16',
    'This batch has no failed rows left to retry.',
    'Lượt chạy hàng loạt này không còn dòng thất bại nào để chạy lại.',
    mapped(refused(422, { code: 'workflow.batch.noFailedRows' }), 'retry'),
    expected({ effect: 'removeRetry' }),
  ),
  row(
    'S4-17',
    CREDITS[0],
    CREDITS[1],
    mapped(
      refused(402, { code: 'INSUFFICIENT_CREDITS', balance: 5, required: 10, shortfall: 5 }),
      'retry',
    ),
    expected({ canAcknowledge: false }),
  ),
  row(
    'S4-18',
    FAILED[0],
    FAILED[1],
    mapped(refused(400, { errors: { status: 'x' } }), 'list'),
    expected(),
  ),
  row('S4-19', FAILED[0], FAILED[1], mapped(refused(500), 'get'), expected()),
  row(
    'S4-20',
    'No batches for this workflow. Show all batches',
    'Quy trình này chưa có lượt chạy hàng loạt nào. Hiện tất cả lượt chạy hàng loạt',
    (t) => ({
      message: `${t('batches.empty.filtered')} ${t('batches.empty.clearFilter')}`,
      ...expected(),
    }),
    expected(),
  ),
];

describe('batchProblem', () => {
  it('has one row for each line S4-1 to S4-20 of the error map', () => {
    expect(ROWS).toHaveLength(20);
    expect(ROWS.map((r) => r.id)).toEqual(Array.from({ length: 20 }, (_, i) => `S4-${i + 1}`));
  });

  it.each(ROWS)('$id reads in English and in Vietnamese and follows up as mapped', (r) => {
    for (const locale of ['en', 'vi'] as const) {
      const shape = r.read(i18n.getFixedT(locale));

      expect(shape.message).toBe(r[locale]);
      const { message: _message, ...rest } = shape;
      expect(rest).toEqual(r.want);
    }
  });

  it('puts the server text of each named field under that field and falls back per field when it has none', () => {
    const t = i18n.getFixedT('en');

    const result = batchProblem(
      refused(400, { errors: { rows: 'Row 3 is longer than 10000 characters', content: '' } }),
      'create',
      t,
    );

    expect(result.fields).toEqual({
      rows: 'Row 3 is longer than 10000 characters',
      content: 'Check the file.',
    });
    expect(BATCH_FIELDS).toEqual(['rows', 'content', 'name', 'concurrency']);
  });

  it('offers no "Run anyway" when the balance is zero or unknown', () => {
    const t = i18n.getFixedT('en');

    expect(
      batchProblem(refused(402, { code: 'INSUFFICIENT_CREDITS', balance: 0 }), 'create', t).credits,
    ).toEqual({ canAcknowledge: false });
    expect(
      batchProblem(refused(402, { code: 'INSUFFICIENT_CREDITS' }), 'create', t).credits,
    ).toEqual({
      canAcknowledge: false,
    });
  });

  it('tells the three 409s of a retry apart by the batch, never by the server text', () => {
    const t = i18n.getFixedT('en');
    const reworded = refused(409, { detail: 'reworded' });

    expect(batchProblem(reworded, 'retry', t, { finished: false }).effect).toBe('refetch');
    expect(batchProblem(reworded, 'retry', t, { finished: true, childFound: true }).effect).toBe(
      'alreadyRetried',
    );
    expect(
      batchProblem(reworded, 'retry', t, { finished: true, childFound: false }).linkToList,
    ).toBe(true);
  });

  it('shows the generic failure for a network error and the server text of an unmapped 4xx', () => {
    const t = i18n.getFixedT('en');

    expect(batchProblem(new TypeError('Failed to fetch'), 'create', t).message).toBe(FAILED[0]);
    expect(batchProblem(refused(429), 'create', t).message).toBe('server text');
  });

  it.each(['CAPABILITY_SWITCHED_OFF', 'MODEL_UNRESOLVED'])(
    'shows the server detail of a 422 %s with no follow-up action',
    (code) => {
      for (const route of ['create', 'retry'] as const) {
        const shown = batchProblem(refused(422, { code }), route, i18n.getFixedT('en'));

        expect(shown.message).toBe('server text');
        expect(shown.effect).toBe('none');
        expect(shown.fields).toEqual({});
        expect(shown.detail).toBeUndefined();
      }
    },
  );
});
