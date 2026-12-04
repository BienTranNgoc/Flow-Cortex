import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { ruleOf } from '../../test/cssRules';
import { renderRoute, stubApi } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { workflow } from '../workflow/versions/versionsFixtures';
import { BatchDetailPage } from './BatchDetailPage';
import { BatchSlot } from './BatchSlot';
import { LIST_URL, ONE_URL, ROWS_URL, batch, pageOf, row } from './batchesFixtures';

// vitest runs from the app directory
const css = readFileSync(resolve(process.cwd(), 'src/features/batches/batches.css'), 'utf8');

describe('batches accessibility and layout', () => {
  let restore: () => void;
  beforeEach(() => {
    restore = stubModalDialog();
  });
  afterEach(() => {
    restore();
    vi.unstubAllGlobals();
  });

  it('gives the counts bar role="progressbar" with its range, value and an accessible name', async () => {
    stubApi({
      [`GET ${ONE_URL}`]: { status: 200, body: batch() },
      [`GET ${ROWS_URL}`]: pageOf([], 0, 0, 50),
      [`GET ${LIST_URL}`]: pageOf([batch()]),
    });
    renderRoute('/runs/batches/:batchId', '/runs/batches/b1', <BatchDetailPage />);

    const bar = await screen.findByRole('progressbar', { name: 'Rows finished' });

    // 10 rows of which 3 completed, 1 failed and 0 cancelled are finished.
    expect(bar).toHaveAttribute('aria-valuemin', '0');
    expect(bar).toHaveAttribute('aria-valuemax', '10');
    expect(bar).toHaveAttribute('aria-valuenow', '4');
  });

  it('binds a visible label to a native file input that the Tab key reaches', async () => {
    stubApi({});
    renderRoute('/', '/', <BatchSlot workflow={workflow(false)} productVideo={false} />);
    const user = userEvent.setup();
    await user.click(screen.getByRole('button', { name: 'Run a batch' }));
    await user.click(await screen.findByRole('tab', { name: 'Upload file' }));

    const input = screen.getByLabelText('Choose a file');
    expect(input.tagName).toBe('INPUT');
    expect(input).toHaveAttribute('type', 'file');
    const label = document.querySelector(`label[for="${input.id}"]`);
    expect(label).toHaveTextContent('Choose a file');

    await user.tab();

    expect(input).toHaveFocus();
  });

  it('sizes the buttons, links, selects, inputs and tabs to the minimum touch target', () => {
    for (const selector of ['.batch-btn', '.batch-link', '.batch-select', '.batch-input', '.batch-tab']) {
      expect(ruleOf(css, selector), selector).toContain('min-height: var(--target-min);');
    }
    for (const selector of ['.batch-btn', '.batch-link', '.batch-tab']) {
      expect(ruleOf(css, selector), selector).toContain('min-width: var(--target-min);');
    }
  });

  it('lets the rows table container scroll sideways, focusable by keyboard and named', async () => {
    expect(ruleOf(css, '.batch-rows__scroll')).toContain('overflow-x: auto;');
    expect(ruleOf(css, '.batch-page__scroll')).toContain('overflow-x: auto;');
    stubApi({
      [`GET ${ONE_URL}`]: { status: 200, body: batch() },
      [`GET ${ROWS_URL}`]: pageOf([row(0)], 1, 0, 50),
      [`GET ${LIST_URL}`]: pageOf([batch()]),
    });
    renderRoute('/runs/batches/:batchId', '/runs/batches/b1', <BatchDetailPage />);

    const container = await screen.findByRole('region', { name: 'Rows of this batch' });

    expect(container).toHaveAttribute('tabindex', '0');
    expect(container).toHaveClass('batch-rows__scroll');
    for (const header of screen.getAllByRole('columnheader')) {
      expect(header).toHaveAttribute('scope', 'col');
    }
  });

  it('wraps the action rows so the page never scrolls sideways', () => {
    for (const selector of [
      '.batch-entry',
      '.batch-actions',
      '.batch-tabs',
      '.batch-page__row',
      '.batch-page__filters',
      '.batch-pager',
      '.batch-detail__head',
      '.batch-counts',
    ]) {
      expect(ruleOf(css, selector), selector).toContain('flex-wrap: wrap;');
    }
  });
});
