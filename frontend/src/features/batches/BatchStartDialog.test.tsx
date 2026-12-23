import { fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
import { stubModalDialog } from '../../test/modalDialog';
import { workflow } from '../workflow/versions/versionsFixtures';
import { BatchSlot } from './BatchSlot';
import { CREATE_URL, batch } from './batchesFixtures';

function renderSlot(extra: Record<string, Handler> = {}, overrides = {}, adVideo = false) {
  const calls = stubApi({ [`POST ${CREATE_URL}`]: { status: 201, body: batch() }, ...extra });
  const view = renderRoute(
    '/',
    '/',
    <BatchSlot workflow={workflow(false, overrides)} adVideo={adVideo} />,
    <Route path="/runs/batches/:batchId" element={<p>Batch detail page</p>} />,
  );
  return { calls, ...view };
}

async function openDialog() {
  const user = userEvent.setup();
  await user.click(screen.getByRole('button', { name: 'Run a batch' }));
  await screen.findByRole('dialog', { name: 'Run a batch' });
  return user;
}

function createBodies(calls: ReturnType<typeof stubApi>) {
  return calls.filter((call) => call.method === 'POST' && call.path === CREATE_URL).map((c) => c.body);
}

function lines(count: number): string {
  return Array.from({ length: count }, (_, i) => `row ${i + 1}`).join('\n');
}

describe('BatchStartDialog', () => {
  let restore: () => void;
  beforeEach(() => {
    restore = stubModalDialog();
  });
  afterEach(() => {
    restore();
    vi.unstubAllGlobals();
  });

  it('sends the pasted rows without the empty line and opens the new batch', async () => {
    const { calls } = renderSlot();
    const user = await openDialog();

    await user.click(screen.getByLabelText('Rows, one per line'));
    await user.paste('a\n\nb');
    await user.click(screen.getByRole('button', { name: 'Start batch' }));

    expect(await screen.findByText('Batch detail page')).toBeInTheDocument();
    expect(createBodies(calls)).toEqual([{ rows: ['a', 'b'], concurrency: 1 }]);
  });

  it('names the columns of an input form, keeps the first line and lists each refused answer', async () => {
    const { calls } = renderSlot(
      {
        [`POST ${CREATE_URL}`]: {
          status: 422,
          body: {
            status: 422,
            code: 'INPUT_FORM_INVALID',
            errors: { 'rows[1].values.length': 'Enter a number.', 'rows[0]': 'Row 1 is not valid.' },
          },
        },
      },
      {
        inputFields: [
          { key: 'topic', label: 'Topic', type: 'short_text', required: true },
          { key: 'length', label: 'Length', type: 'number', required: false },
        ],
      },
    );
    const user = await openDialog();
    const rows = screen.getByLabelText('Rows, one per line');
    expect(rows).toHaveValue('topic,length\n');

    await user.click(screen.getByRole('button', { name: 'Start batch' }));
    expect(screen.getByText('Add at least one row.')).toBeInTheDocument();
    expect(createBodies(calls)).toEqual([]);

    await user.click(rows);
    await user.paste('Tea,300\nRice,many');
    expect(screen.getByText('2 rows counted')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Start batch' }));

    expect(await screen.findByText('Row 2, Length: Enter a number.')).toBeInTheDocument();
    expect(screen.getByText('Row 1 is not valid.')).toBeInTheDocument();
    expect(createBodies(calls)).toEqual([
      { rows: ['topic,length', 'Tea,300', 'Rice,many'], concurrency: 1 },
    ]);
  });

  it('sends the uploaded file as content with its format and skipFirstLine, and no rows', async () => {
    const { calls } = renderSlot();
    const user = await openDialog();

    await user.click(screen.getByRole('tab', { name: 'Upload file' }));
    await user.upload(
      screen.getByLabelText('Choose a file'),
      new File(['h\na\nb'], 'leads.csv', { type: 'text/csv' }),
    );
    expect(await screen.findByText('Chosen file: leads.csv')).toBeInTheDocument();
    await user.click(screen.getByRole('checkbox', { name: 'Skip the first line' }));
    await user.click(screen.getByRole('button', { name: 'Start batch' }));

    await screen.findByText('Batch detail page');
    expect(createBodies(calls)).toEqual([
      { content: 'h\na\nb', format: 'csv', skipFirstLine: true, concurrency: 1 },
    ]);
  });

  it('blocks 501 rows with the size message and sends no request', async () => {
    const { calls } = renderSlot();
    const user = await openDialog();

    fireEvent.change(screen.getByLabelText('Rows, one per line'), { target: { value: lines(501) } });
    await user.click(screen.getByRole('button', { name: 'Start batch' }));

    expect(await screen.findByText('A batch holds at most 500 rows.', { selector: 'p[role=alert]' })).toBeInTheDocument();
    expect(createBodies(calls)).toHaveLength(0);
  });

  it('blocks a file of 2,000,001 characters with the size message and sends no request', async () => {
    const { calls } = renderSlot();
    const user = await openDialog();

    await user.click(screen.getByRole('tab', { name: 'Upload file' }));
    await user.upload(
      screen.getByLabelText('Choose a file'),
      new File(['a'.repeat(2_000_001)], 'big.csv', { type: 'text/csv' }),
    );
    await user.click(screen.getByRole('button', { name: 'Start batch' }));

    expect(await screen.findByText('The file is longer than 2000000 characters.')).toBeInTheDocument();
    expect(createBodies(calls)).toHaveLength(0);
  });

  it('opens by Enter on the button, closes by Escape and gives focus back to it', async () => {
    renderSlot();
    const user = userEvent.setup();
    const opener = screen.getByRole('button', { name: 'Run a batch' });

    opener.focus();
    await user.keyboard('{Enter}');
    expect(await screen.findByRole('dialog', { name: 'Run a batch' })).toBeInTheDocument();

    await user.keyboard('{Escape}');

    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(opener).toHaveFocus();
  });

  it('offers "Run anyway" on a 402 and resends the same body with acknowledgeCost: true', async () => {
    let creates = 0;
    const { calls } = renderSlot({
      [`POST ${CREATE_URL}`]: () => {
        creates += 1;
        return creates === 1
          ? {
              status: 402,
              body: {
                status: 402,
                detail: 'x',
                code: 'INSUFFICIENT_CREDITS',
                balance: 5,
                required: 10,
                shortfall: 5,
              },
            }
          : { status: 201, body: batch() };
      },
    });
    const user = await openDialog();

    await user.click(screen.getByLabelText('Rows, one per line'));
    await user.paste('a');
    await user.click(screen.getByRole('button', { name: 'Start batch' }));
    await user.click(await screen.findByRole('button', { name: 'Run anyway' }));

    await screen.findByText('Batch detail page');
    expect(createBodies(calls)).toEqual([
      { rows: ['a'], concurrency: 1 },
      { rows: ['a'], concurrency: 1, acknowledgeCost: true },
    ]);
  });

  it('states the limit of 5 and links to /runs/batches on a 409', async () => {
    renderSlot({
      [`POST ${CREATE_URL}`]: {
        status: 409,
        body: { status: 409, detail: 'You already have 5 unfinished batches.' },
      },
    });
    const user = await openDialog();

    await user.click(screen.getByLabelText('Rows, one per line'));
    await user.paste('a');
    await user.click(screen.getByRole('button', { name: 'Start batch' }));

    expect(
      await screen.findByText(
        'You already have 5 unfinished batches. Wait for one to finish or cancel one.',
      ),
    ).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'View your batches' })).toHaveAttribute(
      'href',
      '/runs/batches',
    );
  });

  it('explains a 422 textInputOnly and hides "Run a batch" once the dialog is closed', async () => {
    renderSlot({
      [`POST ${CREATE_URL}`]: {
        status: 422,
        body: { status: 422, detail: 'x', code: 'workflow.batch.textInputOnly' },
      },
    });
    const user = await openDialog();

    await user.click(screen.getByLabelText('Rows, one per line'));
    await user.paste('a');
    await user.click(screen.getByRole('button', { name: 'Start batch' }));

    expect(
      await screen.findByText(
        'This workflow starts from an upload, so it cannot run as a batch of text rows.',
      ),
    ).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Close' }));

    await waitFor(() => expect(screen.queryByRole('button', { name: 'Run a batch' })).not.toBeInTheDocument());
  });

  it('shows the server text of a rows error under the rows input', async () => {
    renderSlot({
      [`POST ${CREATE_URL}`]: {
        status: 400,
        body: { status: 400, detail: 'x', errors: { rows: 'Row 3 is longer than 10000 characters' } },
      },
    });
    const user = await openDialog();

    await user.click(screen.getByLabelText('Rows, one per line'));
    await user.paste('a');
    await user.click(screen.getByRole('button', { name: 'Start batch' }));

    expect(await screen.findByText('Row 3 is longer than 10000 characters')).toBeInTheDocument();
  });

  it('shows "Run a batch" only for a workflow that starts from text and is not Ad Video', () => {
    for (const startInput of ['link', 'image', 'upload'] as const) {
      const { unmount } = renderSlot({}, { startInput });
      expect(screen.queryByRole('button', { name: 'Run a batch' })).not.toBeInTheDocument();
      unmount();
    }
    const adVideo = renderSlot({}, {}, true);
    expect(screen.queryByRole('button', { name: 'Run a batch' })).not.toBeInTheDocument();
    adVideo.unmount();

    renderSlot();
    expect(screen.getByRole('button', { name: 'Run a batch' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'View batches' })).toHaveAttribute(
      'href',
      '/runs/batches?workflowId=w1',
    );
  });
});
