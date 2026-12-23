import { fireEvent, render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import type { ParamField } from '@flow-cortex/api-client';
import i18n from '../../lib/i18n';
import { snapshotStepTypes } from './builderTestKit';
import { ParamForm, type ParamFormResult } from './ParamForm';
import type { RuleFault } from './paramRules';
import type { StepConfig } from './builderApi';

const types = new Map(snapshotStepTypes().map((entry) => [entry.type, entry.schema]));

const field = (partial: Partial<ParamField> & Pick<ParamField, 'key' | 'kind'>): ParamField => ({
  required: false,
  choices: null,
  min: null,
  max: null,
  maxLength: null,
  maxItems: null,
  default: null,
  closed: null,
  fields: [],
  ...partial,
});

interface Options {
  config?: StepConfig;
  fields?: ParamField[];
  closed?: boolean;
  serverFaults?: RuleFault[];
  requiredOnly?: boolean;
  revealAll?: boolean;
  showOther?: boolean;
}

/** Renders the form of a snapshot type (or of `fields`) and returns the results it reported. */
function renderForm(type: string, options: Options = {}) {
  const schema = types.get(type);
  if (!schema) throw new Error(`${type} is not in the snapshot`);
  const onChange = vi.fn<[ParamFormResult], void>();
  render(
    <ParamForm
      type={type}
      fields={options.fields ?? schema.fields}
      closed={options.closed ?? schema.closed}
      config={options.config ?? {}}
      onChange={onChange}
      serverFaults={options.serverFaults ?? []}
      revealAll={options.revealAll ?? true}
      showOther={options.showOther ?? true}
      requiredOnly={options.requiredOnly ?? false}
    />,
  );
  const last = (): ParamFormResult => {
    const call = onChange.mock.calls.at(-1);
    if (!call) throw new Error('the form reported nothing');
    return call[0];
  };
  return { onChange, last, user: userEvent.setup() };
}

const box = (name: string) => screen.getByRole('textbox', { name });

describe('ParamForm: table.chart', () => {
  it('names each choice in words and stores the wire value', async () => {
    const { last, user } = renderForm('table.chart');
    const type = screen.getByRole('combobox', { name: /Chart type/ });

    await user.selectOptions(type, 'Pie');

    expect(last().value).toMatchObject({ type: 'pie' });
  });
});

describe('ParamForm: llm.text', () => {
  it('renders a labelled control per declared field, a textarea for long text', () => {
    renderForm('llm.text');

    expect(box('Prompt').tagName).toBe('TEXTAREA');
    expect(box('System instruction').tagName).toBe('TEXTAREA');
    expect(box('Prompt')).toHaveAttribute('id');
    const format = screen.getByRole('combobox', { name: 'Output format' });
    expect(
      within(format)
        .getAllByRole('option')
        .map((option) => option.textContent),
    ).toEqual(expect.arrayContaining(['text', 'json']));
    expect(box('Response schema')).toBeInTheDocument();
    expect(box('Temperature')).toBeInTheDocument();
    expect(box('Max output tokens')).toBeInTheDocument();
    expect(screen.queryByRole('textbox', { name: /settings \(json\)/i })).toBeNull();
  });

  it('shows the defaults as initial values and writes only what was edited', async () => {
    const { last, onChange, user } = renderForm('llm.text');

    expect(box('Temperature')).toHaveValue('0.7');
    expect(box('Max output tokens')).toHaveValue('1024');
    expect(screen.getByRole('combobox', { name: 'Output format' })).toHaveValue('text');
    expect(onChange).not.toHaveBeenCalled();

    await user.type(box('Prompt'), 'Hi');

    expect(last()).toEqual({ ok: true, value: { prompt: 'Hi' } });
  });

  it('removes the key when an optional field is cleared', async () => {
    const { last, user } = renderForm('llm.text', { config: { prompt: 'x', temperature: 1 } });

    await user.clear(box('Prompt'));

    expect(last()).toEqual({ ok: true, value: { temperature: 1 } });
  });

  it('reads a decimal comma: "0,7" is saved as the number 0.7', async () => {
    const { last, user } = renderForm('llm.text');

    await user.clear(box('Temperature'));
    await user.type(box('Temperature'), '0,7');

    expect(last()).toEqual({ ok: true, value: { temperature: 0.7 } });
    expect(box('Temperature')).toHaveValue('0,7');
  });

  it('shows both invalid fields at once and reports the form as not ok', async () => {
    const { last, user } = renderForm('llm.text');

    await user.clear(box('Temperature'));
    await user.type(box('Temperature'), '3');
    await user.clear(box('Max output tokens'));
    await user.type(box('Max output tokens'), '0');

    expect(screen.getByText('Must be between 0 and 2')).toBeInTheDocument();
    expect(screen.getByText('Must be between 1 and 8192')).toBeInTheDocument();
    expect(last().ok).toBe(false);
  });

  it('flags 9000 and accepts 2000 once it is fixed', async () => {
    const { last, user } = renderForm('llm.text');
    const tokens = box('Max output tokens');

    await user.clear(tokens);
    await user.type(tokens, '9000');
    expect(last().ok).toBe(false);
    expect(tokens).toHaveAttribute('aria-invalid', 'true');
    const message = screen.getByText('Must be between 1 and 8192');
    expect(tokens.getAttribute('aria-describedby')).toContain(message.id);

    await user.clear(tokens);
    await user.type(tokens, '2000');
    expect(last()).toEqual({ ok: true, value: { maxOutputTokens: 2000 } });
    expect(tokens).not.toHaveAttribute('aria-invalid');
  });

  it('keeps typed text that is not a number, flags it, and does not send it', async () => {
    const { last, user } = renderForm('llm.text');

    await user.clear(box('Temperature'));
    await user.type(box('Temperature'), 'abc');

    expect(box('Temperature')).toHaveValue('abc');
    expect(screen.getByText('Must be a number')).toBeInTheDocument();
    expect(last().ok).toBe(false);
  });

  it('shows a stored string "2000" as is with the wrong-type message and does not convert it', () => {
    const { onChange } = renderForm('llm.text', { config: { maxOutputTokens: '2000' } });

    expect(box('Max output tokens')).toHaveValue('2000');
    expect(screen.getByText('Must be a whole number')).toBeInTheDocument();
    expect(onChange).not.toHaveBeenCalled();
  });

  it('shows a stored choice that is no longer offered, marked, with the not-in-list message', () => {
    renderForm('llm.text', { config: { outputFormat: 'markdown' } });

    const select = screen.getByRole('combobox', { name: 'Output format' });
    expect(select).toHaveValue('markdown');
    expect(within(select).getByRole('option', { name: /markdown/ })).toHaveTextContent(
      'markdown (no longer offered)',
    );
    expect(screen.getByText('Must be one of: text, json')).toBeInTheDocument();
  });

  it('counts code points and flags 32001 of 32000', () => {
    renderForm('llm.text');

    fireEvent.change(box('Prompt'), { target: { value: '😀'.repeat(32000) } });
    expect(screen.getByText('32000/32000')).toBeInTheDocument();
    expect(screen.queryByText('At most 32000 characters')).toBeNull();

    fireEvent.change(box('Prompt'), { target: { value: '😀'.repeat(32001) } });
    expect(screen.getByText('32001/32000')).toBeInTheDocument();
    expect(screen.getByText('At most 32000 characters')).toBeInTheDocument();
  });

  it('checks a json field with JSON.parse: bad text is flagged and blocks, good text is stored parsed', async () => {
    const { last } = renderForm('llm.text');

    fireEvent.change(box('Response schema'), { target: { value: '{"type":' } });
    expect(screen.getByText('Not valid JSON')).toBeInTheDocument();
    expect(last().ok).toBe(false);

    fireEvent.change(box('Response schema'), { target: { value: '{"type":"object"}' } });
    expect(screen.queryByText('Not valid JSON')).toBeNull();
    expect(last()).toEqual({ ok: true, value: { responseSchema: { type: 'object' } } });
  });

  it('copies every key the form does not render through unchanged', async () => {
    // An open schema: a closed one would refuse voice_speed (covered in the Other settings tests).
    const { last, user } = renderForm('llm.text', {
      closed: false,
      config: { model: 'm-1', voice_speed: 1.3, prompt: 'a' },
    });

    await user.type(box('Prompt'), 'b');

    expect(last()).toEqual({ ok: true, value: { model: 'm-1', voice_speed: 1.3, prompt: 'ab' } });
  });

  it('shows a server refusal under the field it names, with the same wiring as a client one', () => {
    renderForm('llm.text', {
      serverFaults: [
        { path: 'temperature', code: 'OUT_OF_RANGE', params: { min: '0', max: '2' } },
        { path: 'prompt', code: 'NEW_RULE', params: {} },
      ],
    });

    const message = screen.getByText('Must be between 0 and 2');
    expect(box('Temperature')).toHaveAttribute('aria-invalid', 'true');
    expect(box('Temperature').getAttribute('aria-describedby')).toContain(message.id);
    expect(screen.getByText('The value of Prompt is not accepted')).toBeInTheDocument();
    expect(screen.queryByText(/NEW_RULE|OUT_OF_RANGE/)).toBeNull();
  });
});

describe('ParamForm: other kinds', () => {
  it('shows the iterate child as a fieldset with a type select and its config as a JSON field', () => {
    renderForm('iterate');

    const child = screen.getByRole('group', { name: 'Child' });
    const type = within(child).getByRole('combobox', { name: 'Type' });
    expect(
      within(type)
        .getAllByRole('option')
        .map((option) => option.textContent),
    ).toEqual(expect.arrayContaining(['echo', 'fail', 'translate', 'tts']));
    expect(within(child).getByRole('textbox', { name: 'Config' })).toBeInTheDocument();
  });

  it('writes a nested value under its parent and flags the missing required child type', async () => {
    const { last, user } = renderForm('iterate');
    const child = screen.getByRole('group', { name: 'Child' });

    expect(within(child).getByText('This field is required')).toBeInTheDocument();
    await user.selectOptions(within(child).getByRole('combobox', { name: 'Type' }), 'echo');

    expect(last()).toEqual({ ok: true, value: { child: { type: 'echo' } } });
  });

  it('says beside the text of a data store step that copies and exports carry it', () => {
    renderForm('data_store.set');

    expect(screen.getByRole('textbox', { name: /^Text to save/ })).toHaveAccessibleDescription(
      /copied along when the workflow is copied or exported/,
    );
    expect(box('Data store key')).not.toHaveAccessibleDescription(/copied along/);
  });

  it('edits a boolean as a switch', async () => {
    const { last, user } = renderForm('connector.call', {
      config: { connector: 'crm', url: 'https://x.test' },
    });

    await user.click(screen.getByRole('switch', { name: 'Body from input' }));

    expect(last()).toEqual({
      ok: true,
      value: { connector: 'crm', url: 'https://x.test', bodyFromInput: true },
    });
  });

  it('edits a map as key and value rows: add, type, remove', async () => {
    const { last, user } = renderForm('connector.call', {
      config: { connector: 'crm', url: 'https://x.test' },
    });
    const headers = screen.getByRole('group', { name: 'Headers' });

    await user.click(within(headers).getByRole('button', { name: 'Add row' }));
    await user.type(within(headers).getByRole('textbox', { name: 'Key 1' }), 'X-Id');
    await user.type(within(headers).getByRole('textbox', { name: 'Value 1' }), '7');
    expect(last()).toEqual({
      ok: true,
      value: { connector: 'crm', url: 'https://x.test', headers: { 'X-Id': '7' } },
    });

    await user.click(within(headers).getByRole('button', { name: 'Remove row 1' }));
    expect(last()).toEqual({ ok: true, value: { connector: 'crm', url: 'https://x.test' } });
  });

  it('edits a list of text as rows and a list with item fields as a fieldset per item', async () => {
    const fields = [
      field({ key: 'tags', kind: 'list', maxItems: 2 }),
      field({
        key: 'regions',
        kind: 'list',
        closed: true,
        fields: [
          field({ key: 'x', kind: 'number', required: true, min: 0, max: 1 }),
          field({ key: 'label', kind: 'text' }),
        ],
      }),
    ];
    const { last, user } = renderForm('echo', { fields, closed: false });
    const tags = screen.getByRole('group', { name: 'Tags' });
    const regions = screen.getByRole('group', { name: 'Regions' });

    await user.click(within(tags).getByRole('button', { name: 'Add item' }));
    await user.type(within(tags).getByRole('textbox', { name: 'Item 1' }), 'a');
    expect(last()).toEqual({ ok: true, value: { tags: ['a'] } });

    await user.click(within(regions).getByRole('button', { name: 'Add item' }));
    const item = within(regions).getByRole('group', { name: 'Item 1' });
    expect(within(item).getByText('This field is required')).toBeInTheDocument();
    expect(last().ok).toBe(false);
    await user.type(within(item).getByRole('textbox', { name: 'X' }), '0,5');
    expect(last()).toEqual({ ok: true, value: { tags: ['a'], regions: [{ x: 0.5 }] } });

    await user.click(within(regions).getByRole('button', { name: 'Remove item 1' }));
    expect(last()).toEqual({ ok: true, value: { tags: ['a'] } });
  });

  it('says so under a list item that is not an object where object items are declared, and blocks', () => {
    const fields = [
      field({
        key: 'regions',
        kind: 'list',
        fields: [field({ key: 'x', kind: 'number' }), field({ key: 'label', kind: 'text' })],
      }),
    ];
    renderForm('echo', { fields, closed: false, config: { regions: ['oops', { x: 1 }] } });

    const first = screen.getByRole('group', { name: 'Item 1' });
    const message = within(first).getByText('Must be an object');
    expect(first.getAttribute('aria-describedby')).toContain(message.id);
    expect(
      within(screen.getByRole('group', { name: 'Item 2' })).queryByText('Must be an object'),
    ).toBeNull();
  });

  it('reports a non-object item as not ok once the list is edited, keeping the item', async () => {
    const fields = [
      field({
        key: 'regions',
        kind: 'list',
        fields: [field({ key: 'x', kind: 'number' })],
      }),
    ];
    const { last, user } = renderForm('echo', {
      fields,
      closed: false,
      config: { regions: ['oops'] },
    });

    await user.click(screen.getByRole('button', { name: 'Add item' }));

    expect(last().ok).toBe(false);
    expect(last().value).toEqual({ regions: ['oops', {}] });
    await user.click(screen.getByRole('button', { name: 'Remove item 1' }));
    expect(last()).toEqual({ ok: true, value: { regions: [{}] } });
  });

  it('shows a message under a map entry with an empty key and does not drop the entry', async () => {
    const { last, user } = renderForm('connector.call', {
      config: { connector: 'crm', url: 'https://x.test' },
    });
    const headers = screen.getByRole('group', { name: 'Headers' });

    await user.click(within(headers).getByRole('button', { name: 'Add row' }));
    await user.type(within(headers).getByRole('textbox', { name: 'Value 1' }), '7');

    const key = within(headers).getByRole('textbox', { name: 'Key 1' });
    const message = within(headers).getByText('Enter a key for this entry');
    expect(key).toHaveAttribute('aria-invalid', 'true');
    expect(key.getAttribute('aria-describedby')).toContain(message.id);
    expect(last().ok).toBe(false);
    // The entry is still in the edited value, so nothing was silently lost.
    expect(last().value).toEqual({ connector: 'crm', url: 'https://x.test', headers: { '': '7' } });

    await user.type(key, 'X-Id');
    expect(within(headers).queryByText('Enter a key for this entry')).toBeNull();
    expect(last()).toEqual({
      ok: true,
      value: { connector: 'crm', url: 'https://x.test', headers: { 'X-Id': '7' } },
    });
  });

  it('is ok again once an empty-key entry is removed', async () => {
    const { last, user } = renderForm('connector.call', {
      config: { connector: 'crm', url: 'https://x.test' },
    });
    const headers = screen.getByRole('group', { name: 'Headers' });

    await user.click(within(headers).getByRole('button', { name: 'Add row' }));
    expect(last().ok).toBe(false);
    await user.click(within(headers).getByRole('button', { name: 'Remove row 1' }));

    expect(last()).toEqual({ ok: true, value: { connector: 'crm', url: 'https://x.test' } });
  });

  it('shows an object with no declared fields as a JSON field', () => {
    const fields = [field({ key: 'extra', kind: 'object' })];
    renderForm('echo', { fields, closed: false });

    expect(box('Extra')).toBeInTheDocument();
  });
});

describe('ParamForm: scope and labels', () => {
  it('skips outputInputs: no control, no other-settings row, and it is kept in the output', async () => {
    const outputInputs = [{ stepOrder: 1, outputName: 'video.mp4', inputKey: 'video' }];
    const { last, user } = renderForm('render_video', {
      config: { profile: 'draft', outputInputs },
    });

    expect(screen.queryByText(/output inputs/i)).toBeNull();
    expect(screen.queryByText('outputInputs')).toBeNull();
    await user.selectOptions(screen.getByRole('combobox', { name: 'Mode' }), 'plan');

    expect(last()).toEqual({ ok: true, value: { profile: 'draft', mode: 'plan', outputInputs } });
  });

  it('restricted to required fields it shows only those, and reveals the rest of the errors on demand', () => {
    const { rerender } = (() => {
      const schema = types.get('connector.call');
      if (!schema) throw new Error('missing');
      const view = (revealAll: boolean) => (
        <ParamForm
          type="connector.call"
          fields={schema.fields}
          closed={false}
          config={{}}
          onChange={() => undefined}
          serverFaults={[]}
          revealAll={revealAll}
          showOther={false}
          requiredOnly
        />
      );
      const result = render(view(false));
      return { rerender: (revealAll: boolean) => result.rerender(view(revealAll)) };
    })();

    expect(box('Connector')).toBeInTheDocument();
    expect(box('URL')).toBeInTheDocument();
    expect(screen.queryByRole('combobox', { name: 'Method' })).toBeNull();
    expect(screen.queryByText('This field is required')).toBeNull();

    rerender(true);
    expect(screen.getAllByText('This field is required')).toHaveLength(2);
  });

  it('speaks Vietnamese for every label and message, with no translation path or code leaking', async () => {
    await i18n.changeLanguage('vi');
    try {
      renderForm('llm.text', {
        config: { maxOutputTokens: 9000, outputFormat: 'markdown' },
        serverFaults: [{ path: 'prompt', code: 'NEW_RULE', params: {} }],
      });

      expect(screen.getByRole('textbox', { name: 'Nhiệt độ (temperature)' })).toBeInTheDocument();
      expect(screen.getByText('Giá trị phải từ 1 đến 8192')).toBeInTheDocument();
      expect(screen.getByText(/Chọn một giá trị trong danh sách/)).toBeInTheDocument();
      expect(screen.getByText('Giá trị của «Prompt» không được chấp nhận')).toBeInTheDocument();
      expect(document.body.textContent).not.toMatch(/workflowBuilder\.|OUT_OF_RANGE|NOT_IN_LIST/);
    } finally {
      await i18n.changeLanguage('en');
    }
  });

  it('labels a field with no translation by its humanized key, never a translation path', () => {
    const fields = [
      field({ key: 'someNewField', kind: 'text' }),
      field({ key: 'snake_case_key', kind: 'text' }),
    ];
    renderForm('echo', { fields, closed: false });

    expect(box('Some new field')).toBeInTheDocument();
    expect(box('Snake case key')).toBeInTheDocument();
    expect(document.body.textContent).not.toMatch(/workflowBuilder\./);
  });
});
