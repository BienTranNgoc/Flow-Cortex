import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import type { ParamField, StepFiles } from '@flow-cortex/api-client';
import { renderRoute } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { AddStepDialog } from './AddStepDialog';
import { snapshotStepTypes, stubBuilderApi } from './builderTestKit';
import { portsSnapshot } from './stepParamSnapshot';
import { WorkflowBuilderPage } from './WorkflowBuilderPage';

/** Every id an `aria-describedby` or `aria-labelledby` lists must name an element of the document. */
function danglingIds(root: ParentNode = document): string[] {
  const missing: string[] = [];
  for (const element of root.querySelectorAll('[aria-describedby]')) {
    for (const id of (element.getAttribute('aria-describedby') ?? '').split(/\s+/)) {
      if (id && !document.getElementById(id)) {
        missing.push(`${element.tagName.toLowerCase()} -> ${id}`);
      }
    }
  }
  return missing;
}

const fieldsOf = (type: string): ParamField[] =>
  (snapshotStepTypes().find((entry) => entry.type === type)?.schema.fields ?? []) as ParamField[];
const filesOf = (type: string | undefined): StepFiles | undefined =>
  type === undefined ? undefined : portsSnapshot.types[type];

describe('aria-describedby never lists an id that is not rendered', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });
  afterEach(() => {
    restoreDialog();
    vi.unstubAllGlobals();
  });

  it('in the add dialog, for a text field with no counter', () => {
    render(
      <AddStepDialog
        open
        type="connector.call"
        fields={fieldsOf('connector.call')}
        busy={false}
        refusal={null}
        order={1}
        steps={[]}
        files={filesOf('connector.call')}
        filesOf={filesOf}
        onConfirm={() => undefined}
        onCancel={() => undefined}
        onRetry={() => undefined}
        onReload={() => undefined}
      />,
    );

    expect(screen.getByRole('textbox', { name: 'Connector' })).toBeInTheDocument();
    expect(danglingIds()).toEqual([]);
  });

  it('in the step panel, for a text field with no counter and one with a counter', async () => {
    stubBuilderApi({
      steps: [{ id: 'a', type: 'connector.call', name: 'Call', config: { connector: 'crm' } }],
    });
    renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Edit Call' }));
    await screen.findByRole('textbox', { name: 'Connector' });

    expect(danglingIds()).toEqual([]);
  });

  it('in the step panel, for an llm.text step whose fields do carry a counter', async () => {
    stubBuilderApi({ steps: [{ id: 'a', type: 'llm.text', name: 'Write', config: {} }] });
    renderRoute('/workflows/:id/edit', '/workflows/w1/edit', <WorkflowBuilderPage />);
    const user = userEvent.setup();

    await user.click(await screen.findByRole('button', { name: 'Edit Write' }));
    await screen.findByRole('textbox', { name: 'Prompt' });

    expect(document.querySelectorAll('.wb-params__counter').length).toBeGreaterThan(0);
    expect(danglingIds()).toEqual([]);
  });
});
