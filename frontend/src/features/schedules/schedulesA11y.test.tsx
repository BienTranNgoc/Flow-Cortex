import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { ruleOf } from '../../test/cssRules';
import { renderRoute, stubApi } from '../../test/fakeApi';
import { workflow } from '../workflow/versions/versionsFixtures';
import { SchedulePanel } from './SchedulePanel';
import {
  FEATURES_URL,
  FIRES_URL,
  SCHEDULES_ON,
  SCHEDULE_URL,
  fire,
  firesPage,
  pausedByTheSystem,
} from './schedulesFixtures';

// vitest runs from the app directory
const css = readFileSync(resolve(process.cwd(), 'src/features/schedules/schedules.css'), 'utf8');

describe('schedules accessibility and layout', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('keeps the fire history in an aria-live="polite" region', async () => {
    stubApi({
      [`GET ${FEATURES_URL}`]: SCHEDULES_ON,
      [`GET ${SCHEDULE_URL}`]: { status: 404, body: { status: 404, detail: 'none' } },
      [`GET ${FIRES_URL}`]: firesPage([fire(1)]),
    });
    renderRoute('/', '/', <SchedulePanel workflow={workflow(true)} productVideo={false} />);

    const link = await screen.findByRole('link', { name: 'Open the run' });

    expect(link.closest('[aria-live]')).toHaveAttribute('aria-live', 'polite');
  });

  it('keeps the pause reason in the summary next to the status, as plain text with no extra tab stop', async () => {
    stubApi({
      [`GET ${FEATURES_URL}`]: SCHEDULES_ON,
      [`GET ${SCHEDULE_URL}`]: { status: 200, body: pausedByTheSystem('textInputOnly') },
      [`GET ${FIRES_URL}`]: firesPage([]),
    });
    renderRoute('/', '/', <SchedulePanel workflow={workflow(true)} productVideo={false} />);

    const reason = await screen.findByText(/Paused: the workflow now starts from an uploaded file/);

    const summary = reason.closest('.sched-summary');
    expect(summary).not.toBeNull();
    expect(summary?.querySelector('.sched-badge--paused')).not.toBeNull();
    expect(reason.tagName).toBe('P');
    expect(reason).not.toHaveAttribute('tabindex');
    expect(reason.querySelector('a, button, input, select, textarea')).toBeNull();
    expect(ruleOf(css, '.sched-pause-reason')).toContain('color: var(--ink-2);');
  });

  it('finds the day, time and time zone selects by their labels', async () => {
    stubApi({
      [`GET ${FEATURES_URL}`]: SCHEDULES_ON,
      [`GET ${SCHEDULE_URL}`]: { status: 404, body: { status: 404, detail: 'none' } },
      [`GET ${FIRES_URL}`]: firesPage([]),
    });
    renderRoute('/', '/', <SchedulePanel workflow={workflow(true)} productVideo={false} />);
    const user = userEvent.setup();

    await user.selectOptions(await screen.findByLabelText('Repeat'), 'weekly');
    expect(screen.getByLabelText('Day of the week').tagName).toBe('SELECT');
    expect(screen.getByLabelText('Time').tagName).toBe('SELECT');
    expect(screen.getByLabelText('Time zone').tagName).toBe('SELECT');

    await user.selectOptions(screen.getByLabelText('Repeat'), 'monthly');
    expect(screen.getByLabelText('Day of the month').tagName).toBe('SELECT');
  });

  it('sizes the buttons, links and selects of the panel to the minimum touch target', () => {
    for (const selector of ['.sched-btn', '.sched-link', '.sched-select']) {
      expect(ruleOf(css, selector), selector).toContain('min-height: var(--target-min);');
    }
    for (const selector of ['.sched-btn', '.sched-link']) {
      expect(ruleOf(css, selector), selector).toContain('min-width: var(--target-min);');
    }
  });

  it('lets the fires list container scroll sideways and the action rows wrap', () => {
    expect(ruleOf(css, '.sched-fires__scroll')).toContain('overflow-x: auto;');
    expect(ruleOf(css, '.sched-page__scroll')).toContain('overflow-x: auto;');
    for (const selector of [
      '.sched-actions',
      '.sched-form__grid',
      '.sched-fires__head',
      '.sched-page__row',
      '.sched-pager',
    ]) {
      expect(ruleOf(css, selector), selector).toContain('flex-wrap: wrap;');
    }
  });
});
