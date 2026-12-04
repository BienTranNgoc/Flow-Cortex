import { useId, useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { useModalDialog } from '../../lib/useModalDialog';
import { SHORTCUTS } from './builderShortcuts';
import './WorkflowBuilderPage.css';

interface ShortcutsDialogProps {
  readonly open: boolean;
  readonly onClose: () => void;
}

/** Lists every keyboard shortcut of the builder; Escape or Close returns focus to where it was. */
export function ShortcutsDialog({ open, onClose }: Readonly<ShortcutsDialogProps>) {
  const { t } = useTranslation();
  const titleId = useId();
  const closeRef = useRef<HTMLButtonElement>(null);
  const dialogRef = useModalDialog(open, closeRef);

  return (
    <dialog
      ref={dialogRef}
      className="wb-dialog"
      aria-labelledby={titleId}
      onCancel={(event) => {
        event.preventDefault();
        onClose();
      }}
      onClose={() => {
        if (open) onClose();
      }}
    >
      <h2 id={titleId} className="wb-dialog__title">
        {t('workflowBuilder.shortcuts.title')}
      </h2>
      <dl className="wb-shortcuts">
        {SHORTCUTS.map(({ action, keys }) => (
          <div key={action} className="wb-shortcuts__row">
            <dt>
              <kbd>{keys}</kbd>
            </dt>
            <dd>{t(`workflowBuilder.shortcuts.actions.${action}`)}</dd>
          </div>
        ))}
      </dl>
      <div className="wb-dialog__actions">
        <button ref={closeRef} type="button" onClick={onClose}>
          {t('workflowBuilder.shortcuts.close')}
        </button>
      </div>
    </dialog>
  );
}
