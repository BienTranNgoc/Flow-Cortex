import type { RunStepChildResponse, RunStepResponse } from '@flow-cortex/api-client';
import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { StepOutcome } from './StepOutcome';

function step(overrides: Partial<RunStepResponse> = {}): RunStepResponse {
  return {
    id: 's1',
    stepOrder: 1,
    type: 'echo',
    mode: 'inline',
    status: 'completed',
    attempt: 1,
    deliveryCount: 0,
    outputs: [],
    children: [],
    editable: false,
    editableFields: [],
    editRevision: 1,
    ...overrides,
  };
}

const show = (text: string | undefined, overrides: Partial<RunStepResponse> = {}) =>
  render(
    <StepOutcome step={step({ ...overrides, ...(text ? { output: text } : {}) })} text={text} />,
  );

function bodyRows(): string[][] {
  const table = screen.getByRole('table');
  return within(table)
    .getAllByRole('row')
    .slice(1)
    .map((row) =>
      within(row)
        .getAllByRole('cell')
        .map((cell) => cell.textContent ?? ''),
    );
}

describe('the text view', () => {
  it('states the length in code points and shows the text literally', () => {
    show('Xin chào 👋');

    expect(screen.getByText('10 characters')).toBeInTheDocument();
    expect(screen.getByRole('region', { name: 'Result text' })).toHaveTextContent('Xin chào 👋');
  });

  it('shows markup as characters, never as elements', () => {
    const { container } = show('<img src=x onerror=alert(1)>');

    expect(container.querySelector('img')).toBeNull();
    expect(screen.getByRole('region', { name: 'Result text' })).toHaveTextContent(
      '<img src=x onerror=alert(1)>',
    );
  });

  it('copies the shown text and reads "Copied"', async () => {
    const user = userEvent.setup();
    show('Xin chào 👋');

    await user.click(screen.getByRole('button', { name: 'Copy' }));

    expect(await screen.findByRole('button', { name: 'Copied' })).toBeInTheDocument();
    expect(await navigator.clipboard.readText()).toBe('Xin chào 👋');
  });

  it('says so when the clipboard refuses, without an error escaping', async () => {
    const user = userEvent.setup();
    vi.spyOn(navigator.clipboard, 'writeText').mockRejectedValue(new Error('denied'));
    show('hello');

    await user.click(screen.getByRole('button', { name: 'Copy' }));

    expect(await screen.findByText("Couldn't copy. Select the text instead.")).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Copy' })).toBeInTheDocument();
  });

  it('pretty-prints a list that is not a table', () => {
    show('["a","b"]');

    expect(screen.getByText('16 characters')).toBeInTheDocument();
  });
});

describe('the table view', () => {
  const rows = '[{"name":"A","views":10},{"name":"B","views":null},{"name":"C","views":2}]';

  it('states its size, sorts by a column through ascending, descending and back, and marks the column', async () => {
    const user = userEvent.setup();
    show(rows);

    expect(screen.getByText('1 table · 3 rows · 2 columns')).toBeInTheDocument();
    const header = screen.getByRole('columnheader', { name: /views/ });
    expect(header).not.toHaveAttribute('aria-sort');

    await user.click(screen.getByRole('button', { name: 'Sort by views' }));
    expect(bodyRows().map((row) => row[0])).toEqual(['C', 'A', 'B']);
    expect(header).toHaveAttribute('aria-sort', 'ascending');

    await user.click(screen.getByRole('button', { name: 'Sort by views' }));
    expect(bodyRows().map((row) => row[0])).toEqual(['A', 'C', 'B']);
    expect(header).toHaveAttribute('aria-sort', 'descending');

    await user.click(screen.getByRole('button', { name: 'Sort by views' }));
    expect(bodyRows().map((row) => row[0])).toEqual(['A', 'B', 'C']);
    expect(header).not.toHaveAttribute('aria-sort');
  });

  it('writes booleans as text and null as an empty cell', () => {
    show('[{"a":true,"b":null,"c":"x"}]');

    expect(bodyRows()).toEqual([['true', '', 'x']]);
  });

  it('draws 500 of 1,200 rows and says how many there are', () => {
    const many = JSON.stringify(
      Array.from({ length: 1200 }, (_, index) => ({ id: index, x: 1, y: 2 })),
    );
    show(many);

    expect(screen.getByText('1 table · 1,200 rows · 3 columns')).toBeInTheDocument();
    expect(screen.getAllByRole('row')).toHaveLength(501);
    expect(screen.getByText('Showing the first 500 of 1,200 rows.')).toBeInTheDocument();
  });

  it('scrolls sideways in its own labelled, focusable region', () => {
    show(rows);

    expect(screen.getByRole('region', { name: 'Result table' })).toHaveAttribute('tabindex', '0');
  });
});

