import type { WorkflowResponse } from '@flow-cortex/api-client';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { cleanup, render as renderUi, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import type { ReactElement } from 'react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import i18n from '../../lib/i18n';
import { stubApi, type FakeReply } from '../../test/fakeApi';
import { WorkflowCard } from './WorkflowCard';

/** The card holds the save toggle, which needs a query client. */
function render(ui: ReactElement) {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  return renderUi(<QueryClientProvider client={queryClient}>{ui}</QueryClientProvider>);
}

const AD_VIDEO: WorkflowResponse = {
  id: 'wf-pv',
  name: 'Ad Video',
  visibility: 'public',
  available: true,
  allowFork: false,
  generateInsight: false,
  forkCount: 0,
  bookmarked: false,
  owned: false,
  startInput: 'text',
  inputFields: [],
  steps: [
    { id: 's1', stepOrder: 1, name: 'script', type: 'script', mode: 'inline' },
    { id: 's2', stepOrder: 2, name: 'approval', type: 'APPROVAL_CHECKPOINT', mode: 'inline' },
    { id: 's3', stepOrder: 3, type: 'render', mode: 'remote' },
  ],
};

describe('WorkflowCard in English', () => {
  it('says "step" for one step and "steps" for several', () => {
    const single = { ...AD_VIDEO, steps: (AD_VIDEO.steps ?? []).slice(0, 1) };
    const { unmount } = render(
      <MemoryRouter>
        <WorkflowCard workflow={single} />
      </MemoryRouter>,
    );
    expect(screen.getByText('1 step')).toBeInTheDocument();
    unmount();

    render(
      <MemoryRouter>
        <WorkflowCard workflow={AD_VIDEO} />
      </MemoryRouter>,
    );
    expect(screen.getByText('3 steps')).toBeInTheDocument();
  });
});

describe('WorkflowCard in Vietnamese', () => {
  beforeEach(async () => {
    await i18n.changeLanguage('vi');
  });
  afterEach(async () => {
    // Unmount first: switching the language back would re-render the mounted card outside act.
    cleanup();
    await i18n.changeLanguage('en');
  });

  it('renders the status, description, ETA, step count and fallback step name from vi keys', () => {
    render(
      <MemoryRouter>
        <WorkflowCard workflow={AD_VIDEO} />
      </MemoryRouter>,
    );

    expect(screen.getByRole('link', { name: 'Mở Ad Video' })).toHaveAttribute(
      'href',
      '/workflows/wf-pv',
    );
    expect(screen.getByText('Được chia sẻ với mọi thành viên')).toBeInTheDocument();
    expect(screen.getByText('Cần duyệt')).toBeInTheDocument();
    expect(
      screen.getByText('Tạo video quảng cáo trọn gói: kịch bản, giọng đọc và bản kết xuất cuối.'),
    ).toBeInTheDocument();
    expect(screen.getByText('~3 phút')).toBeInTheDocument();
    expect(screen.getByText('3 bước')).toBeInTheDocument();
    expect(screen.getByText('Bước 3')).toBeInTheDocument();
    expect(screen.getByText('Khởi chạy')).toBeInTheDocument();
  });
});

describe('WorkflowCard anatomy', () => {
  function follows(a: Node, b: Node) {
    return Boolean(a.compareDocumentPosition(b) & Node.DOCUMENT_POSITION_FOLLOWING);
  }

  it('puts the media tile first, then title, description and chips', () => {
    const { container } = render(
      <MemoryRouter>
        <WorkflowCard workflow={AD_VIDEO} />
      </MemoryRouter>,
    );

    const link = screen.getByRole('link', { name: 'Open Ad Video' });
    const media = link.firstElementChild;
    expect(media).toHaveClass('workflow-card__media');
    expect(media).toContainElement(screen.getByText('script'));
    const title = screen.getByRole('heading', { name: 'Ad Video' });
    const description = screen.getByText(/Generate an ad video end-to-end/);
    const chips = container.querySelector('.workflow-card__chips');
    expect(chips).not.toBeNull();
    expect(follows(media as Node, title)).toBe(true);
    expect(follows(title, description)).toBe(true);
    expect(follows(description, chips as Node)).toBe(true);
    expect(chips).toHaveTextContent('3 steps');
  });

  it('opens the workflow page when the card is chosen', async () => {
    const user = userEvent.setup();
    render(
      <MemoryRouter initialEntries={['/']}>
        <Routes>
          <Route path="/" element={<WorkflowCard workflow={AD_VIDEO} />} />
          <Route path="/workflows/:id" element={<p>Detail wf-pv</p>} />
        </Routes>
      </MemoryRouter>,
    );

    await user.click(screen.getByRole('link', { name: 'Open Ad Video' }));

    expect(screen.getByText('Detail wf-pv')).toBeInTheDocument();
  });
});

describe('WorkflowCard save toggle', () => {
  const PUT = 'PUT /api/v1/workflows/wf-pv/bookmark';

  function renderCard(workflow: WorkflowResponse) {
    return render(
      <MemoryRouter initialEntries={['/']}>
        <Routes>
          <Route path="/" element={<WorkflowCard workflow={workflow} />} />
          <Route path="/workflows/:id" element={<p>Detail wf-pv</p>} />
        </Routes>
      </MemoryRouter>,
    );
  }

  it('shows pressed at once and sends one PUT with the opposite value when saving', async () => {
    const user = userEvent.setup();
    let answer: (reply: FakeReply) => void = () => {};
    const calls = stubApi({ [PUT]: () => new Promise<FakeReply>((resolve) => (answer = resolve)) });
    renderCard(AD_VIDEO);

    const toggle = screen.getByRole('button', { name: 'Save Ad Video' });
    expect(toggle).toHaveAttribute('aria-pressed', 'false');
    await user.click(toggle);

    // Pressed before the answer arrives.
    expect(screen.getByRole('button', { name: 'Remove Ad Video from saved' })).toHaveAttribute(
      'aria-pressed',
      'true',
    );
    await waitFor(() => expect(calls.filter((call) => call.method === 'PUT')).toHaveLength(1));
    expect(calls.find((call) => call.method === 'PUT')?.body).toEqual({ bookmarked: true });
    expect(screen.queryByText('Detail wf-pv')).not.toBeInTheDocument();
    answer({ status: 200, body: { bookmarked: true } });
  });

  it('sends bookmarked false when unsaving a saved workflow', async () => {
    const user = userEvent.setup();
    let answer: (reply: FakeReply) => void = () => {};
    const calls = stubApi({ [PUT]: () => new Promise<FakeReply>((resolve) => (answer = resolve)) });
    renderCard({ ...AD_VIDEO, bookmarked: true });

    await user.click(screen.getByRole('button', { name: 'Remove Ad Video from saved' }));

    expect(screen.getByRole('button', { name: 'Save Ad Video' })).toHaveAttribute('aria-pressed', 'false');
    await waitFor(() => expect(calls.find((call) => call.method === 'PUT')?.body).toEqual({ bookmarked: false }));
    answer({ status: 200, body: { bookmarked: false } });
  });

  it('is busy while the request is pending and ignores a second press', async () => {
    const user = userEvent.setup();
    let answer: (reply: FakeReply) => void = () => {};
    const calls = stubApi({
      [PUT]: () => new Promise<FakeReply>((resolve) => (answer = resolve)),
    });
    renderCard(AD_VIDEO);

    const toggle = screen.getByRole('button', { name: 'Save Ad Video' });
    await user.click(toggle);
    const busy = screen.getByRole('button', { name: 'Remove Ad Video from saved' });
    expect(busy).toHaveAttribute('aria-busy', 'true');
    await user.click(busy);

    expect(calls.filter((call) => call.method === 'PUT')).toHaveLength(1);
    answer({ status: 200, body: { bookmarked: true } });
    await waitFor(() => expect(busy).toHaveAttribute('aria-busy', 'false'));
  });

  it('links a workflow with an evaluate_cv step to its own page like any other', () => {
    renderCard({
      ...AD_VIDEO,
      steps: [{ id: 's1', stepOrder: 1, name: 'cv', type: 'evaluate_cv', mode: 'inline' }],
    });

    expect(screen.getByRole('link', { name: 'Open Ad Video' })).toHaveAttribute('href', '/workflows/wf-pv');
  });

  it('still renders the toggle for a workflow the member owns', () => {
    renderCard({ ...AD_VIDEO, owned: true });

    expect(screen.getByRole('button', { name: 'Save Ad Video' })).toBeInTheDocument();
  });

  it('keeps the toggle outside the link to the workflow', () => {
    renderCard(AD_VIDEO);

    const link = screen.getByRole('link', { name: 'Open Ad Video' });
    const toggle = screen.getByRole('button', { name: 'Save Ad Video' });
    expect(link.contains(toggle)).toBe(false);
    expect(link.closest('article')).toContainElement(toggle);
  });
});
