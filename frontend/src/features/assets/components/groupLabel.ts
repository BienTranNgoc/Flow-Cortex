import type { Locale } from '@flow-cortex/i18n';
import type { TFunction } from 'i18next';
import { formatCalendarDay } from '../assetFormat';

/**
 * What a group is called: the workflow's name, "Uploads", or the day. `title` is the server's own
 * title when it sent one; a workflow without a name reads "Untitled workflow".
 */
export function groupLabel(
  key: string,
  title: string | undefined,
  locale: Locale,
  t: TFunction,
): string {
  if (key === 'upload') return t('assets.groups.uploads');
  if (key.startsWith('day:')) {
    const day = key.slice('day:'.length);
    return formatCalendarDay(day, locale) ?? title ?? day;
  }
  return title && title.trim() !== '' ? title : t('assets.groups.untitled');
}
