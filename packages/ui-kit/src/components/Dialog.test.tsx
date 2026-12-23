import { useRef, useState } from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { Button } from './Button';
import { Dialog } from './Dialog';

/** What a browser does with Escape on an open modal dialog. */
function pressEscape(dialog: HTMLElement): void {
  const goesOn = fireEvent(dialog, new Event('cancel', { cancelable: true }));
  if (goesOn) closeByBrowser(dialog);
}

function closeByBrowser(dialog: HTMLElement): void {
  dialog.removeAttribute('open');
  fireEvent(dialog, new Event('close'));
}

function Rejection({ busy = false, onClose }: Readonly<{ busy?: boolean; onClose?: () => void }>) {
  const [open, setOpen] = useState(false);
  const safe = useRef<HTMLButtonElement>(null);
  const close = () => {
    onClose?.();
    setOpen(false);
  };
  return (
    <>
      <Button onClick={() => setOpen(true)}>Reject</Button>
      <Dialog
        open={open}
        onClose={close}
        busy={busy}
        title="Reject the translation?"
        description="Your edits are not sent."
        initialFocus={safe}
        footer={
          <>
            <Button variant="danger">Reject it</Button>
            <Button ref={safe} onClick={close}>
              Go back
            </Button>
          </>
        }
      >
        <input type="file" aria-label="Reason" />
      </Dialog>
    </>
  );
}

function openRejection(props: { busy?: boolean; onClose?: () => void } = {}) {
  render(<Rejection {...props} />);
  const opener = screen.getByRole('button', { name: 'Reject' });
  opener.focus();
  fireEvent.click(opener);
  return { opener, dialog: screen.getByRole('dialog', { name: 'Reject the translation?' }) };
}

describe('Dialog', () => {
  afterEach(() => {
    Reflect.deleteProperty(HTMLDialogElement.prototype, 'showModal');
  });

  it('opens as a modal, so that the browser keeps the focus inside', () => {
    const showModal = vi.fn(function show(this: HTMLDialogElement) {
      this.setAttribute('open', '');
    });
    Object.defineProperty(HTMLDialogElement.prototype, 'showModal', {
      configurable: true,
      value: showModal,
    });

    openRejection();

    expect(showModal).toHaveBeenCalledTimes(1);
  });

  it('is named by its title and described by its description', () => {
    const { dialog } = openRejection();

    expect(dialog).toHaveAccessibleName('Reject the translation?');
    expect(dialog).toHaveAccessibleDescription('Your edits are not sent.');
  });

  it('starts on the safe element', () => {
    openRejection();

    expect(screen.getByRole('button', { name: 'Go back' })).toHaveFocus();
  });

  it('starts on its title when no safe element is given', () => {
    render(
      <Dialog open onClose={vi.fn()} title="Run details">
        <button type="button">Delete</button>
      </Dialog>,
    );

    expect(screen.getByRole('heading', { name: 'Run details' })).toHaveFocus();
  });

  it('closes on Escape and returns the focus to the opener', () => {
    const onClose = vi.fn();
    const { opener, dialog } = openRejection({ onClose });

    pressEscape(dialog);

    expect(onClose).toHaveBeenCalledTimes(1);
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(opener).toHaveFocus();
  });

  it('returns the focus when it is closed from inside', () => {
    const { opener } = openRejection();

    fireEvent.click(screen.getByRole('button', { name: 'Go back' }));

    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(opener).toHaveFocus();
  });

  it('stays open on Escape and on a backdrop press while busy', () => {
    const onClose = vi.fn();
    const { dialog } = openRejection({ busy: true, onClose });

    pressEscape(dialog);
    fireEvent.mouseDown(dialog);
    fireEvent.click(dialog);

    expect(onClose).not.toHaveBeenCalled();
    expect(dialog).toHaveAttribute('open');
  });

  it('opens again when the browser closes it while busy', () => {
    const onClose = vi.fn();
    const { dialog } = openRejection({ busy: true, onClose });

    closeByBrowser(dialog);

    expect(onClose).not.toHaveBeenCalled();
    expect(dialog).toHaveAttribute('open');
  });

  it('closes on a backdrop press', () => {
    const onClose = vi.fn();
    const { dialog } = openRejection({ onClose });

    fireEvent.mouseDown(dialog);
    fireEvent.click(dialog);

    expect(onClose).toHaveBeenCalledTimes(1);
  });

  it('stays open for a press inside and for one that began inside', () => {
    const onClose = vi.fn();
    const { dialog } = openRejection({ onClose });
    const text = screen.getByText('Your edits are not sent.');

    fireEvent.mouseDown(text);
    fireEvent.click(text);
    fireEvent.mouseDown(text);
    fireEvent.click(dialog);

    expect(onClose).not.toHaveBeenCalled();
  });

  it('stays open when a file field inside it is cancelled', () => {
    const onClose = vi.fn();
    openRejection({ onClose });

    fireEvent(screen.getByLabelText('Reason'), new Event('cancel', { bubbles: true }));

    expect(onClose).not.toHaveBeenCalled();
  });
});
