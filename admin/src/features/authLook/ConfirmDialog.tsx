import {
  authHeaders,
  deleteAuthLookPeriod,
  endAuthLookPeriod,
  type AuthLookPeriod,
} from '@flow-cortex/api-client';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useModalDialog } from '../../app/useModalDialog';
import { blockStrayEnter, useSingleSend } from './dialogGuard';
import { FailureNotice } from './FailureNotice';
import { formatAt, readRefusal, type Refusal } from './schedule';
import { useReloadSchedule, useScheduleWrite } from './useAuthLookSchedule';

interface ConfirmDialogProps {
  readonly action: 'off' | 'delete';
  readonly period: AuthLookPeriod;
  readonly onSaved: (message: string) => void;
  readonly onClose: () => void;
}

/** Confirms returning to the default look now, or deleting a coming period. */
export function ConfirmDialog({ action, period, onSaved, onClose }: Readonly<ConfirmDialogProps>) {
  const { t } = useTranslation();
  const id = useId();
  const dialogRef = useModalDialog();
  const [refusal, setRefusal] = useState<Refusal | null>(null);
  const write = useScheduleWrite();
  const reload = useReloadSchedule();
  const single = useSingleSend();
  const pending = write.isPending;
  const look = t(`authLook.looks.${period.look}.name`);
  const values = { look, start: formatAt(period.startsAt), end: formatAt(period.endsAt) };
  const stuck =
    refusal?.kind === 'stale' || refusal?.kind === 'changed' || refusal?.kind === 'unconfirmed';

  const confirm = () => {
    if (!single.claim()) return;
    setRefusal(null);
    write.mutate(
      {
        draft: { mode: 'confirm' },
        send: () =>
          action === 'off'
            ? endAuthLookPeriod(period.id, { version: period.version }, authHeaders())
            : deleteAuthLookPeriod(period.id, { version: period.version }, authHeaders()),
      },
      {
        onSuccess: () => {
          onSaved(t(`authLook.saved.${action}`));
          dialogRef.current?.close();
        },
        onError: (error) => setRefusal(readRefusal(error)),
        onSettled: single.release,
      },
    );
  };

  return (
    <dialog
      ref={dialogRef}
      className="cortex-admin-account-dialog auth-look-dialog"
      aria-labelledby={`${id}-title`}
      aria-describedby={`${id}-body`}
      onClose={onClose}
      onKeyDown={blockStrayEnter}
      onCancel={(event) => {
        if (pending) event.preventDefault();
      }}
    >
      <div className="auth-look-dialog__form">
        <div className="auth-look-dialog__body">
          <h2 id={`${id}-title`}>{t(`authLook.confirm.${action}.title`, values)}</h2>
          <p id={`${id}-body`}>{t(`authLook.confirm.${action}.body`, values)}</p>
          {refusal && (
            <FailureNotice
              refusal={refusal}
              onReload={() => {
                void reload();
                dialogRef.current?.close();
              }}
            />
          )}
        </div>
        <div className="auth-look-dialog__actions">
          <button
            type="button"
            className="cortex-admin-btn"
            disabled={pending}
            onClick={() => dialogRef.current?.close()}
          >
            {t('authLook.form.cancel')}
          </button>
          <button
            type="button"
            className="cortex-admin-btn cortex-admin-btn--danger"
            disabled={pending || stuck}
            onClick={confirm}
          >
            {pending ? t('authLook.form.saving') : t(`authLook.confirm.${action}.yes`, values)}
          </button>
        </div>
      </div>
    </dialog>
  );
}
