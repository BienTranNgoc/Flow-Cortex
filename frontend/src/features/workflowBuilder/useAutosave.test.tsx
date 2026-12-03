import { act, fireEvent, renderHook, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute } from '../../test/fakeApi';
import { stubBuilderApi, writes } from './builderTestKit';
import { AUTOSAVE_DELAY_MS, useAutosave, type SaveOutcome } from './useAutosave';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

interface Props {
  value: string;
  valid: boolean;
  send: () => Promise<SaveOutcome>;
}

const ok = () => Promise.resolve<SaveOutcome>('ok');

function mount(send: Props['send'], initial: Partial<Props> = {}) {
  return renderHook(
    (props: Props) =>
      useAutosave({
        dirty: props.value !== '',
        valid: props.valid,
        signature: props.value,
        send: props.send,
        resend: props.send,
      }),
    { initialProps: { value: '', valid: true, send, ...initial } },
  );
}

describe('useAutosave', () => {
  beforeEach(() => {
    vi.useFakeTimers();
  });
  afterEach(() => {
    vi.useRealTimers();
  });

  it('sends nothing at 1499 ms and one request at 1500 ms', async () => {
    const send = vi.fn(ok);
    const { rerender } = mount(send);
    rerender({ value: 'a', valid: true, send });

    await act(() => vi.advanceTimersByTimeAsync(AUTOSAVE_DELAY_MS - 1));
    expect(send).not.toHaveBeenCalled();
    await act(() => vi.advanceTimersByTimeAsync(1));
    expect(send).toHaveBeenCalledTimes(1);
  });

  it('sends ten changes within a second as one request', async () => {
    const send = vi.fn(ok);
    const { rerender } = mount(send);
    for (let n = 1; n <= 10; n += 1) {
      rerender({ value: `v${n}`, valid: true, send });
      await act(() => vi.advanceTimersByTimeAsync(100));
    }
    await act(() => vi.advanceTimersByTimeAsync(AUTOSAVE_DELAY_MS));

    expect(send).toHaveBeenCalledTimes(1);
  });

  it('never sends an invalid value and says so', async () => {
    const send = vi.fn(ok);
    const { rerender, result } = mount(send);
    rerender({ value: '{', valid: false, send });

    await act(() => vi.advanceTimersByTimeAsync(10_000));

    expect(send).not.toHaveBeenCalled();
    expect(result.current.status).toBe('invalid');
  });

  it('sends a change made during a request once, after the answer', async () => {
    const answers: (() => void)[] = [];
    const send = vi.fn(
      () =>
        new Promise<SaveOutcome>((resolve) => {
          answers.push(() => resolve('ok'));
        }),
    );
    const { rerender } = mount(send);
    rerender({ value: 'a', valid: true, send });
    await act(() => vi.advanceTimersByTimeAsync(AUTOSAVE_DELAY_MS));
    expect(send).toHaveBeenCalledTimes(1);

    rerender({ value: 'ab', valid: true, send });
    await act(() => vi.advanceTimersByTimeAsync(AUTOSAVE_DELAY_MS));
    expect(send).toHaveBeenCalledTimes(1);

    await act(async () => answers[0]?.());
    await act(() => vi.advanceTimersByTimeAsync(0));
    expect(send).toHaveBeenCalledTimes(2);
  });

  // The unmount flush is what covers in-app navigation and a step switch: both unmount the panel.
  it('sends the pending change when the panel is left within 500 ms', async () => {
    const send = vi.fn(ok);
    const { rerender, unmount } = mount(send);
    rerender({ value: 'a', valid: true, send });
    await act(() => vi.advanceTimersByTimeAsync(500));
    expect(send).not.toHaveBeenCalled();

    unmount();

    expect(send).toHaveBeenCalledTimes(1);
  });

  it('pauses after a failed save until the next change, and Retry sends again', async () => {
    const send = vi.fn((): Promise<SaveOutcome> => Promise.resolve('failed'));
    const { rerender, result } = mount(send);
    rerender({ value: 'a', valid: true, send });
    await act(() => vi.advanceTimersByTimeAsync(AUTOSAVE_DELAY_MS));
    expect(result.current.status).toBe('failed');

    await act(() => vi.advanceTimersByTimeAsync(10_000));
    expect(send).toHaveBeenCalledTimes(1);

    act(() => result.current.retry());
    await act(() => vi.advanceTimersByTimeAsync(0));
    expect(send).toHaveBeenCalledTimes(2);

    rerender({ value: 'ab', valid: true, send });
    await act(() => vi.advanceTimersByTimeAsync(AUTOSAVE_DELAY_MS));
    expect(send).toHaveBeenCalledTimes(3);
  });
});

describe('the panel while a save is unsent or failed', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('shows Could not save with Retry, keeps the text, and asks the browser for the leave warning', async () => {
    const { calls } = stubBuilderApi({
      steps: [{ id: 'a', type: 'echo', name: 'A' }],
      override: (call) => {
        if (call.method === 'PATCH') throw new TypeError('Failed to fetch');
        return undefined;
      },
    });
    renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Edit A' }));
    const name = screen.getByRole('textbox', { name: 'Name' });

    fireEvent.change(name, { target: { value: 'Typed' } });
    await user.click(screen.getByRole('button', { name: 'Save now' }));

    expect(await screen.findByText('Could not save')).toBeVisible();
    expect(screen.getByRole('button', { name: 'Retry' })).toBeVisible();
    expect(name).toHaveValue('Typed');
    await waitFor(() => expect(writes(calls)).toHaveLength(1));
    const leaving = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(leaving);
    expect(leaving.defaultPrevented).toBe(true);
  });
});
