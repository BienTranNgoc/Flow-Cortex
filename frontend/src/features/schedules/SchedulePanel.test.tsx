import type { ScheduleResponse } from '@flow-cortex/api-client';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import { renderRoute, settled, stubApi, type Handler } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { workflow } from '../workflow/versions/versionsFixtures';
import { SchedulePanel } from './SchedulePanel';
import {
  FEATURES_URL,
  FIRES_URL,
  SCHEDULES_ON,
  SCHEDULE_URL,
  fire,
  firesPage,
  paused,
  pausedByTheSystem,
  requestedUrls,
  schedule,
} from './schedulesFixtures';

const NO_SCHEDULE = { status: 404, body: { status: 404, detail: 'No schedule found' } };

function routes(extra: Record<string, Handler> = {}): Record<string, Handler> {
  return {
    [`GET ${FEATURES_URL}`]: SCHEDULES_ON,
    [`GET ${SCHEDULE_URL}`]: NO_SCHEDULE,
    [`GET ${FIRES_URL}`]: firesPage([]),
    ...extra,
  };
}

function renderPanel(overrides = {}, adVideo = false) {
  return renderRoute(
    '/',
    '/',
    <SchedulePanel workflow={workflow(true, overrides)} adVideo={adVideo} />,
    <Route path="/workflows/:id/runs/:runId" element={<p>run page</p>} />,
  );
}

const TITLE = 'Run on a schedule';

