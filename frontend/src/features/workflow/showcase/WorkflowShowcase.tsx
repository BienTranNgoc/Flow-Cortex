import type { WorkflowResponse, WorkflowSample, WorkflowSampleFile } from '@flow-cortex/api-client';
import { useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { BusyRegion } from '../../../app/BusyRegion';
import { LazyDialog } from '../../../app/LazyDialog';
import { Skeleton } from '../../../app/Skeleton';
import { StatusBlock } from '../../../app/StatusBlock';
import { problemDetailOf } from '../../../lib/problemMessage';
import { StepOutput } from '../StepOutput';
import { useChangeShowcase, useShowcase, type ShowcaseChange } from './useShowcase';
import './showcase.css';

const loadCoverPicker = () =>
  import('./CoverPicker').then((module) => ({ default: module.CoverPicker }));

/**
 * The cover and the sample result on the detail page. A reader sees them when there are any; the owner also gets the
 * controls. A failed read hides the section from a reader: it is not needed to run the workflow.
 */
export function WorkflowShowcase({
  workflow,
  adVideo,
}: Readonly<{ workflow: WorkflowResponse; adVideo: boolean }>) {
  // The built-in Ad Video workflow has no owner who could choose either.
  if (!workflow.id || adVideo) return null;
  return <Showcase workflowId={workflow.id} owned={workflow.owned} />;
}

function Showcase({ workflowId, owned }: Readonly<{ workflowId: string; owned: boolean }>) {
  const { t } = useTranslation();
  const titleId = useId();
  const showcase = useShowcase(workflowId);
  const data = showcase.data;
  const hasAny = Boolean(data?.coverUrl ?? data?.sample);
  if (!owned && !hasAny) return null;

  return (
    <section className="showcase" aria-labelledby={titleId}>
      <h2 id={titleId}>{t(owned ? 'showcase.ownerTitle' : 'showcase.title')}</h2>
      {showcase.isPending && (
        <BusyRegion label={t('showcase.loading')}>
          <Skeleton shape="row" count={2} />
        </BusyRegion>
      )}
      {showcase.isError && !data && (
        <StatusBlock
          kind="error"
          message={problemDetailOf(showcase.error) ?? t('showcase.loadError')}
          action={{ label: t('common.state.retry'), onClick: () => void showcase.refetch() }}
        />
      )}
      {data?.coverUrl && (
        <img className="showcase__cover" src={data.coverUrl} alt={t('showcase.coverAlt')} />
      )}
      {data?.sample && <Sample sample={data.sample} />}
      {owned && data && (
        <OwnerControls
          workflowId={workflowId}
          coverAssetId={data.coverAssetId}
          hasSample={Boolean(data.sample)}
        />
      )}
    </section>
  );
}

/** The sample as every reader sees it; the owner's preview uses it too. */
export function Sample({ sample }: Readonly<{ sample: WorkflowSample }>) {
  const { t } = useTranslation();
  return (
    <div className="showcase__sample">
      <h3>{t('showcase.sampleTitle')}</h3>
      {sample.text && <StepOutput output={sample.text} hideRaw />}
      {sample.files.length > 0 && (
        <ul className="showcase__files">
          {sample.files.map((file) => (
            <li key={file.name}>
              <SampleFile file={file} />
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}

function SampleFile({ file }: Readonly<{ file: WorkflowSampleFile }>) {
  const { t } = useTranslation();
  const label = t('showcase.fileNamed', { name: file.name });
  if (file.mime?.startsWith('image/')) return <img src={file.url} alt={label} loading="lazy" />;
  if (file.mime?.startsWith('video/')) {
    return <video src={file.url} controls preload="metadata" aria-label={label} />;
  }
  if (file.mime?.startsWith('audio/')) {
    return <audio src={file.url} controls preload="metadata" aria-label={label} />;
  }
  return <a href={file.url}>{file.name}</a>;
}

function OwnerControls({
  workflowId,
  coverAssetId,
  hasSample,
}: Readonly<{
  workflowId: string;
  coverAssetId: string | null | undefined;
  hasSample: boolean;
}>) {
  const { t } = useTranslation();
  const change = useChangeShowcase(workflowId);
  const [picking, setPicking] = useState(false);
  const [status, setStatus] = useState<string | null>(null);
  const chooseRef = useRef<HTMLButtonElement>(null);
  const failure = change.isError
    ? (problemDetailOf(change.error) ?? t('showcase.saveFailed'))
    : null;

  const save = (next: ShowcaseChange, message: string) => {
    setStatus(null);
    change.mutate(next, {
      onSuccess: () => {
        setStatus(message);
        setPicking(false);
        // A Remove button leaves with what it removed.
        chooseRef.current?.focus();
      },
    });
  };

  return (
    <div className="showcase__owner">
      <p className="showcase__hint">{t('showcase.ownerHint')}</p>
      {!hasSample && <p className="showcase__hint">{t('showcase.sampleHint')}</p>}
      <div className="showcase__actions">
        <button
          ref={chooseRef}
          type="button"
          onClick={() => {
            change.reset();
            setStatus(null);
            setPicking(true);
          }}
        >
          {t(coverAssetId ? 'showcase.changeCover' : 'showcase.chooseCover')}
        </button>
        {coverAssetId && (
          <button
            type="button"
            disabled={change.isPending}
            onClick={() => save({ kind: 'cover', assetId: null }, t('showcase.coverRemoved'))}
          >
            {t('showcase.removeCover')}
          </button>
        )}
        {hasSample && (
          <button
            type="button"
            disabled={change.isPending}
            onClick={() => save({ kind: 'unpin' }, t('showcase.unpinned'))}
          >
            {t('showcase.unpin')}
          </button>
        )}
      </div>
      <output>{status}</output>
      {failure && !picking && <p role="alert">{failure}</p>}
      <LazyDialog open={picking} load={loadCoverPicker} onClose={() => setPicking(false)}>
        {(CoverPicker) => (
          <CoverPicker
            open={picking}
            selectedAssetId={coverAssetId}
            saving={change.isPending}
            error={failure}
            onChoose={(assetId) => save({ kind: 'cover', assetId }, t('showcase.coverSaved'))}
            onClose={() => setPicking(false)}
          />
        )}
      </LazyDialog>
    </div>
  );
}
