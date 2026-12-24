import { useEffect, useRef, type RefObject } from 'react';

/**
 * Closes a mounted modal `<dialog>` on a click on its backdrop. A drag that starts in the content and ends on the
 * backdrop also clicks the dialog, so the press must have started there too.
 */
export function useBackdropClose(
  dialogRef: RefObject<HTMLDialogElement>,
  onClose: () => void,
): void {
  const latestOnClose = useRef(onClose);
  useEffect(() => {
    latestOnClose.current = onClose;
  }, [onClose]);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    let pressedBackdrop = false;
    const onPointerDown = (event: PointerEvent) => {
      pressedBackdrop = event.target === dialog;
    };
    const onClick = (event: MouseEvent) => {
      if (pressedBackdrop && event.target === dialog) latestOnClose.current();
    };
    dialog.addEventListener('pointerdown', onPointerDown);
    dialog.addEventListener('click', onClick);
    return () => {
      dialog.removeEventListener('pointerdown', onPointerDown);
      dialog.removeEventListener('click', onClick);
    };
  }, [dialogRef]);
}
