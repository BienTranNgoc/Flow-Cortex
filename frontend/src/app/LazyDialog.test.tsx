import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useRef, useState } from 'react';
import { useModalDialog } from '../lib/useModalDialog';
import { stubModalDialog } from '../test/modalDialog';
import { LazyDialog } from './LazyDialog';

function Dialog({ open, onClose }: Readonly<{ open: boolean; onClose: () => void }>) {
  const closeRef = useRef<HTMLButtonElement>(null);
  const dialogRef = useModalDialog(open, closeRef);
  return (
    <dialog ref={dialogRef}>
      <button ref={closeRef} type="button" onClick={onClose}>
        Close
      </button>
    </dialog>
  );
}

function Host({ load }: Readonly<{ load: () => Promise<{ default: typeof Dialog }> }>) {
  const [open, setOpen] = useState(false);
  const close = () => setOpen(false);
  return (
    <>
      <input aria-label="Draft" />
      <button type="button" onClick={() => setOpen(true)}>
        Open
      </button>
      <LazyDialog open={open} load={load} onClose={close}>
        {(Loaded) => <Loaded open={open} onClose={close} />}
      </LazyDialog>
    </>
  );
}

describe('LazyDialog', () => {
  let restore: () => void;
  beforeEach(() => {
    restore = stubModalDialog();
  });
  afterEach(() => {
    restore();
    vi.restoreAllMocks();
  });

  it('keeps the page and its text when the dialog cannot load, and Retry loads it again', async () => {
    vi.spyOn(console, 'error').mockImplementation(() => undefined);
    const load = vi
      .fn<[], Promise<{ default: typeof Dialog }>>()
      .mockRejectedValueOnce(new TypeError('Failed to fetch dynamically imported module'))
      .mockResolvedValue({ default: Dialog });
    render(<Host load={load} />);
    await userEvent.type(screen.getByLabelText('Draft'), 'half a review');
    await userEvent.click(screen.getByRole('button', { name: 'Open' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('This dialog could not be loaded.');
    const retry = screen.getByRole('button', { name: 'Retry' });
    expect(retry).toHaveFocus();
    await userEvent.click(retry);
    const close = await screen.findByRole('button', { name: 'Close' });
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(load).toHaveBeenCalledTimes(2);
    expect(screen.getByLabelText('Draft')).toHaveValue('half a review');

    await userEvent.click(close);
    expect(screen.getByRole('button', { name: 'Open' })).toHaveFocus();
  });

  it('closes a dialog that cannot load, and loads it again on the next open', async () => {
    vi.spyOn(console, 'error').mockImplementation(() => undefined);
    const load = vi
      .fn<[], Promise<{ default: typeof Dialog }>>()
      .mockRejectedValueOnce(new TypeError('Failed to fetch dynamically imported module'))
      .mockResolvedValue({ default: Dialog });
    render(<Host load={load} />);
    await userEvent.click(screen.getByRole('button', { name: 'Open' }));
    await screen.findByRole('alert');

    await userEvent.click(screen.getByRole('button', { name: 'Close' }));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Open' })).toHaveFocus();
    expect(load).toHaveBeenCalledTimes(1);

    await userEvent.click(screen.getByRole('button', { name: 'Open' }));
    expect(await screen.findByRole('dialog')).toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('loads on first open, moves focus into the dialog and hands it back on close', async () => {
    let arrive: () => void = () => undefined;
    const load = vi.fn(
      () =>
        new Promise<{ default: typeof Dialog }>((resolve) => {
          arrive = () => resolve({ default: Dialog });
        }),
    );
    render(<Host load={load} />);
    expect(load).not.toHaveBeenCalled();

    await userEvent.click(screen.getByRole('button', { name: 'Open' }));
    expect(screen.getByRole('status')).toHaveTextContent('Loading…');
    arrive();

    const close = await screen.findByRole('button', { name: 'Close' });
    expect(close).toHaveFocus();
    await userEvent.click(close);
    expect(screen.getByRole('button', { name: 'Open' })).toHaveFocus();
  });
});
