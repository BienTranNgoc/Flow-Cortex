import type { WorkflowResponse } from '@flow-cortex/api-client';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useRef, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { useModalDialog } from '../../../lib/useModalDialog';
import { usePinQuery, usePinVersion, useUnpinVersion, versionKeys } from '../useVersions';
import { versionProblem, type VersionProblem } from './errorMap';
import { LimitedField } from './LimitedField';
import { overLimit } from './textLimit';
import './versions.css';

interface PinControlProps {
  readonly workflowId: string;
  readonly version: number;
  readonly onProblem: (problem: VersionProblem) => void;
}

/** The Pin button of one released version and the dialog that takes the optional reason. */
export function PinControl({ workflowId, version, onProblem }: Readonly<PinControlProps>) {
  const { t } = useTranslation();
  const client = useQueryClient();
  const pin = usePinVersion(workflowId);
  const [open, setOpen] = useState(false);
  const [reason, setReason] = useState('');
  const [fieldError, setFieldError] = useState<string>();
  const cancelRef = useRef<HTMLButtonElement>(null);
  const dialogRef = useModalDialog(open, cancelRef);
  const titleId = useId();

  function submit(event: FormEvent) {
    event.preventDefault();
    if (overLimit(reason) || pin.isPending) return;
    setFieldError(undefined);
    pin.mutate(
      { version, reason },
      {
        onSuccess: () => {
          setOpen(false);
          setReason('');
        },
        onError: (error) => {
          // The server refuses an owner's pin with the same field as an unknown version. The Pin
          // button only renders for a non-owner, so a refusal on a workflow the cache now says the
          // caller owns (ownership moved while the panel was open) is the owner-pin rule.
          const cached = client.getQueryData<WorkflowResponse>(versionKeys.workflow(workflowId));
          const problem = versionProblem(error, 'pin', t, { owned: cached?.owned === true });
          setFieldError(problem.fields.reason);
          if (!problem.fields.reason) setOpen(false);
          onProblem(problem);
        },
      },
    );
  }

  return (
    <>
      <button
        type="button"
        className="wf-versions__btn wf-versions__btn--quiet"
        onClick={() => setOpen(true)}
      >
        {t('versions.pin.button')}
      </button>
      <dialog
        ref={dialogRef}
        className="wf-versions__dialog"
        aria-labelledby={titleId}
        onClose={() => setOpen(false)}
      >
        <form onSubmit={submit}>
          <h3 id={titleId}>{t('versions.pin.title', { n: version })}</h3>
          <LimitedField
            label={t('versions.pin.reason')}
            value={reason}
            onChange={setReason}
            error={fieldError}
          />
          <div className="wf-versions__actions">
            <button
              ref={cancelRef}
              type="button"
              className="wf-versions__btn wf-versions__btn--quiet"
              onClick={() => setOpen(false)}
            >
              {t('versions.pin.cancel')}
            </button>
            <button
              type="submit"
              className="wf-versions__btn"
              disabled={overLimit(reason) || pin.isPending}
              aria-busy={pin.isPending}
            >
              {t('versions.pin.confirm')}
            </button>
          </div>
        </form>
      </dialog>
    </>
  );
}

interface PinBannerProps {
  readonly workflowId: string;
  readonly onProblem: (problem: VersionProblem) => void;
}

/** "You run version N" with Unpin, shown only while the caller has a pin. */
export function PinBanner({ workflowId, onProblem }: Readonly<PinBannerProps>) {
  const { t } = useTranslation();
  const pinQuery = usePinQuery(workflowId);
  const unpin = useUnpinVersion(workflowId);
  const pinned = pinQuery.data?.pinnedVersion;
  if (pinned === null || pinned === undefined) return null;
  return (
    <div className="wf-versions__banner" role="status">
      <p>{t('versions.pin.banner', { n: pinned })}</p>
      <button
        type="button"
        className="wf-versions__btn"
        aria-busy={unpin.isPending}
        disabled={unpin.isPending}
        onClick={() =>
          unpin.mutate(undefined, {
            onError: (error) => onProblem(versionProblem(error, 'unpin', t)),
          })
        }
      >
        {t(unpin.isPending ? 'versions.pin.unpinning' : 'versions.pin.unpin')}
      </button>
    </div>
  );
}
