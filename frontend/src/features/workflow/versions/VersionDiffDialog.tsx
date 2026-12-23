import type { WorkflowVersionDiffResponse, WorkflowVersionResponse } from '@flow-cortex/api-client';
import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { BusyRegion } from '../../../app/BusyRegion';
import { Skeleton } from '../../../app/Skeleton';
import { useModalDialog } from '../../../lib/useModalDialog';
import { useDiffQuery } from '../useVersions';
import { versionProblem, type VersionProblem } from './errorMap';
import './versions.css';

interface VersionDiffDialogProps {
  readonly workflowId: string;
  readonly owned: boolean;
  /** The versions the panel has loaded; each is a choice for either side. */
  readonly versions: readonly WorkflowVersionResponse[];
  /** Called once per refusal so the panel can apply a follow-up such as refetching the list. */
  readonly onEffect: (problem: VersionProblem) => void;
}

interface Pair {
  readonly source: string;
  readonly target: string;
}

function DiffResult({ diff }: Readonly<{ diff: WorkflowVersionDiffResponse }>) {
  const { t } = useTranslation();
  const labelId = useId();
  const nothing = !diff.name.changed && !diff.inputFormChanged && diff.steps.length === 0;
  return (
    <div className="wf-versions__diff">
      {diff.skeleton && (
        <p role="status" className="wf-versions__notice">
          {t('versions.diff.skeleton')}
        </p>
      )}
      {diff.name.changed && (
        <p>
          {t('versions.diff.nameChanged', {
            before: diff.name.before ?? '',
            after: diff.name.after ?? '',
          })}
        </p>
      )}
      {diff.inputFormChanged && <p>{t('versions.diff.inputFormChanged')}</p>}
      {nothing &&<p>{t('versions.diff.noChanges')}</p>}
      {diff.steps.length > 0 && (
        // A table wider than the dialog scrolls inside this region, so it takes focus for the keyboard.
        <div className="wf-versions__scroll" tabIndex={0} role="region" aria-labelledby={labelId}>
          <span id={labelId} className="visually-hidden">
            {t('versions.diff.tableLabel')}
          </span>
          <table className="wf-versions__table">
            <thead>
              <tr>
                <th scope="col">{t('versions.diff.step')}</th>
                <th scope="col">{t('versions.diff.type')}</th>
                <th scope="col">{t('versions.diff.change')}</th>
                {!diff.skeleton && <th scope="col">{t('versions.diff.fields')}</th>}
              </tr>
            </thead>
            <tbody>
              {diff.steps.map((step) => (
                <tr key={step.stepId}>
                  <th scope="row">{step.name ?? step.stepId}</th>
                  <td>{step.type}</td>
                  <td>{t(`versions.diff.status.${step.status}`)}</td>
                  {!diff.skeleton && <td>{step.changedFields.join(', ')}</td>}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
}

/** The Compare button and the dialog with two selects; `draft` is offered to the owner only. */
export function VersionDiffDialog({
  workflowId,
  owned,
  versions,
  onEffect,
}: Readonly<VersionDiffDialogProps>) {
  const { t } = useTranslation();
  const [open, setOpen] = useState(false);
  const [source, setSource] = useState('');
  const [target, setTarget] = useState('');
  const [pair, setPair] = useState<Pair | null>(null);
  const [draftDropped, setDraftDropped] = useState(false);
  const sourceRef = useRef<HTMLSelectElement>(null);
  const dialogRef = useModalDialog(open, sourceRef);
  const titleId = useId();
  const sourceId = useId();
  const targetId = useId();
  const diff = useDiffQuery(workflowId, pair?.source ?? '', pair?.target ?? '', pair !== null);
  const draftAllowed = owned && !draftDropped;

  const problem = diff.isError
    ? versionProblem(diff.error, 'diff', t, { sides: [pair?.source ?? '', pair?.target ?? ''] })
    : undefined;
  const effect = problem?.effect;

  // The alert shows inside the dialog; the draft option is this dialog's own state and the rest of
  // the follow-ups (a stale list) belong to the panel.
  useEffect(() => {
    if (!problem) return;
    if (problem.effect === 'dropDraft') {
      setDraftDropped(true);
      setSource((value) => (value === 'draft' ? '' : value));
      setTarget((value) => (value === 'draft' ? '' : value));
    }
    onEffect(problem);
    // eslint-disable-next-line react-hooks/exhaustive-deps -- fires once per refusal, not per render
  }, [diff.errorUpdatedAt, effect]);

  function run(event: FormEvent) {
    event.preventDefault();
    if (!source || !target) return;
    setPair({ source, target });
  }

  function options() {
    return (
      <>
        <option value="">{t('versions.diff.choose')}</option>
        {draftAllowed && <option value="draft">{t('versions.diff.draft')}</option>}
        <option value="published">{t('versions.diff.published')}</option>
        {versions.map((v) => (
          <option key={v.id} value={String(v.version)}>
            {t('versions.diff.version', { n: v.version })}
          </option>
        ))}
      </>
    );
  }

  return (
    <>
      <button
        type="button"
        className="wf-versions__btn wf-versions__btn--quiet"
        onClick={() => setOpen(true)}
      >
        {t('versions.diff.open')}
      </button>
      <dialog
        ref={dialogRef}
        className="wf-versions__dialog wf-versions__dialog--wide"
        aria-labelledby={titleId}
        onClose={() => setOpen(false)}
      >
        <h3 id={titleId}>{t('versions.diff.title')}</h3>
        <form className="wf-versions__form" onSubmit={run}>
          <div className="wf-versions__field">
            <label htmlFor={sourceId}>{t('versions.diff.source')}</label>
            <select
              id={sourceId}
              ref={sourceRef}
              className="wf-versions__select"
              value={source}
              onChange={(event) => setSource(event.target.value)}
            >
              {options()}
            </select>
          </div>
          <div className="wf-versions__field">
            <label htmlFor={targetId}>{t('versions.diff.target')}</label>
            <select
              id={targetId}
              className="wf-versions__select"
              value={target}
              onChange={(event) => setTarget(event.target.value)}
            >
              {options()}
            </select>
          </div>
          <button type="submit" className="wf-versions__btn" disabled={!source || !target}>
            {t('versions.diff.run')}
          </button>
        </form>
        {diff.isPending && pair && (
          <BusyRegion label={t('versions.diff.loading')}>
            <Skeleton shape="row" count={2} />
          </BusyRegion>
        )}
        {problem && (
          <p role="alert" className="wf-versions__error">
            {problem.message}
          </p>
        )}
        {diff.data && <DiffResult diff={diff.data} />}
        <div className="wf-versions__actions">
          <button
            type="button"
            className="wf-versions__btn wf-versions__btn--quiet"
            onClick={() => setOpen(false)}
          >
            {t('versions.diff.close')}
          </button>
        </div>
      </dialog>
    </>
  );
}
