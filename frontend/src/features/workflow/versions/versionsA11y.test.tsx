import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { ruleOf } from '../../../test/cssRules';
import { renderRoute, stubApi } from '../../../test/fakeApi';
import { stubModalDialog } from '../../../test/modalDialog';
import { version, VERSIONS, workflow } from './versionsFixtures';
import { VersionsPanel } from './VersionsPanel';

// vitest runs from the app directory
const css = readFileSync(
  resolve(process.cwd(), 'src/features/workflow/versions/versions.css'),
  'utf8',
);

const LIST = {
  status: 200,
  body: {
    items: [version(3, { source: 'hotfix' }), version(2, { published: true }), version(1)],
    nextBeforeVersion: null,
  },
};

async function openPanel(owned: boolean) {
  renderRoute('/', '/', <VersionsPanel workflow={workflow(owned)} productVideo={false} />);
  const user = userEvent.setup();
  await user.click(screen.getByRole('button', { name: 'Versions' }));
  await screen.findByRole('heading', { name: 'Version 3' });
  return user;
}

describe('versions accessibility and layout', () => {
  let restore: () => void;
  beforeEach(() => {
    restore = stubModalDialog();
  });
  afterEach(() => {
    restore();
  });

  it.each([
    ['owner', true],
    ['non-owner', false],
  ])('gives every control of the %s panel an accessible name', async (_label, owned) => {
    stubApi({
      [`GET ${VERSIONS}`]: LIST,
      'GET /api/v1/workflows/w1/pin': { status: 200, body: { pinnedVersion: 2 } },
    });
    await openPanel(owned);

    const buttons = screen.getAllByRole('button');
    expect(buttons.length).toBeGreaterThan(4);
    for (const button of buttons) expect(button).toHaveAccessibleName();
  });

  it('makes the diff table container focusable, named, with scoped headers', async () => {
    stubApi({
      [`GET ${VERSIONS}`]: LIST,
      'GET /api/v1/workflows/w1/diff': {
        status: 200,
        body: {
          source: { ref: '2', version: 2 },
          target: { ref: '3', version: 3 },
          skeleton: false,
          name: { changed: false },
          steps: [
            { stepId: 's1', status: 'added', name: 'Summarise', type: 'llm', changedFields: [] },
          ],
        },
      },
    });
    const user = await openPanel(true);
    await user.click(screen.getByRole('button', { name: 'Compare versions' }));
    const dialog = await screen.findByRole('dialog', { name: 'Compare versions' });
    await user.selectOptions(within(dialog).getByLabelText('From'), '2');
    await user.selectOptions(within(dialog).getByLabelText('To'), '3');
    await user.click(within(dialog).getByRole('button', { name: 'Show differences' }));

    const region = await within(dialog).findByRole('region', {
      name: 'Step differences between the two versions',
    });
    expect(region).toHaveAttribute('tabindex', '0');
    const headers = within(region).getAllByRole('columnheader');
    expect(headers.length).toBeGreaterThan(0);
    for (const header of headers) expect(header).toHaveAttribute('scope', 'col');
    expect(within(region).getByRole('rowheader')).toHaveAttribute('scope', 'row');
  });

  it('sizes the panel buttons, Load more and dialog buttons to the minimum touch target', () => {
    for (const selector of [
      '.wf-versions__btn',
      '.wf-versions__more',
      '.wf-versions__dialog .wf-versions__btn',
      '.wf-versions__toggle',
      '.wf-versions__select',
    ]) {
      const rule = ruleOf(css, selector);

      expect(rule, selector).toContain('min-height: var(--target-min);');
    }
    for (const selector of ['.wf-versions__btn', '.wf-versions__more']) {
      expect(ruleOf(css, selector), selector).toContain('min-width: var(--target-min);');
    }
  });

  it('lets the diff table container scroll sideways and the action rows wrap', () => {
    expect(ruleOf(css, '.wf-versions__scroll')).toContain('overflow-x: auto;');
    for (const selector of ['.wf-versions__actions', '.wf-versions__form', '.wf-versions__head']) {
      expect(ruleOf(css, selector), selector).toContain('flex-wrap: wrap;');
    }
  });
});
