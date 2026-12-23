import { setToken, type WorkflowResponse } from '@flow-cortex/api-client';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, settled, stubApi, type Handler } from '../../../test/fakeApi';
import { FakeXhr } from '../../../test/fakeXhr';
import { stubModalDialog } from '../../../test/modalDialog';
import { ReportWorkflowButton } from './ReportWorkflowButton';
import { WorkflowReviews } from './WorkflowReviews';

const REVIEWS = '/api/v1/workflows/w1/reviews';
const REPORT = '/api/v1/workflows/w1/report';
const NONE = { status: 404, body: { status: 404 } };
const MINE = {
  id: 'r0',
  rating: 4,
  body: 'Good',
  images: [{ id: 'img1', url: 'https://files.test/1.png', expiresAt: '2099-01-01T00:00:00Z' }],
  helpfulCount: 0,
  createdAt: '2026-12-01T00:00:00Z',
  updatedAt: '2026-12-01T00:00:00Z',
};
const THEIRS = {
  ...MINE,
  id: 'r1',
  body: 'Saved me hours',
  images: [],
  helpfulCount: 2,
  helpfulByMe: false,
  mine: false,
  authorName: 'Mai',
};

function pageOf(...data: unknown[]): Handler {
  return { status: 200, body: { data, meta: { total: data.length, page: 0, size: 10 } } };
}

const BASE: Record<string, Handler> = {
  [`GET ${REVIEWS}`]: pageOf(),
  [`GET ${REVIEWS}/mine`]: NONE,
  [`GET ${REVIEWS}/summary`]: { status: 200, body: { average: null, total: 0, distribution: {} } },
};

function show(routes: Record<string, Handler>, workflow: Partial<WorkflowResponse> = {}) {
  const calls = stubApi({ ...BASE, ...routes });
  const { queryClient } = renderRoute(
    '/',
    '/',
    <WorkflowReviews
      workflow={{ id: 'w1', visibility: 'public', owned: false, ...workflow } as WorkflowResponse}
    />,
  );
  return { calls, queryClient };
}

