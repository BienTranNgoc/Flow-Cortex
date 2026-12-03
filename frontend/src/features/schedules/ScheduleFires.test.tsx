import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type FakeReply, type Handler } from '../../test/fakeApi';
import { workflow } from '../workflow/versions/versionsFixtures';
import { SchedulePanel } from './SchedulePanel';
import { ScheduleFires } from './ScheduleFires';
import {
  FEATURES_URL,
  FIRES_URL,
  SCHEDULES_ON,
  SCHEDULE_URL,
  fire,
  firesPage,
  schedule,
} from './schedulesFixtures';

function routes(extra: Record<string, Handler> = {}): Record<string, Handler> {
  return {
    [`GET ${FEATURES_URL}`]: SCHEDULES_ON,
    [`GET ${SCHEDULE_URL}`]: { status: 200, body: schedule() },
    [`GET ${FIRES_URL}`]: firesPage([]),
    ...extra,
  };
}

function count(path: string): number {
  return vi.mocked(fetch).mock.calls.filter((call) => String(call[0]).split('?')[0] === path).length;
}

describe('ScheduleFires', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('shows a Skeleton in a busy region with the loading label while the first page loads', () => {
    stubApi(routes({ [`GET ${FIRES_URL}`]: () => new Promise<FakeReply>(() => {}) }));
    const { container } = renderRoute('/', '/', <ScheduleFires workflowId="w1" />);

    const busy = container.querySelector('[aria-busy="true"]');
    expect(busy).not.toBeNull();
    expect(busy).toHaveTextContent('Loading the fire history');
    expect(busy?.querySelector('.skeleton')).not.toBeNull();
  });

  it('shows an error block with Retry when the fires answer 500, keeps the summary, and Retry sends only the fires request', async () => {
    let reads = 0;
    stubApi(
      routes({
        [`GET ${FIRES_URL}`]: () => {
          reads += 1;
          return reads === 1
            ? { status: 500, body: { status: 500, detail: 'boom' } }
            : firesPage([fire(1)]);
        },
      }),
    );
    renderRoute('/', '/', <SchedulePanel workflow={workflow(true)} productVideo={false} />);
    const user = userEvent.setup();

    expect(await screen.findByText('Something went wrong. Try again.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Pause' })).toBeInTheDocument();
    const scheduleReads = count(SCHEDULE_URL);

    await user.click(screen.getByRole('button', { name: 'Retry' }));

    expect(await screen.findByRole('link', { name: 'Open the run' })).toBeInTheDocument();
    expect(count(FIRES_URL)).toBe(2);
    expect(count(SCHEDULE_URL)).toBe(scheduleReads);
  });

  it('shows an empty block when there are no fires and the failed fire message without a run link', async () => {
    stubApi(routes());
    const empty = renderRoute('/', '/', <ScheduleFires workflowId="w1" />);
    expect(await screen.findByText('No fires yet.')).toBeInTheDocument();
    empty.unmount();

    stubApi(
      routes({
        [`GET ${FIRES_URL}`]: firesPage([
          fire(1, { status: 'failed', runId: null, errorMessage: 'The workflow is not ready.' }),
        ]),
      }),
    );
    renderRoute('/', '/', <ScheduleFires workflowId="w1" />);

    expect(await screen.findByText('The workflow is not ready.')).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Open the run' })).not.toBeInTheDocument();
  });
});
