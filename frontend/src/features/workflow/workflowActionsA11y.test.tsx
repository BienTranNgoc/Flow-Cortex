import type { WorkflowResponse } from '@flow-cortex/api-client';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, cleanup, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { MemoryRouter } from 'react-router-dom';
import i18n from '../../lib/i18n';
import { ruleOf } from '../../test/cssRules';
import { stubApi } from '../../test/fakeApi';
import { BookmarkButton } from './BookmarkButton';
import { ForkButton } from './ForkButton';

// vitest runs from the app directory
const css = (file: string) => readFileSync(resolve(process.cwd(), file), 'utf8');
const actionsCss = css('src/features/workflow/workflowActions.css');
const listCss = css('src/features/workflow/WorkflowsListPage.css');

function withProviders(ui: React.ReactElement) {
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  return (
    <QueryClientProvider client={queryClient}>
      <MemoryRouter>{ui}</MemoryRouter>
    </QueryClientProvider>
  );
}

describe('workflow actions accessibility and layout', () => {
  afterEach(async () => {
    // Unmount first: switching the language would re-render a still-mounted button outside act.
    cleanup();
    await i18n.changeLanguage('en');
  });

  it('names the save toggle in English, then in Vietnamese after the language switch', async () => {
    render(withProviders(<BookmarkButton workflowId="w1" name="Echo" bookmarked={false} />));
    expect(screen.getByRole('button', { name: 'Save Echo' })).toBeInTheDocument();

    await act(() => i18n.changeLanguage('vi'));

    expect(screen.getByRole('button', { name: 'Lưu Echo' })).toBeInTheDocument();
  });

  it('puts the fork failure in an element with role alert', async () => {
    const user = userEvent.setup();
    stubApi({ 'POST /api/v1/workflows/w1/fork': { status: 500, body: { status: 500 } } });
    const workflow: WorkflowResponse = {
      id: 'w1',
      name: 'Shared',
      visibility: 'public',
      available: true,
      allowFork: true,
      forkCount: 0,
      generateInsight: false,
      bookmarked: false,
      owned: false,
      startInput: 'text',
      inputFields: [],
      steps: [],
    };
    render(withProviders(<ForkButton workflow={workflow} adVideo={false} />));

    await user.click(screen.getByRole('button', { name: 'Fork' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('Could not copy this workflow.');
  });

  it.each([
    ['the save toggle', actionsCss, '.wf-bookmark__btn'],
    ['the fork button', actionsCss, '.wf-fork__btn'],
    ['the Saved only toggle', listCss, '.wf-list__saved-btn'],
  ])('sizes %s to the minimum touch target', (_name, text, selector) => {
    const rule = ruleOf(text, selector);

    expect(rule).toContain('min-height: var(--target-min);');
    expect(rule).toContain('min-width: var(--target-min);');
  });

  it('lets the list table container scroll sideways', () => {
    expect(ruleOf(listCss, '.wf-list__table-wrap')).toContain('overflow-x: auto;');
  });

  it('lets the list toolbar wrap', () => {
    expect(ruleOf(listCss, '.wf-list__toolbar')).toContain('flex-wrap: wrap;');
  });
});
