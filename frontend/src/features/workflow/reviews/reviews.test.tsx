import { setToken, type WorkflowResponse } from '@flow-cortex/api-client';
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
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
  images: [
    { id: 'img1', url: 'https://files.test/1.png', expiresAt: '2099-01-01T00:00:00Z' },
    { id: 'img2', url: 'https://files.test/2.png', expiresAt: '2099-01-01T00:00:00Z' },
  ],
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
  [`GET ${REVIEWS}/summary`]: {
    status: 200,
    body: { average: null, total: 0, distribution: {}, canReview: true },
  },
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

async function openReviewsModal() {
  await userEvent.click(await screen.findByRole('button', { name: /View all/ }));
  return screen.findByRole('dialog', { name: 'Reviews' });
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

  it('loads only summary until the reviews modal is opened', async () => {
    const { calls, queryClient } = show({
      [`GET ${REVIEWS}/summary`]: {
        status: 200,
        body: { average: 4.8, total: 12, distribution: { '5': 10, '4': 2 }, canReview: true },
      },
    });
    await settled(queryClient);

    expect(screen.getByText('4.8')).toBeInTheDocument();
    expect(screen.getByText('12 reviews')).toBeInTheDocument();
    expect(calls.map((call) => call.path)).toEqual([`${REVIEWS}/summary`]);
  });

  it('asks for a rating, then sends it as a number with the comment', async () => {
    const { calls } = show({ [`PUT ${REVIEWS}/mine`]: { status: 200, body: MINE } });
    const modal = await openReviewsModal();
    await userEvent.click(await within(modal).findByRole('button', { name: 'Write a review' }));
    const form = within(modal).getByRole('form', { name: 'Write a review' });

    await userEvent.click(within(form).getByRole('button', { name: 'Save review' }));
    expect(within(form).getByRole('alert')).toHaveTextContent('Choose a rating.');

    await userEvent.click(within(form).getByRole('radio', { name: '5 stars' }));
    await userEvent.type(within(form).getByLabelText('Comment (optional)'), ' Great ');
    await userEvent.click(within(form).getByRole('button', { name: 'Save review' }));

    expect(await within(modal).findByText('Review saved.')).toBeInTheDocument();
    expect(calls.find((call) => call.method === 'PUT')?.body).toEqual({
      rating: 5,
      body: 'Great',
      images: [],
    });
  });

  it('locks the write button when canReview is false', async () => {
    const scrollTo = vi.fn();
    vi.stubGlobal('scrollTo', scrollTo);
    show({
      [`GET ${REVIEWS}/summary`]: {
        status: 200,
        body: { average: null, total: 0, distribution: {}, canReview: false },
      },
    });
    const modal = await openReviewsModal();

    expect(await within(modal).findByRole('button', { name: 'Write a review' })).toBeDisabled();
    await userEvent.click(
      within(modal).getByRole('button', { name: 'Scroll up to try this workflow' }),
    );
    expect(scrollTo).toHaveBeenCalledWith({ top: 0, behavior: 'smooth' });
  });

  it('keeps the form and shows the reason when the server refuses the review', async () => {
    show({
      [`PUT ${REVIEWS}/mine`]: {
        status: 403,
        body: { status: 403, detail: 'Complete a run before reviewing' },
      },
    });
    const modal = await openReviewsModal();
    await userEvent.click(await within(modal).findByRole('button', { name: 'Write a review' }));
    await userEvent.click(within(modal).getByRole('radio', { name: '3 stars' }));
    await userEvent.click(within(modal).getByRole('button', { name: 'Save review' }));

    expect(await within(modal).findByText('Complete a run before reviewing')).toBeInTheDocument();
    expect(within(modal).getByRole('radio', { name: '3 stars' })).toBeChecked();
  });

  it('keeps the current images of an edited review and adds the uploaded one', async () => {
    const { calls } = show({
      [`GET ${REVIEWS}/mine`]: { status: 200, body: { ...MINE, images: [MINE.images[0]] } },
      [`POST ${REVIEWS}/image-uploads`]: {
        status: 201,
        body: { uploadId: 'up1', url: 'https://store.test/put', headers: {} },
      },
      [`PUT ${REVIEWS}/mine`]: { status: 200, body: MINE },
    });
    const modal = await openReviewsModal();
    await userEvent.click(await within(modal).findByRole('button', { name: 'Edit review' }));
    await userEvent.upload(
      within(modal).getByLabelText('Images (optional)'),
      new File(['x'], 'shot.png', { type: 'image/png' }),
    );
    await waitFor(() => expect(FakeXhr.instances).toHaveLength(1));
    expect(within(modal).getByRole('button', { name: 'Save review' })).toBeDisabled();

    const upload = FakeXhr.instances[0] as FakeXhr;
    act(() => {
      upload.status = 200;
      upload.onload?.();
    });
    await waitFor(() =>
      expect(within(modal).getByRole('button', { name: 'Save review' })).toBeEnabled(),
    );
    await userEvent.click(within(modal).getByRole('button', { name: 'Save review' }));

    await within(modal).findByText('Review saved.');
    expect(calls.find((call) => call.method === 'PUT')?.body).toMatchObject({
      images: ['img1', 'up1'],
    });
  });

  it('refuses a file over the image limit without an upload', async () => {
    const { calls } = show({});
    const modal = await openReviewsModal();
    await userEvent.click(await within(modal).findByRole('button', { name: 'Write a review' }));
    const big = new File(['x'], 'big.png', { type: 'image/png' });
    Object.defineProperty(big, 'size', { value: 5 * 1024 * 1024 + 1 });
    await userEvent.upload(within(modal).getByLabelText('Images (optional)'), big);

    expect(await within(modal).findByRole('alert')).toHaveTextContent('larger than 5 MB');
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
    const modal = await openReviewsModal();
    await userEvent.click(await within(modal).findByRole('button', { name: 'Delete review' }));
    const dialog = await screen.findByRole('dialog', { name: 'Delete your review?' });
    await userEvent.click(within(dialog).getByRole('button', { name: 'Delete review' }));

    expect(await within(modal).findByRole('button', { name: 'Write a review' })).toBeInTheDocument();
    expect(within(modal).getByText('Review deleted.')).toBeInTheDocument();
  });

  it('filters by clickable star bars, withComment, and withImages chips', async () => {
    show({
      [`GET ${REVIEWS}/summary`]: {
        status: 200,
        body: { average: 4.5, total: 2, distribution: { '5': 1, '4': 1 }, canReview: true },
      },
      [`GET ${REVIEWS}`]: pageOf(THEIRS),
    });
    const modal = await openReviewsModal();
    await within(modal).findByText('Saved me hours');

    await userEvent.click(within(modal).getByRole('button', { name: /5 stars/ }));
    await userEvent.click(within(modal).getByRole('button', { name: 'With comment' }));
    await userEvent.click(within(modal).getByRole('button', { name: 'With images' }));

    await waitFor(() =>
      expect(
        vi.mocked(fetch).mock.calls.some(([url]) => {
          const href = String(url);
          const params = new URL(href, 'https://test.local').searchParams;
          return (
            href.startsWith(`${REVIEWS}?`) &&
            params.get('rating') === '5' &&
            params.get('withComment') === 'true' &&
            params.get('withImages') === 'true'
          );
        }),
      ).toBe(true),
    );
  });

  it('opens the image lightbox and navigates between images', async () => {
    show({
      [`GET ${REVIEWS}`]: pageOf({ ...THEIRS, images: MINE.images }),
    });
    const modal = await openReviewsModal();
    await userEvent.click(await within(modal).findByRole('button', { name: 'Zoom image 1' }));

    const lightbox = await screen.findByRole('dialog', { name: 'Review image' });
    expect(within(lightbox).getByText('Image 1 / 2')).toBeInTheDocument();

    await userEvent.click(within(lightbox).getByRole('button', { name: 'Next image' }));
    expect(within(lightbox).getByText('Image 2 / 2')).toBeInTheDocument();

    await userEvent.click(within(lightbox).getByRole('button', { name: 'Close' }));
    expect(screen.queryByRole('dialog', { name: 'Review image' })).not.toBeInTheDocument();
  });

  it('keeps the modal and the typed text when the file picker is dismissed', async () => {
    show({});
    const modal = await openReviewsModal();
    await userEvent.click(await within(modal).findByRole('button', { name: 'Write a review' }));
    await userEvent.type(within(modal).getByLabelText('Comment (optional)'), 'Draft');

    fireEvent(
      within(modal).getByLabelText('Images (optional)'),
      new Event('cancel', { bubbles: true }),
    );

    expect(screen.getByRole('dialog', { name: 'Reviews' })).toBeInTheDocument();
    expect(within(modal).getByLabelText('Comment (optional)')).toHaveValue('Draft');
  });

  it('gives focus back to the control that opened the lightbox or the modal', async () => {
    show({ [`GET ${REVIEWS}`]: pageOf({ ...THEIRS, images: MINE.images }) });
    const modal = await openReviewsModal();
    const zoom = await within(modal).findByRole('button', { name: 'Zoom image 1' });
    await userEvent.click(zoom);
    const lightbox = await screen.findByRole('dialog', { name: 'Review image' });
    await userEvent.click(within(lightbox).getByRole('button', { name: 'Close' }));
    expect(zoom).toHaveFocus();

    await userEvent.click(within(modal).getByRole('button', { name: 'Close' }));
    expect(screen.queryByRole('dialog', { name: 'Reviews' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: /View all/ })).toHaveFocus();
  });

  it('does not open the modal again when the summary changes', async () => {
    let total = 11;
    const { queryClient } = show({
      [`GET ${REVIEWS}/summary`]: () => ({
        status: 200,
        body: { average: 4, total, distribution: { '4': total }, canReview: true },
      }),
    });
    const showModal = vi.spyOn(HTMLDialogElement.prototype, 'showModal');
    const modal = await openReviewsModal();
    await within(modal).findByText('11 reviews');

    total = 12;
    await act(() => queryClient.invalidateQueries({ queryKey: ['workflows', 'w1', 'reviews'] }));

    expect(await within(modal).findByText('12 reviews')).toBeInTheDocument();
    expect(showModal).toHaveBeenCalledTimes(1);
  });

  it('closes on a backdrop click only when the press began on the backdrop', async () => {
    show({});
    const modal = await openReviewsModal();
    await userEvent.click(await within(modal).findByRole('button', { name: 'Write a review' }));

    fireEvent.pointerDown(within(modal).getByLabelText('Comment (optional)'));
    fireEvent.click(modal);
    expect(screen.getByRole('dialog', { name: 'Reviews' })).toBeInTheDocument();

    fireEvent.pointerDown(modal);
    fireEvent.click(modal);
    expect(screen.queryByRole('dialog', { name: 'Reviews' })).not.toBeInTheDocument();
  });

  it('marks a review helpful and shows the new count', async () => {
    const { calls } = show({
      [`GET ${REVIEWS}`]: pageOf(THEIRS),
      [`PUT ${REVIEWS}/r1/helpful`]: { status: 200, body: { helpful: true, helpfulCount: 3 } },
    });
    const modal = await openReviewsModal();
    await userEvent.click(await within(modal).findByRole('button', { name: /by Mai is helpful/ }));

    await waitFor(() =>
      expect(within(modal).getByRole('button', { name: /by Mai is helpful/ })).toHaveAttribute(
        'aria-pressed',
        'true',
      ),
    );
    expect(within(modal).getByText('Helpful (3)')).toBeInTheDocument();
    expect(calls.find((call) => call.path.endsWith('/helpful'))?.body).toEqual({ helpful: true });
  });

  it('reports a review and then says it was reported', async () => {
    const { calls } = show({
      [`GET ${REVIEWS}`]: pageOf(THEIRS),
      [`POST ${REVIEWS}/r1/report`]: { status: 200, body: { reported: true } },
    });
    const modal = await openReviewsModal();
    await userEvent.click(
      await within(modal).findByRole('button', { name: 'Report the review by Mai' }),
    );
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
    const modal = await openReviewsModal();
    await within(modal).findByText('Saved me hours');

    expect(within(modal).queryByRole('button', { name: /is helpful/ })).not.toBeInTheDocument();
    expect(within(modal).queryByRole('button', { name: /Report/ })).not.toBeInTheDocument();
  });

  it('lets the owner read reviews but not write one', async () => {
    const { calls, queryClient } = show({}, { owned: true });
    const modal = await openReviewsModal();
    await settled(queryClient);

    expect(within(modal).getByText('No reviews yet')).toBeInTheDocument();
    expect(within(modal).queryByRole('button', { name: 'Write a review' })).not.toBeInTheDocument();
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
    const modal = await openReviewsModal();
    expect(await within(modal).findByText('Loading your review')).toBeInTheDocument();

    answer(NONE);

    expect(await within(modal).findByRole('button', { name: 'Write a review' })).toBeInTheDocument();
    expect(within(modal).queryByText('Loading your review')).not.toBeInTheDocument();
  });

  it('shows nothing on a private workflow', () => {
    const { calls } = show({}, { visibility: 'private', owned: true });

    expect(screen.queryByRole('heading')).not.toBeInTheDocument();
    expect(calls).toHaveLength(0);
  });

  it('emphasizes the write button when emphasizeWrite is set and opens directly into the form', async () => {
    stubApi({
      ...BASE,
      [`GET ${REVIEWS}/summary`]: {
        status: 200,
        body: { average: 4.5, total: 2, distribution: { '5': 1, '4': 1 }, canReview: true },
      },
    });
    renderRoute(
      '/',
      '/',
      <WorkflowReviews
        workflow={{ id: 'w1', visibility: 'public', owned: false } as WorkflowResponse}
        emphasizeWrite
      />,
    );

    const writeBtn = await screen.findByRole('button', { name: 'Write a review' });
    expect(writeBtn).toHaveClass('cortex-btn--primary');

    await userEvent.click(writeBtn);
    const modal = await screen.findByRole('dialog', { name: 'Reviews' });
    expect(await within(modal).findByRole('form', { name: 'Write a review' })).toBeInTheDocument();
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