describe('the iterate view', () => {
  const child = (overrides: Partial<RunStepChildResponse>): RunStepChildResponse => ({
    id: 'c',
    itemIndex: 0,
    status: 'completed',
    attempt: 1,
    outputs: [],
    ...overrides,
  });

  it('summarises mixed items and lists a row each in item order', () => {
    show(undefined, {
      type: 'iterate',
      children: [
        child({ id: 'c0', itemIndex: 0, output: 'Hello' }),
        child({ id: 'c1', itemIndex: 1, status: 'error' }),
        child({
          id: 'c2',
          itemIndex: 2,
          outputs: [{ name: 'v.mp4', mime: 'video/mp4', bytes: 1 }],
        }),
      ],
    });

    expect(screen.getByText('2 of 3 items succeeded')).toBeInTheDocument();
    const items = screen.getAllByRole('listitem').map((item) => item.textContent);
    expect(items).toEqual(['Item 1·Completed·Hello', 'Item 2·Error', 'Item 3·Completed·1 file']);
  });
});

describe('a chart', () => {
  const chart = (type: string, values: string[]) =>
    JSON.stringify({
      chart: { type, title: 'Doanh thu', label: 'Khu', values },
      rows: [
        { Khu: 'A', Tổng: 30, SL: 1 },
        { Khu: 'B', Tổng: 10, SL: null },
      ],
    });

  it('is a named picture whose numbers open as a table', async () => {
    const user = userEvent.setup();
    const { container } = show(chart('bar', ['Tổng', 'SL']), { type: 'table.chart' });

    expect(screen.getByRole('img', { name: 'Chart: Doanh thu' })).toBeInTheDocument();
    expect(container.querySelectorAll('rect > title')).toHaveLength(3);
    await user.click(screen.getByText('Show the numbers as a table'));
    expect(bodyRows()).toEqual([
      ['A', '30', '1'],
      ['B', '10', ''],
    ]);
  });

  it('breaks a line at a blank cell instead of drawing it as zero', () => {
    const { container } = show(chart('line', ['Tổng', 'SL']), { type: 'table.chart' });

    expect(container.querySelectorAll('circle')).toHaveLength(3);
    expect(container.querySelectorAll('g > .result-chart__line')[1]).toHaveAttribute(
      'd',
      expect.not.stringContaining('L'),
    );
  });

  it('names each slice of a pie with its value and share', () => {
    show(chart('pie', ['Tổng']), { type: 'table.chart' });

    expect(screen.getByText(/A: 30 \(75%\)/)).toBeInTheDocument();
    expect(screen.getByText(/B: 10 \(25%\)/)).toBeInTheDocument();
  });

  it('is read as a report when another step wrote the same text', () => {
    show(chart('bar', ['Tổng']));

    expect(screen.queryByRole('img')).toBeNull();
  });
});

describe('a delivery', () => {
  it('says where the message went and what the member should know', () => {
    show(
      '{"channel":"telegram","sent":true,"file":"a&b.pdf","shortened":true,"mayRepeat":true}',
      { type: 'telegram.deliver' },
    );

    expect(screen.getByText('Sent to your Telegram chat.')).toBeInTheDocument();
    expect(screen.getByText('Attached file: a&b.pdf')).toBeInTheDocument();
    expect(screen.getByText(/it was shortened/)).toBeInTheDocument();
    expect(screen.getByText(/may have arrived twice/)).toBeInTheDocument();
  });

  it('says a message the member asked to repeat was sent again', () => {
    show('{"channel":"slack","sent":true,"repeat":true}', { type: 'slack.deliver' });

    expect(screen.getByText('Sent to your Slack channel.')).toBeInTheDocument();
    expect(screen.getByText(/An earlier run already sent this message/)).toBeInTheDocument();
  });

  it('says nothing was sent again after an earlier try was delivered', () => {
    show('{"channel":"email","sent":false,"alreadySent":true}', { type: 'email.deliver' });

    expect(screen.getByText(/nothing was sent again/)).toBeInTheDocument();
    expect(screen.queryByText(/Sent to your confirmed/)).toBeNull();
  });
});

describe('results with no text', () => {
  it.each(['echo', 'table.chart', 'slack.deliver'])(
    'says a %s step whose text is null finished without a result',
    (type) => {
      render(<StepOutcome step={step({ type })} text={null} />);

      expect(screen.getByText('This step finished without a result.')).toBeInTheDocument();
    },
  );

  it('says a table step that kept no row finished without a result', () => {
    show('[]', { type: 'table.compute' });

    expect(screen.getByText('This step finished without a result.')).toBeInTheDocument();
  });

  it('says a step finished without a result when it holds nothing', () => {
    show(undefined);

    expect(screen.getByText('This step finished without a result.')).toBeInTheDocument();
  });

  it('counts stored files by kind and draws no text block', () => {
    show(undefined, {
      outputs: [
        { name: 'a.mp4', mime: 'video/mp4', bytes: 1 },
        { name: 'b.mp4', mime: 'video/mp4', bytes: 1 },
        { name: 'c.jpg', mime: 'image/jpeg', bytes: 1 },
        { name: 'd.zip', mime: 'application/zip', bytes: 1 },
      ],
    });

    expect(screen.getByText('2 videos · 1 image · 1 file')).toBeInTheDocument();
    expect(screen.queryByRole('region')).toBeNull();
    expect(screen.queryByText('This step finished without a result.')).toBeNull();
  });
});
