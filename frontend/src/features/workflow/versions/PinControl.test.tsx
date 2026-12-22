import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type FakeReply } from '../../../test/fakeApi';
import { stubModalDialog } from '../../../test/modalDialog';
import { PinBanner, PinControl } from './PinControl';

const PIN = '/api/v1/workflows/w1/pin';
const noop = () => {};

describe('PinControl and PinBanner', () => {
  let restore: () => void;
  beforeEach(() => {
    restore = stubModalDialog();
  });
  afterEach(() => {
    restore();
  });

  it('pins version 1 with the typed reason', async () => {
    const calls = stubApi({
      [`POST ${PIN}`]: { status: 200, body: { pinnedVersion: 1, reason: 'stable for my batch' } },
    });
    renderRoute('/', '/', <PinControl workflowId="w1" version={1} onProblem={noop} />);
    const user = userEvent.setup();

    await user.click(screen.getByRole('button', { name: 'Pin' }));
    const dialog = await screen.findByRole('dialog', { name: 'Pin version 1' });
    await user.type(within(dialog).getByLabelText('Reason (optional)'), 'stable for my batch');
    await user.click(within(dialog).getByRole('button', { name: 'Pin this version' }));

    await vi.waitFor(() =>
      expect(calls.find((call) => call.method === 'POST')?.body).toEqual({
        version: 1,
        reason: 'stable for my batch',
      }),
    );
  });

  it('shows "You run version 3" and clears it after Unpin answers 204', async () => {
    let pinned: number | null = 3;
    const calls = stubApi({
      [`GET ${PIN}`]: () => ({ status: 200, body: { pinnedVersion: pinned } }) as FakeReply,
      [`DELETE ${PIN}`]: () => {
        pinned = null;
        return { status: 204 };
      },
    });
    renderRoute('/', '/', <PinBanner workflowId="w1" onProblem={noop} />);
    const user = userEvent.setup();

    expect(await screen.findByText('You run version 3')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Unpin' }));

    await vi.waitFor(() => expect(screen.queryByText('You run version 3')).not.toBeInTheDocument());
    expect(calls.filter((call) => call.method === 'DELETE')).toHaveLength(1);
  });

  it('renders no banner when nothing is pinned', async () => {
    stubApi({ [`GET ${PIN}`]: { status: 200, body: { pinnedVersion: null } } });
    const { container } = renderRoute('/', '/', <PinBanner workflowId="w1" onProblem={noop} />);

    await vi.waitFor(() => expect(vi.mocked(fetch)).toHaveBeenCalled());
    expect(container).toBeEmptyDOMElement();
  });
});