describe('workflow reviews', () => {
  let restore: () => void;
  beforeEach(() => {
    restore = stubModalDialog();
    setToken('t', true);
    FakeXhr.instances.length = 0;
    vi.stubGlobal('XMLHttpRequest', FakeXhr);
    URL.createObjectURL = vi.fn(() => 'blob:preview');
    URL.revokeObjectURL = vi.fn();
  });
  afterEach(() => {
    restore();
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('asks for a rating, then sends it as a number with the comment', async () => {
    const { calls } = show({ [`PUT ${REVIEWS}/mine`]: { status: 200, body: MINE } });
    await userEvent.click(await screen.findByRole('button', { name: 'Write a review' }));
    const form = screen.getByRole('form', { name: 'Write a review' });

    await userEvent.click(within(form).getByRole('button', { name: 'Save review' }));
    expect(within(form).getByRole('alert')).toHaveTextContent('Choose a rating.');

    await userEvent.click(within(form).getByRole('radio', { name: '5 stars' }));
    await userEvent.type(within(form).getByLabelText('Comment (optional)'), ' Great ');
    await userEvent.click(within(form).getByRole('button', { name: 'Save review' }));

    expect(await screen.findByText('Review saved.')).toBeInTheDocument();
    expect(calls.find((call) => call.method === 'PUT')?.body).toEqual({
      rating: 5,
      body: 'Great',
      images: [],
    });
  });

  it('keeps the form and shows the reason when the server refuses the review', async () => {
    show({
      [`PUT ${REVIEWS}/mine`]: {
        status: 403,
        body: { status: 403, detail: 'Complete a run before reviewing' },
      },
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Write a review' }));
    await userEvent.click(screen.getByRole('radio', { name: '3 stars' }));
    await userEvent.click(screen.getByRole('button', { name: 'Save review' }));

    expect(await screen.findByText('Complete a run before reviewing')).toBeInTheDocument();
    expect(screen.getByRole('radio', { name: '3 stars' })).toBeChecked();
  });

  it('keeps the current images of an edited review and adds the uploaded one', async () => {
    const { calls } = show({
      [`GET ${REVIEWS}/mine`]: { status: 200, body: MINE },
      [`POST ${REVIEWS}/image-uploads`]: {
        status: 201,
        body: { uploadId: 'up1', url: 'https://store.test/put', headers: {} },
      },
      [`PUT ${REVIEWS}/mine`]: { status: 200, body: MINE },
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Edit review' }));
    await userEvent.upload(
      screen.getByLabelText('Images (optional)'),
      new File(['x'], 'shot.png', { type: 'image/png' }),
    );
    await waitFor(() => expect(FakeXhr.instances).toHaveLength(1));
    expect(screen.getByRole('button', { name: 'Save review' })).toBeDisabled();

    const upload = FakeXhr.instances[0] as FakeXhr;
    act(() => {
      upload.status = 200;
      upload.onload?.();
    });
    await waitFor(() => expect(screen.getByRole('button', { name: 'Save review' })).toBeEnabled());
    await userEvent.click(screen.getByRole('button', { name: 'Save review' }));

    await screen.findByText('Review saved.');
    expect(calls.find((call) => call.method === 'PUT')?.body).toMatchObject({
      images: ['img1', 'up1'],
    });
  });

  it('refuses a file over the image limit without an upload', async () => {
    const { calls } = show({});
    await userEvent.click(await screen.findByRole('button', { name: 'Write a review' }));
    const big = new File(['x'], 'big.png', { type: 'image/png' });
    Object.defineProperty(big, 'size', { value: 5 * 1024 * 1024 + 1 });
    await userEvent.upload(screen.getByLabelText('Images (optional)'), big);

    expect(await screen.findByRole('alert')).toHaveTextContent('larger than 5 MB');
    expect(calls.some((call) => call.method === 'POST')).toBe(false);
  });

  it('deletes the review after a confirmation', async () => {
    let deleted = false;
    show({
      [`GET ${REVIEWS}/mine`]: () => (deleted ? NONE : { status: 200, body: MINE }),
      [`DELETE ${REVIEWS}/mine`]: () => {
        deleted = true;
        return { status: 204 };
      },
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Delete review' }));
    const dialog = await screen.findByRole('dialog', { name: 'Delete your review?' });
    await userEvent.click(within(dialog).getByRole('button', { name: 'Delete review' }));

    expect(await screen.findByRole('button', { name: 'Write a review' })).toBeInTheDocument();
    expect(screen.getByText('Review deleted.')).toBeInTheDocument();
  });

  it('marks a review helpful and shows the new count', async () => {
    const { calls } = show({
      [`GET ${REVIEWS}`]: pageOf(THEIRS),
      [`PUT ${REVIEWS}/r1/helpful`]: { status: 200, body: { helpful: true, helpfulCount: 3 } },
    });
    await userEvent.click(await screen.findByRole('button', { name: /by Mai is helpful/ }));

    await waitFor(() =>
      expect(screen.getByRole('button', { name: /by Mai is helpful/ })).toHaveAttribute(
        'aria-pressed',
        'true',
      ),
    );
    expect(screen.getByText('Helpful (3)')).toBeInTheDocument();
    expect(calls.find((call) => call.path.endsWith('/helpful'))?.body).toEqual({ helpful: true });
  });

  it('reports a review and then says it was reported', async () => {
    const { calls } = show({
      [`GET ${REVIEWS}`]: pageOf(THEIRS),
      [`POST ${REVIEWS}/r1/report`]: { status: 200, body: { reported: true } },
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Report the review by Mai' }));
    await userEvent.click(await screen.findByRole('radio', { name: 'Harassment' }));
    await userEvent.click(screen.getByRole('button', { name: 'Send report' }));

    expect(await screen.findByText(/You reported this/)).toBeInTheDocument();
    expect(calls.find((call) => call.method === 'POST')?.body).toEqual({
      reason: 'harassment',
      details: null,
    });
  });

  it('gives the member no helpful or report button on their own review', async () => {
    show({ [`GET ${REVIEWS}`]: pageOf({ ...THEIRS, mine: true, authorName: 'Me' }) });
    await screen.findByText('Saved me hours');

    expect(screen.queryByRole('button', { name: /is helpful/ })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Report/ })).not.toBeInTheDocument();
  });

  it('lets the owner read reviews but not write one', async () => {
    const { calls, queryClient } = show({}, { owned: true });
    await settled(queryClient);

    expect(screen.getByText('No reviews yet.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Write a review' })).not.toBeInTheDocument();
    expect(calls.some((call) => call.path.endsWith('/mine'))).toBe(false);
  });

  it('says the member review is loading until the answer arrives', async () => {
    let answer: (reply: { status: number; body: unknown }) => void = () => {};
    show({
      [`GET ${REVIEWS}/mine`]: () =>
        new Promise((resolve) => {
          answer = resolve;
        }),
    });
    expect(await screen.findByText('Loading your review')).toBeInTheDocument();

    answer(NONE);

    expect(await screen.findByRole('button', { name: 'Write a review' })).toBeInTheDocument();
    expect(screen.queryByText('Loading your review')).not.toBeInTheDocument();
  });

  it('shows nothing on a private workflow', () => {
    const { calls } = show({}, { visibility: 'private', owned: true });

    expect(screen.queryByRole('heading')).not.toBeInTheDocument();
    expect(calls).toHaveLength(0);
  });
});

describe('report a workflow', () => {
  let restore: () => void;
  beforeEach(() => {
    restore = stubModalDialog();
    setToken('t', true);
  });
  afterEach(() => {
    restore();
    setToken(null);
    vi.unstubAllGlobals();
  });

  async function open(routes: Record<string, Handler>) {
    const calls = stubApi(routes);
    renderRoute('/', '/', <ReportWorkflowButton workflowId="w1" name="Echo" />);
    expect(calls).toHaveLength(0);
    await userEvent.click(screen.getByRole('button', { name: 'Report Echo' }));
    return calls;
  }

  it('needs a reason, sends the report and then shows it as reported', async () => {
    const calls = await open({
      [`GET ${REPORT}`]: { status: 200, body: { reported: false } },
      [`POST ${REPORT}`]: { status: 200, body: { reported: true } },
    });
    await userEvent.click(await screen.findByRole('button', { name: 'Send report' }));
    expect(screen.getByRole('alert')).toHaveTextContent('Choose a reason.');
    await userEvent.click(screen.getByRole('radio', { name: 'Scam' }));
    await userEvent.type(screen.getByLabelText('Details (optional)'), 'Asks for a password');
    await userEvent.click(screen.getByRole('button', { name: 'Send report' }));

    expect(await screen.findByText(/You reported this/)).toBeInTheDocument();
    expect(calls.find((call) => call.method === 'POST')?.body).toEqual({
      reason: 'scam',
      details: 'Asks for a password',
    });
  });

  it('shows the reported state instead of the form to a member who already reported', async () => {
    await open({ [`GET ${REPORT}`]: { status: 200, body: { reported: true } } });

    expect(await screen.findByText(/You reported this/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Send report' })).not.toBeInTheDocument();
  });

  it('shows why the server refused', async () => {
    await open({
      [`GET ${REPORT}`]: { status: 200, body: { reported: false } },
      [`POST ${REPORT}`]: { status: 429, body: { status: 429, detail: 'Too many reports' } },
    });
    await userEvent.click(await screen.findByRole('radio', { name: 'Spam' }));
    await userEvent.click(screen.getByRole('button', { name: 'Send report' }));

    expect(await screen.findByText('Too many reports')).toBeInTheDocument();
  });
});
