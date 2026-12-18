import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import i18n from '../../lib/i18n';
import { stubModalDialog } from '../../test/modalDialog';
import { StopRunDialog } from './StopRunDialog';

const TEXT =
  "The running step will be stopped as soon as possible. Remaining steps won't run and won't be charged. Results of finished steps are kept.";

interface HarnessProps {
  chargedCredits?: number | null | undefined;
  stopping?: boolean;
  onKeep?: () => void;
  onStop?: () => void;
}

function Harness({ chargedCredits, stopping = false, onKeep, onStop }: Readonly<HarnessProps>) {
  const [open, setOpen] = useState(false);
  return (
    <>
      <button type="button" onClick={() => setOpen(true)}>
        Stop workflow
      </button>
      <StopRunDialog
        open={open}
        chargedCredits={chargedCredits}
        stopping={stopping}
        onKeep={() => {
          onKeep?.();
          setOpen(false);
        }}
        onStop={() => onStop?.()}
      />
    </>
  );
}

async function openDialog() {
  const user = userEvent.setup();
  await user.click(screen.getByRole('button', { name: 'Stop workflow' }));
  return { user, dialog: await screen.findByRole('dialog', { name: 'Stop this workflow?' }) };
}

describe('StopRunDialog', () => {
  let restore: () => void;
  beforeEach(() => {
    restore = stubModalDialog();
  });
  afterEach(() => {
    restore();
  });

  it('says what stopping does, offers both choices, and starts on "Keep running"', async () => {
    render(<Harness />);

    const { dialog } = await openDialog();

    expect(dialog).toHaveTextContent(TEXT);
    expect(screen.getByRole('button', { name: 'Keep running' })).toHaveFocus();
    expect(screen.getByRole('button', { name: 'Stop' })).toBeInTheDocument();
  });

  it('closes on "Keep running" without stopping and gives focus back to "Stop workflow"', async () => {
    const onKeep = vi.fn();
    const onStop = vi.fn();
    render(<Harness onKeep={onKeep} onStop={onStop} />);

    const { user } = await openDialog();
    await user.click(screen.getByRole('button', { name: 'Keep running' }));

    expect(onKeep).toHaveBeenCalledTimes(1);
    expect(onStop).not.toHaveBeenCalled();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Stop workflow' })).toHaveFocus();
  });

  it('treats Escape as "Keep running"', async () => {
    const onKeep = vi.fn();
    const onStop = vi.fn();
    render(<Harness onKeep={onKeep} onStop={onStop} />);

    const { user } = await openDialog();
    await user.keyboard('{Escape}');

    expect(onKeep).toHaveBeenCalledTimes(1);
    expect(onStop).not.toHaveBeenCalled();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Stop workflow' })).toHaveFocus();
  });

  it('shows what the run has been charged so far when the amount is known', async () => {
    render(<Harness chargedCredits={60} />);

    const { dialog } = await openDialog();

    expect(dialog).toHaveTextContent('Charged for this run so far: 60 credits');
  });

  it.each([null, undefined])('shows no charged line when the amount is %s', async (amount) => {
    render(<Harness chargedCredits={amount} />);

    const { dialog } = await openDialog();

    expect(dialog).not.toHaveTextContent(/Charged for this run/);
  });

  it('reports "Stop" and shows it busy while the stop is being sent', async () => {
    const onStop = vi.fn();
    const { rerender } = render(<Harness onStop={onStop} />);

    const { user } = await openDialog();
    await user.click(screen.getByRole('button', { name: 'Stop' }));
    expect(onStop).toHaveBeenCalledTimes(1);

    rerender(<Harness onStop={onStop} stopping />);
    const busy = screen.getByRole('button', { name: 'Stopping…' });
    expect(busy).toHaveAttribute('aria-busy', 'true');
    expect(busy).toHaveAttribute('aria-disabled', 'true');
    await user.click(busy);
    expect(onStop).toHaveBeenCalledTimes(1);
  });

  describe('in Vietnamese', () => {
    beforeEach(async () => {
      await i18n.changeLanguage('vi');
    });
    afterEach(async () => {
      await i18n.changeLanguage('en');
    });

    it('asks, explains and offers both choices in Vietnamese, with the charge grouped the vi-VN way', async () => {
      render(<Harness chargedCredits={1500} />);

      const user = userEvent.setup();
      await user.click(screen.getByRole('button', { name: 'Stop workflow' }));
      const dialog = await screen.findByRole('dialog', { name: 'Dừng quy trình này?' });

      expect(dialog).toHaveTextContent(
        'Bước đang chạy sẽ được yêu cầu dừng ngay khi có thể. Các bước còn lại sẽ không chạy và không bị tính phí. Kết quả của các bước đã xong vẫn được giữ lại.',
      );
      expect(dialog).toHaveTextContent('Đã tính cho lượt chạy này: 1.500 Credit');
      expect(screen.getByRole('button', { name: 'Tiếp tục chạy' })).toHaveFocus();
      expect(screen.getByRole('button', { name: 'Dừng' })).toBeInTheDocument();
    });
  });
});
