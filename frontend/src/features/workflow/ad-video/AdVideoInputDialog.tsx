import { CaretRight } from '@phosphor-icons/react';
import { useEffect, useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { useModalDialog } from '../../../lib/useModalDialog';
import { NodiPeek } from '../../auth/NodiPeek';
import {
  imageIssueTarget,
  type AdVideoInputCheck,
  type AdVideoInputIssue,
} from './adVideoInputChecks';
import './AdVideoInputDialog.css';

interface Props {
  result: AdVideoInputCheck | null;
  busy: boolean;
  productNames: readonly string[];
  onDismiss: () => void;
  onContinue: () => void;
  onRetry: () => void;
}

function focusInput(target: AdVideoInputIssue['target']) {
  if (target.startsWith('product_')) {
    const index = Number(target.slice(-1)) - 1;
    document
      .querySelectorAll<HTMLButtonElement>('.pv-image-tile button.pv-image-remove')
      [index]?.focus();
    return;
  }
  if (target === 'sceneNote') {
    (
      document.getElementById('pv-bg-note') ??
      document.querySelector<HTMLElement>('[aria-controls="pv-bg-panel"]')
    )?.focus();
    return;
  }
  const asset = target === 'mc' ? 'pv-mc' : 'pv-bg';
  const panel = document.getElementById(`${asset}-panel`);
  const button = panel?.querySelector<HTMLElement>('.pv-image-remove, [aria-pressed="true"]');
  (
    button ??
    document.getElementById(`${asset}-upload-trigger`) ??
    document.querySelector<HTMLElement>(`[aria-controls="${asset}-panel"]`)
  )?.focus();
}

export function AdVideoInputDialog({
  result,
  busy,
  productNames,
  onDismiss,
  onContinue,
  onRetry,
}: Readonly<Props>) {
  const { t } = useTranslation();
  const back = useRef<HTMLButtonElement>(null);
  const target = useRef<AdVideoInputIssue['target']>();
  const dialog = useModalDialog(result !== null, back);
  useEffect(() => {
    if (result === null && target.current) {
      focusInput(target.current);
      target.current = undefined;
    }
  }, [result]);

  const unavailable = result?.status === 'unavailable';
  const issues = result?.issues ?? [];
  const count = new Set(issues.map((issue) => issue.target)).size;
  const warningKey = issues.some((issue) => issue.target === 'sceneNote')
    ? 'warning'
    : 'imageWarning';
  return (
    <dialog
      ref={dialog}
      className="pv-input-dialog"
      aria-labelledby="pv-input-dialog-title"
      aria-describedby="pv-input-dialog-description"
      aria-busy={busy}
      onCancel={(event) => {
        event.preventDefault();
        if (!busy) onDismiss();
      }}
    >
      <div className="pv-input-dialog-header">
        <span className="pv-input-dialog-mascot">
          <NodiPeek pose={unavailable && !busy ? 'worried' : 'idle'} />
        </span>
        <div>
          <h2 id="pv-input-dialog-title" aria-live="polite">
            {busy
              ? t('workflow.adVideo.inspection.checking')
              : unavailable
                ? t('workflow.adVideo.inspection.unavailable')
                : t(`workflow.adVideo.inspection.${warningKey}`, { count })}
          </h2>
          <p id="pv-input-dialog-description">
            {t(
              unavailable
                ? 'workflow.adVideo.inspection.unavailableHint'
                : 'workflow.adVideo.inspection.warningHint',
            )}
          </p>
        </div>
      </div>
      {issues.length > 0 && (
        <ul className="pv-input-dialog-issues">
          {issues.map((issue) => (
            <li key={`${issue.target}:${issue.code}`}>
              <button
                type="button"
                className="pv-input-dialog-link"
                aria-disabled={busy}
                onClick={() => {
                  if (busy) return;
                  target.current = issue.target;
                  onDismiss();
                }}
              >
                {imageIssueTarget(issue.target, productNames) ||
                  t(`workflow.adVideo.inspection.targets.${issue.target}`)}
                <CaretRight size={14} aria-hidden="true" />
              </button>
              <p>{t(`workflow.adVideo.inspection.issues.${issue.code}`)}</p>
            </li>
          ))}
        </ul>
      )}
      <div className="pv-input-dialog-actions">
        <button
          ref={back}
          type="button"
          className="pv-secondary-btn"
          aria-disabled={busy}
          onClick={() => {
            if (!busy) onDismiss();
          }}
        >
          {t('workflow.adVideo.inspection.edit')}
        </button>
        {unavailable && (
          <button
            type="button"
            className="pv-secondary-btn"
            aria-disabled={busy}
            onClick={() => {
              if (!busy) onRetry();
            }}
          >
            {t('workflow.start.retry')}
          </button>
        )}
        <button
          type="button"
          className="primary-button"
          aria-disabled={busy}
          onClick={() => {
            if (!busy) onContinue();
          }}
        >
          {t('workflow.adVideo.inspection.continue')}
        </button>
      </div>
    </dialog>
  );
}