describe('SchedulePanel', () => {
  let restore: () => void;
  beforeEach(() => {
    restore = stubModalDialog();
  });
  afterEach(() => {
    restore();
    vi.unstubAllGlobals();
  });

  it('asks for the answers of an input form, starting from the saved ones, and shows a refused one at its field', async () => {
    const calls = stubApi(
      routes({
        [`GET ${SCHEDULE_URL}`]: {
          status: 200,
          body: schedule({ values: { topic: 'Tea' } }),
        },
        [`PUT ${SCHEDULE_URL}`]: {
          status: 422,
          body: {
            status: 422,
            code: 'INPUT_FORM_INVALID',
            detail: 'Some answers are not valid.',
            errors: { 'values.length': 'Enter a number.' },
          },
        },
      }),
    );
    renderPanel({
      inputFields: [
        { key: 'topic', label: 'Topic', type: 'short_text', required: true },
        { key: 'length', label: 'Length', type: 'number', required: false },
      ],
    });
    const user = userEvent.setup();
    expect(await screen.findByLabelText('Topic')).toHaveValue('Tea');
    expect(screen.queryByLabelText('Input for each run (optional)')).not.toBeInTheDocument();

    await user.type(screen.getByLabelText(/^Length/), 'many');
    await user.click(screen.getByRole('button', { name: 'Save schedule' }));

    expect(await screen.findByText('Enter a number.')).toBeInTheDocument();
    const sent = calls.find((call) => call.method === 'PUT')?.body;
    expect(sent).toMatchObject({ values: { topic: 'Tea', length: 'many' } });
    expect(sent).not.toHaveProperty('input');
  });

  it('shows only for a text workflow with the flag on, never for another start input, Ad Video or the flag off', async () => {
    stubApi(routes());
    const text = renderPanel();
    expect(await screen.findByRole('heading', { name: TITLE })).toBeInTheDocument();
    text.unmount();

    for (const startInput of ['link', 'image', 'upload'] as const) {
      stubApi(routes());
      const other = renderPanel({ startInput });
      await settled(other.queryClient);
      expect(screen.queryByRole('heading', { name: TITLE })).not.toBeInTheDocument();
      other.unmount();
    }

    stubApi(routes());
    const adVideo = renderPanel({}, true);
    await settled(adVideo.queryClient);
    expect(screen.queryByRole('heading', { name: TITLE })).not.toBeInTheDocument();
    adVideo.unmount();

    stubApi(routes({ [`GET ${FEATURES_URL}`]: { status: 200, body: { schedules: false } } }));
    const off = renderPanel();
    await settled(off.queryClient);
    expect(screen.queryByRole('heading', { name: TITLE })).not.toBeInTheDocument();
    expect(requestedUrls().some((url) => url.includes('/schedule'))).toBe(false);
  });

  it('shows the empty form, with no alert, when the member has no schedule', async () => {
    stubApi(routes());
    renderPanel();

    expect(await screen.findByText('No schedule yet.')).toBeInTheDocument();
    expect(screen.getByLabelText('Repeat')).toHaveValue('daily');
    expect(screen.getByLabelText('Time zone')).toHaveValue('Asia/Ho_Chi_Minh');
    expect(screen.queryByLabelText('Day of the week')).not.toBeInTheDocument();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('saves a weekly schedule with dayOfWeek and no dayOfMonth', async () => {
    const calls = stubApi(
      routes({ [`PUT ${SCHEDULE_URL}`]: { status: 200, body: schedule({ frequency: 'weekly', dayOfWeek: 'monday', time: '08:15' }) } }),
    );
    renderPanel();
    const user = userEvent.setup();

    await user.selectOptions(await screen.findByLabelText('Repeat'), 'weekly');
    await user.selectOptions(screen.getByLabelText('Day of the week'), 'monday');
    await user.selectOptions(screen.getByLabelText('Time'), '08:15');
    await user.click(screen.getByRole('button', { name: 'Save schedule' }));

    await waitFor(() => expect(calls.some((call) => call.method === 'PUT')).toBe(true));
    const body = calls.find((call) => call.method === 'PUT')?.body as Record<string, unknown>;
    expect(body).toMatchObject({ frequency: 'weekly', dayOfWeek: 'monday', time: '08:15' });
    expect(body).not.toHaveProperty('dayOfMonth');
    expect(await screen.findByText('Weekly on Monday at 08:15')).toBeInTheDocument();
  });

  it('sends no request when the input is 10001 characters and shows the counter error', async () => {
    const calls = stubApi(routes());
    renderPanel();
    const user = userEvent.setup();

    const input = await screen.findByLabelText('Input for each run (optional)');
    await user.click(input);
    await user.paste('x'.repeat(10_001));
    await user.click(screen.getByRole('button', { name: 'Save schedule' }));

    expect(screen.getByText('At most 10000 characters.')).toBeInTheDocument();
    expect(screen.getByText('10001 of 10000 characters')).toBeInTheDocument();
    expect(calls.some((call) => call.method === 'PUT')).toBe(false);
  });

  it('pauses, showing Paused and Resume, then resumes', async () => {
    let status = 'active';
    stubApi(
      routes({
        [`GET ${SCHEDULE_URL}`]: () => ({ status: 200, body: status === 'active' ? schedule() : paused() }),
        [`POST ${SCHEDULE_URL}/pause`]: () => {
          status = 'paused';
          return { status: 200, body: paused() };
        },
        [`POST ${SCHEDULE_URL}/resume`]: () => {
          status = 'active';
          return { status: 200, body: schedule() };
        },
      }),
    );
    renderPanel();
    const user = userEvent.setup();

    expect(await screen.findByText('Next run: 2026-11-17 08:00 (Asia/Ho_Chi_Minh)')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Pause' }));
    expect(await screen.findByRole('button', { name: 'Resume' })).toBeInTheDocument();
    expect(screen.getByText('Paused')).toBeInTheDocument();
    expect(screen.getByText('No next run while paused.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Pause' })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Resume' }));
    expect(await screen.findByRole('button', { name: 'Pause' })).toBeInTheDocument();
  });

  it('shows the reason line for a schedule the system paused', async () => {
    stubApi(routes({ [`GET ${SCHEDULE_URL}`]: { status: 200, body: pausedByTheSystem('textInputOnly') } }));
    renderPanel();

    expect(
      await screen.findByText('Paused: the workflow now starts from an uploaded file, which a schedule cannot give.'),
    ).toBeInTheDocument();
    expect(screen.getByText('No next run while paused.')).toBeInTheDocument();
  });

  it('shows no reason line for a member pause', async () => {
    stubApi(routes({ [`GET ${SCHEDULE_URL}`]: { status: 200, body: paused() } }));
    renderPanel();

    expect(await screen.findByText('No next run while paused.')).toBeInTheDocument();
    expect(document.querySelector('.sched-pause-reason')).toBeNull();
  });

  it('shows the generic line for a reason it does not know', async () => {
    stubApi(
      routes({
        [`GET ${SCHEDULE_URL}`]: {
          status: 200,
          body: pausedByTheSystem('somethingNew' as unknown as ScheduleResponse['pauseReason']),
        },
      }),
    );
    renderPanel();

    expect(await screen.findByText('This schedule was paused by the system.')).toBeInTheDocument();
  });

  it('disables Pause with aria-busy while the request is pending and renders no Resume', async () => {
    stubApi(
      routes({
        [`GET ${SCHEDULE_URL}`]: { status: 200, body: schedule() },
        [`POST ${SCHEDULE_URL}/pause`]: () => new Promise(() => {}),
      }),
    );
    renderPanel();
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Pause' }));

    const pause = screen.getByRole('button', { name: 'Pause' });
    expect(pause).toBeDisabled();
    expect(pause).toHaveAttribute('aria-busy', 'true');
    expect(screen.queryByRole('button', { name: 'Resume' })).not.toBeInTheDocument();
  });

  it('runs now and opens the run page of the answer', async () => {
    stubApi(
      routes({
        [`GET ${SCHEDULE_URL}`]: { status: 200, body: schedule() },
        [`POST ${SCHEDULE_URL}/run-now`]: { status: 201, body: { id: 'r9', workflowId: 'w1' } },
      }),
    );
    renderPanel();
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Run now' }));

    expect(await screen.findByText('run page')).toBeInTheDocument();
  });

  it('returns focus to Delete when the confirmation closes by Cancel, Escape or confirm', async () => {
    stubApi(
      routes({
        [`GET ${SCHEDULE_URL}`]: { status: 200, body: schedule() },
        [`DELETE ${SCHEDULE_URL}`]: { status: 204 },
      }),
    );
    renderPanel();
    const user = userEvent.setup();
    const remove = await screen.findByRole('button', { name: 'Delete' });

    await user.click(remove);
    let dialog = await screen.findByRole('dialog', { name: 'Delete this schedule?' });
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    await waitFor(() => expect(remove).toHaveFocus());

    await user.click(remove);
    await screen.findByRole('dialog', { name: 'Delete this schedule?' });
    await user.keyboard('{Escape}');
    await waitFor(() => expect(remove).toHaveFocus());

    await user.click(remove);
    dialog = await screen.findByRole('dialog', { name: 'Delete this schedule?' });
    await user.click(within(dialog).getByRole('button', { name: 'Delete schedule' }));
    expect(await screen.findByText('No schedule yet.')).toBeInTheDocument();
  });

  it('empties the form after Delete answers 204 and keeps the earlier fires listed', async () => {
    let deleted = false;
    stubApi(
      routes({
        [`GET ${SCHEDULE_URL}`]: () => (deleted ? NO_SCHEDULE : { status: 200, body: schedule() }),
        [`DELETE ${SCHEDULE_URL}`]: () => {
          deleted = true;
          return { status: 204 };
        },
        [`GET ${FIRES_URL}`]: firesPage([fire(1), fire(2)]),
      }),
    );
    renderPanel();
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Delete' }));
    const dialog = await screen.findByRole('dialog', { name: 'Delete this schedule?' });
    await user.click(within(dialog).getByRole('button', { name: 'Delete schedule' }));

    expect(await screen.findByText('No schedule yet.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Pause' })).not.toBeInTheDocument();
    expect(screen.getAllByRole('link', { name: 'Open the run' })).toHaveLength(2);
  });
});
