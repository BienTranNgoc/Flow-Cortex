import type { AssetBulkBodyAction } from '@flow-cortex/api-client';
import { useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { tagProblem } from '../assetRules';
import { MAX_SELECTION, TAG_MAX } from '../assetsApi';
import { ModalShell } from './ModalShell';

interface BulkBarProps {
  readonly count: number;
  /** The last selection change hit the cap of 200. */
  readonly capped: boolean;
  readonly busy: boolean;
  readonly onSelectAll: () => void;
  readonly onClear: () => void;
  readonly onAction: (action: AssetBulkBodyAction, tag?: string) => void;
}

/**
 * What the member can do with the selected assets. The bar is always visible; its actions are
 * disabled while nothing is selected.
 */
export function BulkBar({
  count,
  capped,
  busy,
  onSelectAll,
  onClear,
  onAction,
}: Readonly<BulkBarProps>) {
  const { t } = useTranslation();
  const tagId = useId();
  const errorId = useId();
  const [tag, setTag] = useState('');
  const [problem, setProblem] = useState<string | null>(null);
  const [confirming, setConfirming] = useState(false);
  const cancelRef = useRef<HTMLButtonElement>(null);
  const idle = busy || count === 0;

  function withTag(action: 'tag' | 'untag') {
    const refusal = tagProblem(tag);
    if (refusal) {
      setProblem(
        refusal === 'empty'
          ? t('assets.bulk.tagEmpty')
          : t('assets.bulk.tagTooLong', { max: TAG_MAX }),
      );
      return;
    }
    setProblem(null);
    onAction(action, tag.trim());
    setTag('');
  }

  return (
    <section className="assets-bulk" aria-label={t('assets.bulk.label')}>
      <div className="assets-bulk__row">
        <p role="status" className="assets-bulk__count assets-num">
          {count > 0 ? t('assets.bulk.selected', { count }) : ''}
        </p>
        <button type="button" className="assets-button" onClick={onSelectAll}>
          {t('assets.bulk.selectAll')}
        </button>
        <button type="button" className="assets-button" disabled={count === 0} onClick={onClear}>
          {t('assets.bulk.clear')}
        </button>
      </div>
      {capped && (
        <p role="alert" className="assets-bulk__notice">
          {t('assets.bulk.capped', { max: MAX_SELECTION })}
        </p>
      )}
      <div className="assets-bulk__row">
        <div className="assets-field">
          <label htmlFor={tagId}>{t('assets.bulk.tagLabel')}</label>
          <input
            id={tagId}
            className="assets-input"
            value={tag}
            placeholder={t('assets.bulk.tagPlaceholder')}
            aria-invalid={problem !== null || undefined}
            aria-describedby={problem ? errorId : undefined}
            onChange={(event) => setTag(event.target.value)}
          />
        </div>
        <button
          type="button"
          className="assets-button"
          disabled={idle}
          onClick={() => withTag('tag')}
        >
          {t('assets.bulk.tag')}
        </button>
        <button
          type="button"
          className="assets-button"
          disabled={idle}
          onClick={() => withTag('untag')}
        >
          {t('assets.bulk.untag')}
        </button>
        <button
          type="button"
          className="assets-button"
          disabled={idle}
          onClick={() => onAction('favorite')}
        >
          {t('assets.bulk.favorite')}
        </button>
        <button
          type="button"
          className="assets-button"
          disabled={idle}
          onClick={() => onAction('unfavorite')}
        >
          {t('assets.bulk.unfavorite')}
        </button>
        <button
          type="button"
          className="assets-button assets-button--danger"
          disabled={idle}
          onClick={() => setConfirming(true)}
        >
          {t('assets.bulk.trash')}
        </button>
      </div>
      {problem && (
        <p id={errorId} role="alert" className="assets-bulk__notice">
          {problem}
        </p>
      )}
      <ModalShell
        open={confirming}
        title={t('assets.bulk.trashTitle')}
        initialFocus={cancelRef}
        busy={false}
        onCancel={() => setConfirming(false)}
      >
        <p className="assets-dialog__text">{t('assets.bulk.trashMessage', { count })}</p>
        <div className="assets-dialog__actions">
          <button
            ref={cancelRef}
            type="button"
            className="assets-button"
            onClick={() => setConfirming(false)}
          >
            {t('assets.dialog.cancel')}
          </button>
          <button
            type="button"
            className="assets-button assets-button--danger"
            onClick={() => {
              setConfirming(false);
              onAction('trash');
            }}
          >
            {t('assets.bulk.trashConfirm')}
          </button>
        </div>
      </ModalShell>
    </section>
  );
}
