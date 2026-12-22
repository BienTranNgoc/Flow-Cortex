import {
  MAX_CONTENT_CHARS,
  MAX_NAME_CHARS,
  MAX_ROWS,
  MAX_ROW_CHARS,
  buildBatchBody,
  formatOfFile,
  parsePastedRows,
  type BatchInput,
  type BatchOptions,
} from './batchInputRules';

const OPTIONS: BatchOptions = { name: '', concurrency: 1, acknowledgeCost: false };

function paste(text: string, options: Partial<BatchOptions> = {}) {
  return buildBatchBody({ mode: 'paste', text }, { ...OPTIONS, ...options });
}

function file(content: string, fileName = 'rows.csv', skipFirstLine = false) {
  const input: BatchInput = { mode: 'file', content, fileName, skipFirstLine };
  return buildBatchBody(input, OPTIONS);
}

function lines(count: number): string {
  return Array.from({ length: count }, (_, i) => `row ${i + 1}`).join('\n');
}

describe('batchInputRules', () => {
  it('drops empty and whitespace-only lines and keeps the text of the others as typed', () => {
    expect(parsePastedRows('a\n\n  \r\n b \n')).toEqual(['a', ' b ']);
    expect(paste('a\n\nb')).toEqual({ ok: true, body: { concurrency: 1, rows: ['a', 'b'] } });
  });

  it('accepts 500 rows and refuses 501 before any request', () => {
    expect(paste(lines(MAX_ROWS)).ok).toBe(true);
    expect(paste(lines(MAX_ROWS + 1))).toEqual({ ok: false, problem: { kind: 'tooManyRows' } });
  });

  it('refuses a paste with no row left and names the first row over 10000 characters', () => {
    expect(paste('\n \n')).toEqual({ ok: false, problem: { kind: 'noRows' } });
    expect(paste('x'.repeat(MAX_ROW_CHARS)).ok).toBe(true);
    expect(paste(`a\n${'x'.repeat(MAX_ROW_CHARS + 1)}`)).toEqual({
      ok: false,
      problem: { kind: 'rowTooLong', row: 2 },
    });
  });

  it('accepts content of 2,000,000 characters and refuses 2,000,001', () => {
    expect(file('a'.repeat(MAX_CONTENT_CHARS)).ok).toBe(true);
    expect(file('a'.repeat(MAX_CONTENT_CHARS + 1))).toEqual({
      ok: false,
      problem: { kind: 'contentTooLong' },
    });
  });

  it('accepts concurrency 1 and 10 and refuses 0, 11 and a fraction', () => {
    expect(paste('a', { concurrency: 1 }).ok).toBe(true);
    expect(paste('a', { concurrency: 10 }).ok).toBe(true);
    for (const concurrency of [0, 11, 2.5]) {
      expect(paste('a', { concurrency })).toEqual({ ok: false, problem: { kind: 'concurrency' } });
    }
  });

  it('accepts a name of 200 characters and refuses 201; a blank name is left out', () => {
    expect(paste('a', { name: 'n'.repeat(MAX_NAME_CHARS) }).ok).toBe(true);
    expect(paste('a', { name: 'n'.repeat(MAX_NAME_CHARS + 1) })).toEqual({
      ok: false,
      problem: { kind: 'nameTooLong' },
    });
    expect(paste('a', { name: '   ' })).toEqual({ ok: true, body: { concurrency: 1, rows: ['a'] } });
  });

  it('sends csv content with its format, no rows and no skipFirstLine by default', () => {
    const result = file('h\na\nb', 'list.CSV');

    expect(result).toEqual({
      ok: true,
      body: { concurrency: 1, content: 'h\na\nb', format: 'csv' },
    });
  });

  it('reads json and jsonl from the file extension', () => {
    expect(formatOfFile('data.json')).toBe('json');
    expect(formatOfFile('data.jsonl')).toBe('jsonl');
    expect(file('["a"]', 'data.json')).toMatchObject({ ok: true, body: { format: 'json' } });
    expect(file('"a"\n"b"', 'data.jsonl')).toMatchObject({ ok: true, body: { format: 'jsonl' } });
  });

  it('sends skipFirstLine: true only when it is ticked, and never with rows', () => {
    const skipped = file('h\na', 'list.csv', true);

    expect(skipped).toEqual({
      ok: true,
      body: { concurrency: 1, content: 'h\na', format: 'csv', skipFirstLine: true },
    });
    expect(skipped.ok && 'rows' in skipped.body).toBe(false);
  });

  it('refuses an unknown extension and an empty file, and carries acknowledgeCost only when true', () => {
    expect(formatOfFile('notes.txt')).toBeUndefined();
    expect(formatOfFile('noextension')).toBeUndefined();
    expect(file('a', 'notes.txt')).toEqual({ ok: false, problem: { kind: 'fileFormat' } });
    expect(file('  \n', 'a.csv')).toEqual({ ok: false, problem: { kind: 'noContent' } });
    expect(paste('a', { acknowledgeCost: true })).toEqual({
      ok: true,
      body: { concurrency: 1, rows: ['a'], acknowledgeCost: true },
    });
  });
});
