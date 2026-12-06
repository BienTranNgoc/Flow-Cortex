import { useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useModalDialog } from '../../../lib/useModalDialog';
import { useRollbackVersion } from '../useVersions';
import { versionProblem } from './errorMap';
import type { ActionReports } from './VersionActions';
import './versions.css';

interface RollbackConfirmProps extends ActionReports {
  readonly version: number;
}

/**
 * The Roll back button of one version and the native dialog that asks before the live draft is
 * overwritten. Only the confirm button sends the request; Cancel and Escape close the dialog and
 * focus goes back to the Roll back button.
 */
export function RollbackConfirm({
  workflowId,
  version,
  onNotice,
  onProblem,
}: Readonly<RollbackConfirmProps>) {
  const { t } = useTranslation();
  const rollback = useRollbackVersion(workflowId);
  const [open, setOpen] = useState(false);
  const cancelRef = useRef<HTMLButtonElement>(null);
  const dialogRef = useModalDialog(open, cancelRef);
  const titleId = useId();
  const textId = useId();

  function confirm() {
    setOpen(false);
    onNotice(null);
    rollback.mutate(version, {
      onSuccess: (saved) => {
        if (saved.deduplicated) onNotice(t('versions.deduplicatedRollback'));
      },
      onError: (error) => onProblem(versionProblem(error, 'rollback', t)),
    });
  }

  return (
    <>
      <button
        type="button"
        className="wf-versions__btn wf-versions__btn--quiet"
        // Not `disabled`: focus has to come back to this button while the request is still pending.
        aria-busy={rollback.isPending}
        onClick={() => {
          if (!rollback.isPending) setOpen(true);
        }}
      >
        {t('versions.rollback.button')}
      </button>
      <dialog
        ref={dialogRef}
        className="wf-versions__dialog"
        aria-labelledby={titleId}
        aria-describedby={textId}
        onClose={() => setOpen(false)}
      >
        <h3 id={titleId}>{t('versions.rollback.title', { n: version })}</h3>
        <p id={textId}>{t('versions.rollback.text')}</p>
        <div className="wf-versions__actions">
          <button
            ref={cancelRef}
            type="button"
            className="wf-versions__btn wf-versions__btn--quiet"
            onClick={() => setOpen(false)}
          >
            {t('versions.rollback.cancel')}
          </button>
          <button type="button" className="wf-versions__btn" onClick={confirm}>
            {t('versions.rollback.confirm')}
          </button>
        </div>
      </dialog>
    </>
  );
}
