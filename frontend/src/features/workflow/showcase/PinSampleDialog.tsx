import { useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { BusyRegion } from '../../../app/BusyRegion';
import { Skeleton } from '../../../app/Skeleton';
import { StatusBlock } from '../../../app/StatusBlock';
import { problemDetailOf } from '../../../lib/problemMessage';
import { ModalShell } from '../../assets/components/ModalShell';
import '../../assets/assets.css';
import { Sample } from './WorkflowShowcase';
import { useSamplePreview } from './useShowcase';

interface PinSampleDialogProps {
  readonly open: boolean;
  readonly workflowId: string;
  readonly runId: string;
  /** Another run is the sample now. */
  readonly replaces: boolean;
  readonly saving: boolean;
  /** Why the last confirmation was refused. */
  readonly error: string | null;
  /** Confirms the preview with this hash. */
  readonly onConfirm: (contentHash: string) => void;
  readonly onCancel: () => void;
}

/** Shows the owner exactly what others will see of the run, and asks them to confirm that. */
export function PinSampleDialog({ open, ...body }: Readonly<PinSampleDialogProps>) {
  const { t } = useTranslation();
  const cancelRef = useRef<HTMLButtonElement>(null);
  return (
    <ModalShell
      open={open}
      title={t('showcase.run.confirmTitle')}
      initialFocus={cancelRef}
      busy={body.saving}
      onCancel={body.onCancel}
    >
      <PreviewBody {...body} cancelRef={cancelRef} />
    </ModalShell>
  );
}

function PreviewBody({
  workflowId,
  runId,
  replaces,
  saving,
  error,
  onConfirm,
  onCancel,
  cancelRef,
}: Readonly<
  Omit<PinSampleDialogProps, 'open'> & { cancelRef: React.RefObject<HTMLButtonElement> }
>) {
  const { t } = useTranslation();
  const preview = useSamplePreview(workflowId, runId);
  // A result that changed is fetched again; until it arrives there is nothing to confirm.
  const shown = preview.isFetching || preview.isError ? undefined : preview.data;

  return (
    <div className="showcase__sample">
      <p className="assets-dialog__text">
        {t(replaces ? 'showcase.run.confirmReplace' : 'showcase.run.confirm')}
      </p>
      {error && (
        <p role="alert" className="assets-dialog__error">
          {error}
        </p>
      )}
      {preview.isFetching && (
        <BusyRegion label={t('showcase.run.previewLoading')}>
          <Skeleton shape="row" count={2} />
        </BusyRegion>
      )}
      {preview.isError && !preview.isFetching && (
        <StatusBlock
          kind="error"
          message={problemDetailOf(preview.error) ?? t('showcase.run.previewFailed')}
          action={{ label: t('common.state.retry'), onClick: () => void preview.refetch() }}
        />
      )}
      {shown && <Sample sample={shown.sample} />}
      <div className="assets-dialog__actions">
        <button
          ref={cancelRef}
          type="button"
          className="assets-button"
          disabled={saving}
          onClick={onCancel}
        >
          {t('showcase.picker.cancel')}
        </button>
        <button
          type="button"
          className="assets-button assets-button--primary"
          disabled={saving || !shown}
          onClick={() => shown && onConfirm(shown.contentHash)}
        >
          {t(saving ? 'showcase.run.pinning' : 'showcase.run.pin')}
        </button>
      </div>
    </div>
  );
}
