import { useEffect, useId, useRef } from 'react';
import { useTranslation } from 'react-i18next';

interface DeleteAllMemoryDialogProps {
  open: boolean;
  deleting: boolean;
  failed: boolean;
  onKeep: () => void;
  onDelete: () => void;
}

export function DeleteAllMemoryDialog({ open, ...rest }: Readonly<DeleteAllMemoryDialogProps>) {
  return open ? <DeleteAllMemoryForm {...rest} /> : null;
}

/** Mounted only while open: a native modal that starts on "Keep", Escape keeps, and focus goes back to what opened it. */
function DeleteAllMemoryForm({
  deleting,
  failed,
  onKeep,
  onDelete,
}: Readonly<Omit<DeleteAllMemoryDialogProps, 'open'>>) {
  const { t } = useTranslation();
  const titleId = useId();
  const textId = useId();
  const dialogRef = useRef<HTMLDialogElement>(null);
  const keepRef = useRef<HTMLButtonElement>(null);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    const opener = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    dialog.showModal();
    keepRef.current?.focus();
    return () => {
      dialog.close();
      if (opener?.isConnected) opener.focus();
    };
  }, []);

  return (
    <dialog
      ref={dialogRef}
      className="chat-dialog"
      aria-labelledby={titleId}
      aria-describedby={textId}
      aria-busy={deleting || undefined}
      onCancel={(event) => {
        event.preventDefault();
        if (!deleting) onKeep();
      }}
    >
      <h2 id={titleId}>{t('chat.memory.deleteAllDialog.title')}</h2>
      <p id={textId}>{t('chat.memory.deleteAllDialog.text')}</p>
      {failed && (
        <p role="alert" className="form-error">
          {t('chat.memory.deleteAllDialog.failed')}
        </p>
      )}
      <div className="chat-dialog__actions">
        <button
          ref={keepRef}
          type="button"
          className="chat-button"
          aria-disabled={deleting || undefined}
          onClick={() => {
            if (!deleting) onKeep();
          }}
        >
          {t('chat.delete.keep')}
        </button>
        <button
          type="button"
          className="chat-button chat-button--danger"
          aria-disabled={deleting || undefined}
          aria-busy={deleting || undefined}
          onClick={() => {
            if (!deleting) onDelete();
          }}
        >
          {deleting ? t('chat.delete.deleting') : t('chat.delete.confirm')}
        </button>
      </div>
    </dialog>
  );
}
