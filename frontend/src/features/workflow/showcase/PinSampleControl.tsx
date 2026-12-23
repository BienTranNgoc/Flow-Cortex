import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { LazyDialog } from '../../../app/LazyDialog';
import { problemDetailOf } from '../../../lib/problemMessage';
import { useWorkflowQuery } from '../useWorkflows';
import { useChangeShowcase, useShowcase } from './useShowcase';
import './showcase.css';

const loadPinSampleDialog = () =>
  import('./PinSampleDialog').then((module) => ({ default: module.PinSampleDialog }));

/** On a completed run of the member's own workflow: makes its result the workflow's sample, or takes it back. */
export function PinSampleControl({
  runId,
  workflowId,
}: Readonly<{ runId: string; workflowId: string }>) {
  const owned = useWorkflowQuery(workflowId).data?.owned === true;
  return owned ? <PinSample runId={runId} workflowId={workflowId} /> : null;
}

function PinSample({ runId, workflowId }: Readonly<{ runId: string; workflowId: string }>) {
  const { t } = useTranslation();
  const showcase = useShowcase(workflowId);
  const change = useChangeShowcase(workflowId);
  const [confirming, setConfirming] = useState(false);
  if (!showcase.data) return null;

  const pinned = showcase.data.sample?.runId === runId;
  const replaces = Boolean(showcase.data.sample);
  const failure = change.isError
    ? (problemDetailOf(change.error) ?? t('showcase.saveFailed'))
    : null;

  return (
    <div className="showcase__actions">
      <output>{pinned ? t('showcase.run.pinned') : null}</output>
      <button
        type="button"
        disabled={change.isPending}
        onClick={() => {
          change.reset();
          if (pinned) change.mutate({ kind: 'unpin' });
          else setConfirming(true);
        }}
      >
        {t(pinned ? 'showcase.unpin' : 'showcase.run.pin')}
      </button>
      {failure && !confirming && <p role="alert">{failure}</p>}
      <LazyDialog open={confirming} load={loadPinSampleDialog} onClose={() => setConfirming(false)}>
        {(PinSampleDialog) => (
          <PinSampleDialog
            open={confirming}
            workflowId={workflowId}
            runId={runId}
            replaces={replaces}
            saving={change.isPending}
            error={failure}
            onCancel={() => setConfirming(false)}
            onConfirm={(contentHash) =>
              change.mutate(
                { kind: 'pin', runId, contentHash },
                { onSuccess: () => setConfirming(false) },
              )
            }
          />
        )}
      </LazyDialog>
    </div>
  );
}
