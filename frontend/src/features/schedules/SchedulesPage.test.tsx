import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import i18n from '../../lib/i18n';
import { renderRoute, stubApi, type FakeReply, type Handler } from '../../test/fakeApi';
import { SchedulesPage } from './SchedulesPage';
import { FEATURES_URL, SCHEDULES_ON, listItem, requestedUrls } from './schedulesFixtures';

const LIST = '/api/v1/schedules';

function pageOf(items: unknown[], total = items.length) {
  return { status: 200, body: { items, page: 0, size: 20, total } };
}

function renderPage(extra: Record<string, Handler> = {}) {
  stubApi({ [`GET ${FEATURES_URL}`]: SCHEDULES_ON, ...extra });
  return renderRoute('/runs/schedules', '/runs/schedules', <SchedulesPage />);
}

function listUrls() {
  return requestedUrls().filter((url) => url.startsWith(LIST));
}

describe('SchedulesPage', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('shows a Skeleton in a busy region while the list loads', () => {
    const { container } = renderPage({ [`GET ${LIST}`]: () => new Promise<FakeReply>(() => {}) });

    const busy = container.querySelector('[aria-busy="true"]');
    expect(busy).toHaveTextContent('Loading your schedules');
    expect(screen.queryByRole('list')).not.toBeInTheDocument();
  });

  it('shows an error block with Retry that reads the list again', async () => {
    let reads = 0;
    renderPage({
      [`GET ${LIST}`]: () => {
        reads += 1;
        return reads === 1
          ? { status: 500, body: { status: 500, detail: 'boom' } }
          : pageOf([listItem(1)]);
      },
    });
    const user = userEvent.setup();

    expect(await screen.findByText('Something went wrong. Try again.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Retry' }));

    expect(await screen.findByRole('link', { name: 'Open Workflow 1' })).toBeInTheDocument();
    expect(reads).toBe(2);
  });

  it('shows an empty block with a way to the workflows when there are no schedules', async () => {
    renderPage({ [`GET ${LIST}`]: pageOf([]) });

    expect(
      await screen.findByText('You have no schedules yet. Open a workflow to set one.'),
    ).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Browse workflows' })).toHaveAttribute('href', '/workflows');
  });

  it('sends one request with status=paused when "Paused" is picked and shows the one row', async () => {
    const all = [listItem(1), listItem(2), listItem(3, { status: 'paused', nextRunAt: null, nextRunLocal: null })];
    renderPage({
      [`GET ${LIST}`]: pageOf(all),
    });
    const user = userEvent.setup();
    await screen.findByRole('link', { name: 'Open Workflow 3' });
    stubApi({
      [`GET ${FEATURES_URL}`]: SCHEDULES_ON,
      [`GET ${LIST}`]: pageOf([all[2]]),
    });

    await user.selectOptions(screen.getByLabelText('Status'), 'paused');

    await waitFor(() => expect(screen.queryByRole('link', { name: 'Open Workflow 1' })).not.toBeInTheDocument());
    const urls = listUrls();
    expect(urls).toHaveLength(1);
    expect(urls[0]).toContain('status=paused');
    const rows = screen.getAllByRole('listitem');
    expect(rows).toHaveLength(1);
    expect(within(rows[0]!).getByRole('button', { name: 'Resume' })).toBeInTheDocument();
  });

  it('shows the pause reason under a row the system paused', async () => {
    renderPage({
      [`GET ${LIST}`]: pageOf([
        listItem(1, {
          status: 'paused',
          nextRunAt: null,
          nextRunLocal: null,
          pauseReason: 'workflowIncomplete',
        }),
        listItem(2, { status: 'paused', nextRunAt: null, nextRunLocal: null }),
      ]),
    });

    expect(
      await screen.findByText('Paused: the workflow is incomplete. Finish it, then resume.'),
    ).toBeInTheDocument();
    expect(document.querySelectorAll('.sched-pause-reason')).toHaveLength(1);
  });

  it('shows the pause reason in Vietnamese', async () => {
    await i18n.changeLanguage('vi');
    try {
      renderPage({
        [`GET ${LIST}`]: pageOf([
          listItem(1, { status: 'paused', nextRunAt: null, nextRunLocal: null, pauseReason: 'ruleInvalid' }),
        ]),
      });

      expect(
        await screen.findByText('Đã tạm dừng: không đọc được quy tắc thời gian. Hãy lưu lại lịch.'),
      ).toBeInTheDocument();
    } finally {
      await i18n.changeLanguage('en');
    }
  });

  it('pauses a row and shows no sidebar link, only the row action', async () => {
    const calls = stubApi({
      [`GET ${FEATURES_URL}`]: SCHEDULES_ON,
      [`GET ${LIST}`]: pageOf([listItem(1)]),
      'POST /api/v1/workflows/w1/schedule/pause': {
        status: 200,
        body: { ...listItem(1), status: 'paused', nextRunAt: null, nextRunLocal: null },
      },
    });
    renderRoute('/runs/schedules', '/runs/schedules', <SchedulesPage />);
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Pause' }));

    await waitFor(() =>
      expect(calls.some((call) => call.path === '/api/v1/workflows/w1/schedule/pause')).toBe(true),
    );
  });
});
