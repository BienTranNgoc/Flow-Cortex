import { useTranslation } from 'react-i18next';

interface PauseReasonLineProps {
  readonly status: string;
  /** Why the system paused the schedule; null for an active schedule and for a member's own pause. */
  readonly reason: string | null | undefined;
  readonly className: string;
}

/** One line saying why the system paused a schedule; nothing for an active schedule or a member's own pause. */
export function PauseReasonLine({ status, reason, className }: Readonly<PauseReasonLineProps>) {
  const { t } = useTranslation();
  if (status !== 'paused' || !reason) return null;
  return (
    <p className={className}>
      {t(`schedules.pauseReason.${reason}`, { defaultValue: t('schedules.pauseReason.unknown') })}
    </p>
  );
}
