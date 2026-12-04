import { ApiError } from '@flow-cortex/api-client';
import i18n from '../../lib/i18n';
import { bookmarkProblem } from './bookmarkProblem';
import { forkProblem, type ForkEffect } from './forkProblem';

function refused(status: number, body: Record<string, unknown> = {}) {
  return new ApiError(status, { status, ...body });
}

interface Row {
  readonly id: string;
  readonly error: unknown;
  readonly route: 'bookmark' | 'fork';
  readonly en: string;
  readonly vi: string;
  readonly effect?: ForkEffect;
  readonly enLines?: readonly string[];
  readonly viLines?: readonly string[];
}

const GONE_EN = 'This workflow is no longer available.';
const GONE_VI = 'Quy trình này không còn khả dụng.';

// One row per line of the slice 1 error map (design D-6). The count assertion below fails when a row is added or removed.
const ROWS: readonly Row[] = [
  { id: 'S1-1', route: 'bookmark', error: refused(404), en: GONE_EN, vi: GONE_VI },
  {
    id: 'S1-2',
    route: 'bookmark',
    error: refused(500),
    en: 'Could not save this workflow. Try again.',
    vi: 'Không lưu được quy trình này. Hãy thử lại.',
  },
  { id: 'S1-3', route: 'fork', error: refused(404), en: GONE_EN, vi: GONE_VI, effect: 'gone' },
  {
    id: 'S1-4',
    route: 'fork',
    error: refused(403),
    en: 'The owner has turned off copying.',
    vi: 'Chủ sở hữu đã tắt tính năng sao chép.',
    effect: 'refetch',
  },
  {
    id: 'S1-5',
    route: 'fork',
    error: refused(409),
    en: 'This built-in workflow cannot be copied.',
    vi: 'Quy trình dựng sẵn này không thể sao chép.',
    effect: 'hide',
  },
  {
    id: 'S1-6',
    route: 'fork',
    error: refused(422, { code: 'CANNOT_FORK_OWN' }),
    en: 'This is your own workflow, so it cannot be copied.',
    vi: 'Đây là quy trình của bạn nên không thể sao chép.',
    effect: 'refetch',
  },
  {
    id: 'S1-7',
    route: 'fork',
    error: refused(422, { code: 'CANNOT_FORK_CONNECTOR_STEP' }),
    en: 'This workflow has a step that calls a connected service, so it cannot be copied.',
    vi: 'Quy trình này có bước gọi dịch vụ đã kết nối nên không thể sao chép.',
    effect: 'none',
  },
  {
    id: 'S1-8',
    route: 'fork',
    error: refused(422, {
      code: 'FORK_REFERENCE_UNRESOLVED',
      errors: { 'step5.config': 'x', 'step2.config': 'y' },
    }),
    en: 'This workflow calls another workflow you cannot see.',
    vi: 'Quy trình này gọi một quy trình khác mà bạn không xem được.',
    effect: 'none',
    enLines: ['Step 2 calls a workflow you cannot see', 'Step 5 calls a workflow you cannot see'],
    viLines: [
      'Bước 2 gọi một quy trình mà bạn không xem được',
      'Bước 5 gọi một quy trình mà bạn không xem được',
    ],
  },
  {
    id: 'S1-9',
    route: 'fork',
    error: refused(500),
    en: 'Could not copy this workflow.',
    vi: 'Không sao chép được quy trình này.',
    effect: 'none',
  },
];

describe('slice 1 error map', () => {
  it('has one row per S1-1 to S1-9', () => {
    expect(ROWS).toHaveLength(9);
  });

  it.each(ROWS)('$id reads in English and in Vietnamese', async (row) => {
    for (const locale of ['en', 'vi'] as const) {
      const t = i18n.getFixedT(locale);
      const expected = row[locale];
      if (row.route === 'bookmark') {
        expect(bookmarkProblem(row.error, t)).toBe(expected);
        continue;
      }
      const problem = forkProblem(row.error, t);
      expect(problem.message).toBe(expected);
      expect(problem.effect).toBe(row.effect);
      expect(problem.lines).toEqual((locale === 'en' ? row.enLines : row.viLines) ?? []);
    }
  });

  it('treats a network failure like a server failure', () => {
    expect(forkProblem(new TypeError('Failed to fetch'), i18n.getFixedT('en')).message).toBe(
      'Could not copy this workflow.',
    );
    expect(bookmarkProblem(new TypeError('Failed to fetch'), i18n.getFixedT('en'))).toBe(
      'Could not save this workflow. Try again.',
    );
  });
});
