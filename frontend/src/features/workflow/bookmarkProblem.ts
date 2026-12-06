import { ApiError } from '@flow-cortex/api-client';
import type { TFunction } from 'i18next';
import i18n from '../../lib/i18n';

/** Rows S1-1 and S1-2 of design D-6: a 404 means the workflow is gone, every other failure is a plain save failure. */
export function bookmarkProblem(error: unknown, t: TFunction = i18n.t): string {
  return error instanceof ApiError && error.status === 404
    ? t('workflowActions.bookmark.gone')
    : t('workflowActions.bookmark.saveFailed');
}
