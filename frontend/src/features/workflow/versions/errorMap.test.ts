import { ApiError } from '@flow-cortex/api-client';
import i18n from '../../../lib/i18n';
import {
  versionProblem,
  type VersionEffect,
  type VersionField,
  type VersionProblemContext,
  type VersionRoute,
} from './errorMap';

function refused(status: number, errors?: Record<string, string>) {
  return new ApiError(status, { status, detail: 'server text', ...(errors ? { errors } : {}) });
}

interface Row {
  readonly id: string;
  readonly route: VersionRoute;
  readonly error: unknown;
  readonly en: string;
  readonly vi: string;
  readonly effect: VersionEffect;
  readonly ctx?: VersionProblemContext;
  readonly field?: VersionField;
}

const WORKFLOW_GONE = [
  'This workflow is no longer available.',
  'Quy trình này không còn khả dụng.',
] as const;
const NOT_IN_WORKFLOW = [
  'That is not an available version of this workflow.',
  'Đó không phải là phiên bản khả dụng của quy trình này.',
] as const;
const FAILED = ['Something went wrong. Try again.', 'Đã xảy ra lỗi. Hãy thử lại.'] as const;

// One row per line of the slice 2 error map (design D-6). The count assertion below fails when a row is added or removed.
const ROWS: readonly Row[] = [
  {
    id: 'S2-1',
    route: 'list',
    error: refused(404),
    en: WORKFLOW_GONE[0],
    vi: WORKFLOW_GONE[1],
    effect: 'gone',
  },
  {
    id: 'S2-2',
    route: 'save',
    error: refused(403),
    en: 'Only the owner can change this workflow.',
    vi: 'Chỉ chủ sở hữu mới được thay đổi quy trình này.',
    effect: 'refetchWorkflow',
  },
  {
    id: 'S2-3',
    route: 'save',
    error: refused(409),
    en: 'This is a built-in workflow and cannot be changed.',
    vi: 'Đây là quy trình dựng sẵn nên không thể thay đổi.',
    effect: 'removePanel',
  },
  {
    id: 'S2-4',
    route: 'rollback',
    error: refused(404),
    en: 'That version no longer exists.',
    vi: 'Phiên bản đó không còn tồn tại.',
    effect: 'refetchList',
  },
  {
    id: 'S2-5',
    route: 'rename',
    error: refused(422, { source: 'x' }),
    en: 'Only saved and hotfix versions can be renamed.',
    vi: 'Chỉ phiên bản đã lưu và phiên bản sửa nóng mới đổi được ghi chú.',
    effect: 'none',
  },
  {
    id: 'S2-6',
    route: 'rollback',
    error: refused(422, { version: 'x' }),
    en: NOT_IN_WORKFLOW[0],
    vi: NOT_IN_WORKFLOW[1],
    effect: 'refetchList',
  },
  {
    id: 'S2-7',
    route: 'setPublished',
    error: refused(422, { versionId: 'x' }),
    en: NOT_IN_WORKFLOW[0],
    vi: NOT_IN_WORKFLOW[1],
    effect: 'refetchList',
  },
  {
    id: 'S2-8',
    route: 'pin',
    error: refused(422, { version: 'x' }),
    ctx: { owned: true },
    en: 'The owner always runs the live draft and cannot pin a version.',
    vi: 'Chủ sở hữu luôn chạy bản nháp hiện tại và không thể ghim phiên bản.',
    effect: 'hidePin',
  },
  {
    id: 'S2-9',
    route: 'hotfix',
    error: refused(400, { note: 'x' }),
    en: 'At most 200 characters.',
    vi: 'Tối đa 200 ký tự.',
    effect: 'none',
    field: 'note',
  },
  {
    id: 'S2-10',
    route: 'diff',
    error: refused(400, { target: 'x' }),
    en: 'Choose draft, published or a version number.',
    vi: 'Hãy chọn bản nháp, bản phát hành hoặc một số phiên bản.',
    effect: 'none',
  },
  {
    id: 'S2-11',
    route: 'diff',
    error: refused(403),
    en: 'Only the owner can compare the live draft.',
    vi: 'Chỉ chủ sở hữu mới được so sánh bản nháp hiện tại.',
    effect: 'dropDraft',
  },
  {
    id: 'S2-12',
    route: 'diff',
    error: refused(404),
    ctx: { sides: ['published', '3'] },
    en: 'This workflow has no published version yet.',
    vi: 'Quy trình này chưa có phiên bản phát hành.',
    effect: 'none',
  },
  { id: 'S2-13', route: 'save', error: refused(500), en: FAILED[0], vi: FAILED[1], effect: 'none' },
  {
    id: 'S2-14',
    route: 'list',
    error: refused(400, { limit: 'x' }),
    en: FAILED[0],
    vi: FAILED[1],
    effect: 'none',
  },
];

describe('slice 2 error map', () => {
  it('has one row per S2-1 to S2-14', () => {
    expect(ROWS).toHaveLength(14);
  });

  it.each(ROWS)('$id reads in English and in Vietnamese and follows up as mapped', (row) => {
    for (const locale of ['en', 'vi'] as const) {
      const problem = versionProblem(row.error, row.route, i18n.getFixedT(locale), row.ctx);

      expect(problem.message).toBe(row[locale]);
      expect(problem.effect).toBe(row.effect);
      expect(Object.keys(problem.fields)).toEqual(row.field ? [row.field] : []);
    }
  });

  it('puts a server-named field text under that field, one per named field', () => {
    const problem = versionProblem(
      refused(400, { changelog: 'x', reason: 'y' }),
      'pin',
      i18n.getFixedT('en'),
    );

    expect(problem.fields).toEqual({
      changelog: 'At most 200 characters.',
      reason: 'At most 200 characters.',
    });
  });

  it('reads a 404 of a diff by what was asked for, not by the server text', () => {
    const t = i18n.getFixedT('en');

    expect(versionProblem(refused(404), 'diff', t, { sides: ['2', '9'] }).message).toBe(
      'That version no longer exists.',
    );
  });

  it('treats a network failure like a server failure and shows the server text of an unmapped 4xx', () => {
    const t = i18n.getFixedT('en');

    expect(versionProblem(new TypeError('Failed to fetch'), 'save', t).message).toBe(FAILED[0]);
    expect(versionProblem(refused(429), 'save', t).message).toBe('server text');
  });
});
