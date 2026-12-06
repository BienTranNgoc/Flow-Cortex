import type { WorkflowResponse, WorkflowVersionResponse } from '@flow-cortex/api-client';
import { useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { BusyRegion } from '../../../app/BusyRegion';
import { Skeleton } from '../../../app/Skeleton';
import { StatusBlock } from '../../../app/StatusBlock';
import { activeLocale } from '../../../lib/i18n';
import { usePinQuery, useVersionsQuery, versionKeys } from '../useVersions';
import { versionProblem, type VersionProblem } from './errorMap';
import { PinBanner, PinControl } from './PinControl';
import { RollbackConfirm } from './RollbackConfirm';
import { VersionDiffDialog } from './VersionDiffDialog';
import {
  HotfixForm,
  RenameControl,
  SaveVersionForm,
  SetPublishedButton,
  type ActionReports,
} from './VersionActions';
import './versions.css';

interface VersionsPanelProps {
  readonly workflow: WorkflowResponse;
  /** The caller knows which workflow is Product Video (capabilities id or the fixed id). */
  readonly productVideo: boolean;
}

interface RowProps {
  readonly version: WorkflowVersionResponse;
  readonly owned: boolean;
  readonly pinned: number | null | undefined;
  readonly pinHidden: boolean;
  readonly reports: ActionReports;
}

function VersionRow({ version, owned, pinned, pinHidden, reports }: Readonly<RowProps>) {
  const { t } = useTranslation();
  const released = version.releasedAt
    ? new Date(version.releasedAt).toLocaleString(activeLocale())
    : undefined;
  return (
    <li className="wf-versions__row" data-version={version.version}>
      <div className="wf-versions__head">
        <h4 className="wf-versions__name">
          {t('versions.panel.versionHeading', { n: version.version })}
        </h4>
        <span className={`wf-versions__badge wf-versions__badge--${version.source}`}>
          {t(`versions.source.${version.source}`)}
        </span>
        {version.published && (
          <span className="wf-versions__badge wf-versions__badge--published">
            {t('versions.panel.published')}
          </span>
        )}
        {pinned === version.version && (
          <span className="wf-versions__badge">{t('versions.panel.pinned')}</span>
        )}
      </div>
      <p className="wf-versions__changelog">
        {version.changelog || t('versions.panel.noChangelog')}
      </p>
      <p className="wf-versions__meta">
        {released && <span>{t('versions.panel.released', { date: released })}</span>}
        {version.restoredFromVersion != null && (
          <span>{t('versions.panel.restoredFrom', { n: version.restoredFromVersion })}</span>
        )}
      </p>
      <div className="wf-versions__actions">
        {owned ? (
          <>
            <RenameControl {...reports} version={version} />
            <RollbackConfirm {...reports} version={version.version} />
            <SetPublishedButton {...reports} version={version} />
          </>
        ) : (
          !pinHidden &&
          pinned !== version.version && (
            <PinControl
              workflowId={reports.workflowId}
              version={version.version}
              onProblem={reports.onProblem}
            />
          )
        )}
      </div>
    </li>
  );
}

/**
 * The Versions panel of one workflow: list, owner write controls, or pin for everyone else. It
 * owns the follow-ups a refusal asks for (design D-6): refetch the workflow or the list, drop the
 * Pin control, or remove the panel for a built-in workflow.
 */
export function VersionsPanel({ workflow, productVideo }: Readonly<VersionsPanelProps>) {
  const { t } = useTranslation();
  const client = useQueryClient();
  const workflowId = workflow.id ?? '';
  const owned = workflow.owned;
  const [open, setOpen] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [alert, setAlert] = useState<string | null>(null);
  const [removed, setRemoved] = useState<string | null>(null);
  const [pinHidden, setPinHidden] = useState(false);
  const bodyId = useId();
  const versions = useVersionsQuery(workflowId, open && workflowId !== '');
  const pin = usePinQuery(workflowId, !owned && workflowId !== '');

  if (!workflowId || productVideo) return null;

  function applyEffect(problem: VersionProblem) {
    switch (problem.effect) {
      case 'refetchList':
        void client.invalidateQueries({ queryKey: versionKeys.list(workflowId) });
        break;
      case 'refetchWorkflow':
        void client.invalidateQueries({ queryKey: versionKeys.workflow(workflowId), exact: true });
        break;
      case 'removePanel':
        setRemoved(problem.message);
        break;
      case 'hidePin':
        setPinHidden(true);
        break;
      default:
        break;
    }
  }

  const reports: ActionReports = {
    workflowId,
    onNotice: (text) => {
      setNotice(text);
      if (text !== null) setAlert(null);
    },
    onProblem: (problem) => {
      applyEffect(problem);
      // A message under an input is shown by that input.
      setAlert(Object.keys(problem.fields).length > 0 ? null : problem.message);
    },
  };

  if (removed !== null) {
    return (
      <section className="wf-versions">
        <p role="alert" className="wf-versions__error">
          {removed}
        </p>
      </section>
    );
  }

  const rows = versions.data?.pages.flatMap((page) => page.items) ?? [];
  const listProblem = versions.isError ? versionProblem(versions.error, 'list', t) : undefined;

  return (
    <section className="wf-versions" aria-label={t('versions.panel.title')}>
      {!owned && <PinBanner workflowId={workflowId} onProblem={reports.onProblem} />}
      <button
        type="button"
        className="wf-versions__toggle"
        aria-expanded={open}
        aria-controls={bodyId}
        onClick={() => setOpen((value) => !value)}
      >
        {t('versions.panel.title')}
      </button>
      <div id={bodyId} hidden={!open} className="wf-versions__body">
        {open && (
          <>
            {owned && (
              <div className="wf-versions__owner">
                <SaveVersionForm {...reports} />
                <HotfixForm {...reports} />
              </div>
            )}
            {notice && (
              <p role="status" className="wf-versions__notice">
                {notice}
              </p>
            )}
            {alert && (
              <p role="alert" className="wf-versions__error">
                {alert}
              </p>
            )}
            {versions.isPending && (
              <BusyRegion label={t('versions.panel.loading')}>
                <Skeleton shape="row" count={3} />
              </BusyRegion>
            )}
            {listProblem && (
              <StatusBlock
                kind="error"
                message={listProblem.message}
                action={
                  listProblem.effect === 'gone'
                    ? { label: t('versions.panel.backToList'), to: '/workflows' }
                    : { label: t('versions.panel.retry'), onClick: () => void versions.refetch() }
                }
              />
            )}
            {versions.isSuccess && rows.length === 0 && (
              <StatusBlock kind="empty" message={t('versions.panel.empty')} />
            )}
            {rows.length > 0 && (
              <>
                <VersionDiffDialog
                  workflowId={workflowId}
                  owned={owned}
                  versions={rows}
                  onEffect={applyEffect}
                />
                <ol className="wf-versions__list">
                  {rows.map((version) => (
                    <VersionRow
                      key={version.id}
                      version={version}
                      owned={owned}
                      pinned={pin.data?.pinnedVersion}
                      pinHidden={pinHidden}
                      reports={reports}
                    />
                  ))}
                </ol>
              </>
            )}
            {versions.hasNextPage && (
              <button
                type="button"
                className="wf-versions__btn wf-versions__btn--quiet wf-versions__more"
                aria-busy={versions.isFetchingNextPage}
                disabled={versions.isFetchingNextPage}
                onClick={() => void versions.fetchNextPage()}
              >
                {t(
                  versions.isFetchingNextPage
                    ? 'versions.panel.loadingMore'
                    : 'versions.panel.loadMore',
                )}
              </button>
            )}
          </>
        )}
      </div>
    </section>
  );
}
