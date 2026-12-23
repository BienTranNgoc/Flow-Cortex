import { useTranslation } from 'react-i18next';

/** Why a viewer leaves or stays, in the server's Vietnamese, or that it was hidden. */
export function Reason({ reason }: Readonly<{ reason: string | null }>) {
  const { t } = useTranslation();
  return reason === null ? <>{t('audience.reasonHidden')}</> : <span lang="vi">{reason}</span>;
}
