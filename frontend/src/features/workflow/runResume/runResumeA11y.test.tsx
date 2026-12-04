import { setToken, type RunStepResponse } from '@flow-cortex/api-client';
import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { ruleOf } from '../../../test/cssRules';
import { renderRoute, stubApi } from '../../../test/fakeApi';
import { RetryRunControl } from '../RetryRunControl';
import { StepFailureActions } from '../StepFailureActions';

// vitest runs from the app directory
const css = readFileSync(
  resolve(process.cwd(), 'src/features/workflow/runResume/runResume.css'),
  'utf8',
);

const FAILED: RunStepResponse = {
  id: 's1',
  stepOrder: 1,
  type: 'echo',
  mode: 'inline',
  status: 'error',
  attempt: 1,
  deliveryCount: 0,
  outputs: [],
  children: [],
  editable: false,
  editableFields: [],
  editRevision: 1,
  failure: { category: 'timeout', source: 'system', retryable: true, recovery: 'retry' },
};

describe('run resume accessibility and layout', () => {
  beforeEach(() => setToken('t', true));
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('names Retry, Reset and Retry run, and marks them aria-busy while their request is pending', async () => {
    stubApi({ 'POST /api/v1/runs/r1/steps/s1/retry': () => new Promise(() => undefined) });
    const { unmount } = renderRoute(
      '/',
      '/',
      <StepFailureActions
        runId="r1"
        step={FAILED}
        steps={[FAILED]}
        runStatus="error"
        workflowId="w1"
        isProductVideo={false}
      />,
    );
    const user = userEvent.setup();

    expect(screen.getByRole('group', { name: 'Actions for this step' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Retry' }));
    expect(await screen.findByRole('button', { name: 'Reset' })).toHaveAttribute(
      'aria-busy',
      'true',
    );
    unmount();

    stubApi({ 'POST /api/v1/runs/r1/retry': () => new Promise(() => undefined) });
    renderRoute('/', '/', <RetryRunControl runId="r1" workflowId="w1" steps={[FAILED]} />);
    await user.click(screen.getByRole('button', { name: 'Retry run' }));
    expect(await screen.findByRole('button', { name: 'Retry run' })).toHaveAttribute(
      'aria-busy',
      'true',
    );
  });

  it('gives the action buttons and links the touch target size', () => {
    expect(ruleOf(css, '.run-resume-btn')).toContain('min-height: var(--target-min)');
    expect(ruleOf(css, '.run-resume-btn')).toContain('min-width: var(--target-min)');
    expect(ruleOf(css, '.run-retry-select')).toContain('min-height: var(--target-min)');
    expect(ruleOf(css, '.run-resume-link')).toContain('min-height: var(--target-min)');
  });

  it('lets the action rows wrap', () => {
    expect(ruleOf(css, '.run-resume-actions')).toContain('flex-wrap: wrap');
    expect(ruleOf(css, '.run-retry')).toContain('flex-wrap: wrap');
  });
});
