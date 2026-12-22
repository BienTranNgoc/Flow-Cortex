import type { WorkflowVersionResponse } from '@flow-cortex/api-client';
import { useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import {
  useHotfix,
  useRenameVersion,
  useSaveVersion,
  useSetPublishedVersion,
} from '../useVersions';
import { versionProblem, type VersionProblem, type VersionRoute } from './errorMap';
import { LimitedField } from './LimitedField';
import { overLimit } from './textLimit';
import './versions.css';

/** What every owner action reports to the panel: an info line to show, and a refusal to show or act on. */
export interface ActionReports {
  readonly workflowId: string;
  /** `null` clears the info line. */
  readonly onNotice: (text: string | null) => void;
  readonly onProblem: (problem: VersionProblem) => void;
}

interface TextActionProps extends ActionReports {
  readonly route: Extract<VersionRoute, 'save' | 'hotfix'>;
}

/** The one-field form shared by Save version (changelog) and Hotfix (note). */
function TextAction({ workflowId, onNotice, onProblem, route }: Readonly<TextActionProps>) {
  const { t } = useTranslation();
  const save = useSaveVersion(workflowId);
  const hotfix = useHotfix(workflowId);
  const action = route === 'save' ? save : hotfix;
  const field = route === 'save' ? 'changelog' : 'note';
  const [text, setText] = useState('');
  const [fieldError, setFieldError] = useState<string>();

  function submit(event: FormEvent) {
    event.preventDefault();
    if (overLimit(text) || action.isPending) return;
    onNotice(null);
    setFieldError(undefined);
    action.mutate(text, {
      onSuccess: (saved) => {
        if (saved.deduplicated) onNotice(t('versions.deduplicated'));
        else setText('');
      },
      onError: (error) => {
        const problem = versionProblem(error, route, t);
        setFieldError(problem.fields[field]);
        onProblem(problem);
      },
    });
  }

  return (
    <form className="wf-versions__form" onSubmit={submit}>
      <LimitedField
        label={t(route === 'save' ? 'versions.actions.changelog' : 'versions.actions.note')}
        value={text}
        onChange={setText}
        error={fieldError}
      />
      <button
        type="submit"
        className="wf-versions__btn"
        disabled={overLimit(text) || action.isPending}
        aria-busy={action.isPending}
      >
        {t(
          route === 'save'
            ? action.isPending
              ? 'versions.actions.saving'
              : 'versions.actions.save'
            : action.isPending
              ? 'versions.actions.hotfixing'
              : 'versions.actions.hotfix',
        )}
      </button>
    </form>
  );
}

export function SaveVersionForm(props: Readonly<ActionReports>) {
  return <TextAction {...props} route="save" />;
}

export function HotfixForm(props: Readonly<ActionReports>) {
  return <TextAction {...props} route="hotfix" />;
}

interface RenameControlProps extends ActionReports {
  readonly version: WorkflowVersionResponse;
}

/** Rename is offered on `manual` and `hotfix` rows only; the server refuses the other two sources. */
export function RenameControl({
  workflowId,
  version,
  onNotice,
  onProblem,
}: Readonly<RenameControlProps>) {
  const { t } = useTranslation();
  const rename = useRenameVersion(workflowId);
  const [editing, setEditing] = useState(false);
  const [text, setText] = useState(version.changelog ?? '');
  const [fieldError, setFieldError] = useState<string>();

  if (version.source !== 'manual' && version.source !== 'hotfix') return null;

  function submit(event: FormEvent) {
    event.preventDefault();
    if (overLimit(text) || rename.isPending) return;
    onNotice(null);
    setFieldError(undefined);
    rename.mutate(
      { version: version.version, changelog: text },
      {
        onSuccess: () => setEditing(false),
        onError: (error) => {
          const problem = versionProblem(error, 'rename', t);
          setFieldError(problem.fields.changelog);
          onProblem(problem);
        },
      },
    );
  }

  if (!editing) {
    return (
      <button
        type="button"
        className="wf-versions__btn wf-versions__btn--quiet"
        onClick={() => {
          setText(version.changelog ?? '');
          setEditing(true);
        }}
      >
        {t('versions.actions.rename')}
      </button>
    );
  }
  return (
    <form className="wf-versions__form" onSubmit={submit}>
      <LimitedField
        label={t('versions.actions.renameLabel', { n: version.version })}
        value={text}
        onChange={setText}
        error={fieldError}
      />
      <div className="wf-versions__actions">
        <button
          type="submit"
          className="wf-versions__btn"
          disabled={overLimit(text) || rename.isPending}
          aria-busy={rename.isPending}
        >
          {t(rename.isPending ? 'versions.actions.renaming' : 'versions.actions.renameSave')}
        </button>
        <button
          type="button"
          className="wf-versions__btn wf-versions__btn--quiet"
          onClick={() => setEditing(false)}
        >
          {t('versions.actions.cancel')}
        </button>
      </div>
    </form>
  );
}

interface SetPublishedButtonProps extends ActionReports {
  readonly version: WorkflowVersionResponse;
}

/** Points the workflow at this version; sends the version row id, not its number. */
export function SetPublishedButton({
  workflowId,
  version,
  onNotice,
  onProblem,
}: Readonly<SetPublishedButtonProps>) {
  const { t } = useTranslation();
  const publish = useSetPublishedVersion(workflowId);
  if (version.published) return null;
  return (
    <button
      type="button"
      className="wf-versions__btn wf-versions__btn--quiet"
      aria-busy={publish.isPending}
      disabled={publish.isPending}
      onClick={() => {
        onNotice(null);
        publish.mutate(version.id, {
          onError: (error) => onProblem(versionProblem(error, 'setPublished', t)),
        });
      }}
    >
      {t(publish.isPending ? 'versions.actions.settingPublished' : 'versions.actions.setPublished')}
    </button>
  );
}
