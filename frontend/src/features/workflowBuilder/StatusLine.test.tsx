import { screen, waitFor } from '@testing-library/react';
import type { WorkflowResponse, WorkflowVersionDiffResponse } from '@flow-cortex/api-client';
import { renderRoute, settled, stubApi } from '../../test/fakeApi';
import { invalidateWorkflow } from './builderKeys';
import { StatusLine } from './StatusLine';

const DIFF_PATH = '/api/v1/workflows/w1/diff';

type Shown = Pick<WorkflowResponse, 'id' | 'status' | 'visibility' | 'publishedVersionId'>;

const shown = (overrides: Partial<Shown>): Shown => ({
  id: 'w1',
  status: 'published',
  visibility: 'public',
  publishedVersionId: 'v2',
  ...overrides,
});

const diff = (
  steps: WorkflowVersionDiffResponse['steps'],
  nameChanged = false,
): WorkflowVersionDiffResponse => ({
  source: { ref: 'published', version: 2 },
  target: { ref: 'draft', version: null },
  skeleton: false,
  name: { changed: nameChanged },
  steps,
  inputFormChanged: false,
});

const change = (status: 'added' | 'modified' | 'moved', stepId = 's1') => ({
  stepId,
  status,
  type: 'echo',
  changedFields: [],
});

const show = (workflow: Shown) => renderRoute('/', '/', <StatusLine workflow={workflow} />);

describe('status line', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('says a draft is not run by members, whatever its visibility', () => {
    const calls = stubApi({});
    show(shown({ status: 'draft', visibility: 'public', publishedVersionId: null }));

    expect(screen.getByText('Draft: members cannot run it')).toBeInTheDocument();
    expect(calls).toHaveLength(0);
  });

  it('says a private published workflow is run by its owner only, with no version warning', () => {
    const calls = stubApi({});
    show(shown({ visibility: 'private' }));

    expect(screen.getByText('Published, private: only you can run it')).toBeInTheDocument();
    expect(screen.queryByText(/Members run/)).not.toBeInTheDocument();
    expect(calls).toHaveLength(0);
  });

  it('says the draft matches the version members run', async () => {
    stubApi({ [`GET ${DIFF_PATH}`]: { status: 200, body: diff([]) } });
    show(shown({}));

    expect(
      await screen.findByText('Members run version 2, same as your draft'),
    ).toBeInTheDocument();
  });

  it('counts the changed steps plus a new name', async () => {
    stubApi({
      [`GET ${DIFF_PATH}`]: {
        status: 200,
        body: diff([change('modified'), change('added', 's2')], true),
      },
    });
    show(shown({}));

    expect(
      await screen.findByText('Members run version 2. Your draft has 3 changes they do not see'),
    ).toBeInTheDocument();
  });

  it('reads one change in the singular and counts a moved step', async () => {
    stubApi({ [`GET ${DIFF_PATH}`]: { status: 200, body: diff([change('moved')]) } });
    show(shown({}));

    expect(
      await screen.findByText('Members run version 2. Your draft has 1 change they do not see'),
    ).toBeInTheDocument();
  });

  it('warns that members run the live draft when no version is published', () => {
    const calls = stubApi({});
    show(shown({ publishedVersionId: null }));

    expect(
      screen.getByText('Members run your live draft. Save a version to fix this.'),
    ).toBeInTheDocument();
    expect(calls).toHaveLength(0);
  });

  it('shows "No saved version yet" when the compare answers 404', async () => {
    stubApi({});
    show(shown({}));

    expect(await screen.findByText('No saved version yet')).toBeInTheDocument();
  });

  it('compares once per write and never polls', async () => {
    const calls = stubApi({ [`GET ${DIFF_PATH}`]: { status: 200, body: diff([]) } });
    const { queryClient } = show(shown({}));
    await screen.findByText(/Members run version 2/);
    const diffCalls = () => calls.filter((call) => call.path === DIFF_PATH).length;
    expect(diffCalls()).toBe(1);

    for (let write = 1; write <= 3; write += 1) {
      await invalidateWorkflow(queryClient, 'w1');
      await settled(queryClient);
      await waitFor(() => expect(diffCalls()).toBe(1 + write));
    }
    expect(diffCalls()).toBe(4);
  });
});
