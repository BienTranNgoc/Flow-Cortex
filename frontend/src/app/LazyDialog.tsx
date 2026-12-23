import { ErrorBoundary } from '@flow-cortex/ui-kit';
import {
  lazy,
  Suspense,
  useEffect,
  useId,
  useRef,
  useState,
  type ComponentType,
  type ReactNode,
} from 'react';
import { useTranslation } from 'react-i18next';
import './LazyDialog.css';

interface LazyDialogProps<P> {
  readonly open: boolean;
  /** Imports the dialog. */
  readonly load: () => Promise<{ default: ComponentType<P> }>;
  /** Closes a dialog that could not load. */
  readonly onClose: () => void;
  /** Renders the loaded dialog, given the same `open`. */
  readonly children: (Dialog: ComponentType<P>) => ReactNode;
}

/**
 * Loads a dialog and its styles the first time it opens, so a page or a list of cards does not carry them. It stays
 * mounted afterwards: a dialog hands focus back to its opener when `open` turns false. When it cannot load, only the
 * dialog says so.
 */
export function LazyDialog<P>({ open, load, onClose, children }: Readonly<LazyDialogProps<P>>) {
  const { t } = useTranslation();
  const [opened, setOpened] = useState(open);
  // A lazy component keeps a failed import for good, so each attempt gets its own.
  const [attempt, setAttempt] = useState(() => ({ number: 0, Dialog: lazy(load) }));
  useEffect(() => {
    if (open) setOpened(true);
  }, [open]);
  if (!open && !opened) return null;

  const renew = () => setAttempt((last) => ({ number: last.number + 1, Dialog: lazy(load) }));

  return (
    <ErrorBoundary
      key={attempt.number}
      fallback={
        <LoadFailed
          onRetry={renew}
          onClose={() => {
            setOpened(false);
            renew();
            onClose();
          }}
        />
      }
    >
      <Suspense fallback={<span role="status">{t('common.state.loading')}</span>}>
        {children(attempt.Dialog as unknown as ComponentType<P>)}
      </Suspense>
    </ErrorBoundary>
  );
}

function LoadFailed({ onRetry, onClose }: Readonly<{ onRetry: () => void; onClose: () => void }>) {
  const { t } = useTranslation();
  const textId = useId();
  const dialogRef = useRef<HTMLDialogElement>(null);
  const retryRef = useRef<HTMLButtonElement>(null);
  const openerRef = useRef<Element | null>(null);

  // Either choice removes this dialog. Focus goes back to its opener, where the loaded dialog will return it too.
  useEffect(() => {
    if (!dialogRef.current?.open) {
      openerRef.current = document.activeElement;
      dialogRef.current?.showModal();
    }
    retryRef.current?.focus();
    return () => {
      if (openerRef.current instanceof HTMLElement) openerRef.current.focus();
    };
  }, []);

  return (
    <dialog
      ref={dialogRef}
      className="lazy-dialog-error"
      aria-labelledby={textId}
      onCancel={(event) => {
        event.preventDefault();
        onClose();
      }}
      // A browser may close the dialog on a repeated Escape despite `preventDefault`.
      onClose={onClose}
    >
      <p id={textId} role="alert">
        {t('common.dialog.loadFailed')}
      </p>
      <div className="lazy-dialog-error__actions">
        <button type="button" onClick={onClose}>
          {t('common.dialog.close')}
        </button>
        <button ref={retryRef} type="button" onClick={onRetry}>
          {t('common.state.retry')}
        </button>
      </div>
    </dialog>
  );
}
