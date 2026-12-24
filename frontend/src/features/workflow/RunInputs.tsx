import type { RunInputResponse } from '@flow-cortex/api-client';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { BusyRegion } from '../../app/BusyRegion';
import { Skeleton } from '../../app/Skeleton';
import { linkNeedsRenewal } from '../../lib/signedLinks';
import { useRunInputsQuery } from './useWorkflows';

interface RunInputsProps {
  runId: string;
  /** When true, collapses uploaded media behind a compact disclosure bar until opened. */
  collapsible?: boolean;
  /** Optional original file name shown on the collapsed disclosure summary. */
  fileName?: string | undefined;
}

interface InputItemProps {
  input: RunInputResponse;
  imageNumber: number;
  /** Called when the file fails to load; returns true when it is renewing the link instead. */
  onLoadError: (input: RunInputResponse) => boolean;
}

function InputItem({ input, imageNumber, onLoadError }: Readonly<InputItemProps>) {
  const { t } = useTranslation();
  const [gone, setGone] = useState(false);

  if (gone) {
    return <p className="run-input-gone">{t('workflow.inputs.expired')}</p>;
  }
  const onError = () => {
    if (!onLoadError(input)) {
      setGone(true);
    }
  };
  if (input.kind === 'video') {
    return (
      <video // NOSONAR: member-uploaded run input; the data model has no caption source, an empty track would not provide captions
        className="run-input-media run-input-video"
        controls
        preload="metadata"
        src={input.url}
        onError={onError}
      />
    );
  }
  if (input.kind === 'audio') {
    return (
      <audio // NOSONAR: member-uploaded run input; the data model has no caption source, an empty track would not provide captions
        className="run-input-media run-input-audio"
        controls
        src={input.url}
        onError={onError}
      />
    );
  }
  if (input.kind === 'document') {
    return (
      <a href={input.url} target="_blank" rel="noreferrer">
        {t('workflow.inputs.document')}
      </a>
    );
  }
  return (
    <img
      className="run-input-media run-input-image"
      loading="lazy"
      src={input.url}
      alt={t('workflow.inputs.imageAlt', { number: imageNumber })}
      onError={onError}
    />
  );
}

/** The files the member uploaded for this run. */
export function RunInputs({ runId, collapsible = false, fileName }: Readonly<RunInputsProps>) {
  const { t } = useTranslation();
  const headingId = useId();
  const query = useRunInputsQuery(runId);
  const fileLine = fileName ? (
    <p className="run-file">{t('workflow.file', { name: fileName })}</p>
  ) : null;

  if (query.isError) {
    return (
      <>
        {fileLine}
        <p role="alert" className="run-inputs-status run-inputs-error">
          {t('workflow.inputs.loadError')}
        </p>
      </>
    );
  }
  if (query.isPending) {
    return (
      <>
        {fileLine}
        <BusyRegion label={t('workflow.inputs.loading')} className="run-inputs-status">
          <Skeleton shape="row" />
        </BusyRegion>
      </>
    );
  }
  const inputs = query.data;
  if (inputs.length === 0) {
    return fileLine;
  }

  // An expired link fails like a deleted file; renew it first, and only a link that still fails
  // while unexpired means the file is gone.
  const onLoadError = (input: RunInputResponse) => {
    if (!linkNeedsRenewal(input.expiresAt)) {
      return false;
    }
    void query.refetch();
    return true;
  };

  let imageNumber = 0;
  const grid = (
    <ul className="run-inputs-grid">
      {inputs.map((input) => {
        if (input.kind !== 'video' && input.kind !== 'audio') {
          imageNumber += 1;
        }
        return (
          <li
            key={`${input.bindingKey}:${input.url}`}
            className={`run-input run-input-${input.kind === 'audio' ? 'audio' : 'visual'}`}
          >
            <InputItem input={input} imageNumber={imageNumber} onLoadError={onLoadError} />
          </li>
        );
      })}
    </ul>
  );

  if (collapsible) {
    return (
      <section className="run-inputs run-inputs--collapsible" aria-labelledby={headingId}>
        <details className="run-inputs-disclosure">
          <summary className="run-inputs-summary">
            <span className="run-inputs-summary-left">
              <svg
                className="run-inputs-icon"
                width="15"
                height="15"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="2"
                strokeLinecap="round"
                strokeLinejoin="round"
                aria-hidden="true"
              >
                <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
                <polyline points="14 2 14 8 20 8" />
              </svg>
              <span id={headingId} className="run-inputs-summary-title">
                {t('workflow.inputs.heading')}
              </span>
              {fileName && <span className="run-inputs-summary-file">{fileName}</span>}
            </span>
            <span className="run-inputs-summary-toggle">{t('workflow.inputs.previewToggle')}</span>
          </summary>
          <div className="run-inputs-disclosure-body">{grid}</div>
        </details>
      </section>
    );
  }

  return (
    <section className="run-inputs" aria-labelledby={headingId}>
      <h2 id={headingId} className="run-inputs-heading">
        {t('workflow.inputs.heading')}
      </h2>
      {grid}
    </section>
  );
}
