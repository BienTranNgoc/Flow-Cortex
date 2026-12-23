import { useId, useMemo, useRef, useState, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import type { ParamField } from '@flow-cortex/api-client';
import type { StepConfig } from './builderApi';
import { OtherSettings } from './OtherSettings';
import { faultText, lastKey, paramLabel } from './paramLabels';
import { checkConfig, parseNumberInput, type RuleFault } from './paramRules';

/** What the form reports on every edit: the config it would save, and whether every field is valid. */
export interface ParamFormResult {
  readonly ok: boolean;
  readonly value: StepConfig;
}

export interface ParamFormProps {
  /** The step type, for the per-type field labels. */
  readonly type: string;
  /** Every top-level field the schema declares. */
  readonly fields: readonly ParamField[];
  readonly closed: boolean;
  /** The stored config the form starts from; remount the form (a new `key`) to start it over. */
  readonly config: StepConfig;
  readonly onChange: (result: ParamFormResult) => void;
  /** Refusals of the server's own check, shown under the field their path names. */
  readonly serverFaults: readonly RuleFault[];
  /** False: a required field shows its message only once the member has edited it. */
  readonly revealAll: boolean;
  /** Lists the stored keys the schema does not declare, with Remove. */
  readonly showOther: boolean;
  /** Renders and checks only the required top-level fields (the Add step dialog). */
  readonly requiredOnly: boolean;
  readonly readOnly?: boolean | undefined;
}

type Segment = string | number;
type Path = readonly Segment[];

const REMOVE = Symbol('remove');
/** Never a form field: edited by the file-reference editor (P2b) or the pin controls (P3). */
const HIDDEN_KEYS: ReadonlySet<string> = new Set(['outputInputs', 'model', 'tier']);
/** Text longer than this is edited in a textarea. */
const LONG_TEXT = 200;

const isRecord = (value: unknown): value is Record<string, unknown> =>
  typeof value === 'object' && value !== null && !Array.isArray(value);

const pathKey = (path: Path) =>
  path.reduce<string>(
    (text, segment) =>
      typeof segment === 'number' ? `${text}[${segment}]` : text ? `${text}.${segment}` : segment,
    '',
  );

function getIn(node: unknown, path: Path): unknown {
  let current = node;
  for (const segment of path) {
    if (typeof segment === 'number')
      current = Array.isArray(current) ? current[segment] : undefined;
    else current = isRecord(current) ? current[segment] : undefined;
  }
  return current;
}

/** A copy of `node` with `value` at `path`; `REMOVE` deletes the key or list entry. */
function setIn(node: unknown, path: Path, value: unknown): unknown {
  const [head, ...rest] = path;
  if (head === undefined) return value;
  if (typeof head === 'number') {
    const list = Array.isArray(node) ? [...node] : [];
    const child = setIn(list[head], rest, value);
    if (child === REMOVE) list.splice(head, 1);
    else list[head] = child;
    return list;
  }
  const object = isRecord(node) ? { ...node } : {};
  const child = setIn(object[head], rest, value);
  if (child === REMOVE) delete object[head];
  else object[head] = child;
  return object;
}

const text = (value: unknown): string => {
  if (typeof value === 'string') return value;
  if (value === undefined || value === null) return '';
  return typeof value === 'number' ? String(value) : (JSON.stringify(value) ?? String(value));
};

const codePoints = (value: string) => [...value].length;

interface FormState {
  readonly config: StepConfig;
  /** What the member typed in a number or JSON field, so "0,7" and unfinished JSON stay as typed. */
  readonly raw: Readonly<Record<string, string>>;
  /** JSON fields whose typed text does not parse. */
  readonly badJson: Readonly<Record<string, boolean>>;
  /** Map fields that currently hold an entry with an empty key. */
  readonly badMap: Readonly<Record<string, boolean>>;
  /** Top-level keys the member has edited. */
  readonly touched: Readonly<Record<string, boolean>>;
}

interface Ctx {
  readonly type: string;
  readonly idBase: string;
  readonly state: FormState;
  readonly readOnly: boolean;
  readonly message: (path: string) => string | null;
  /** Sets the value at `path`; `raw` sets (string) or drops (null) the typed text of the field. */
  readonly edit: (path: Path, value: unknown, raw?: string | null) => void;
  readonly editJson: (path: Path, source: string) => void;
  readonly editMap: (path: Path, value: unknown, hasEmptyKey: boolean) => void;
}

/** The first fault of each path; one message per field. */
function firstByPath(faults: readonly RuleFault[]): Map<string, RuleFault> {
  const map = new Map<string, RuleFault>();
  for (const fault of faults) if (!map.has(fault.path)) map.set(fault.path, fault);
  return map;
}

export function ParamForm({
  type,
  fields,
  closed,
  config,
  onChange,
  serverFaults,
  revealAll,
  showOther,
  requiredOnly,
  readOnly = false,
}: Readonly<ParamFormProps>) {
  const { t } = useTranslation();
  const idBase = useId();
  const [state, setState] = useState<FormState>({
    config,
    raw: {},
    badJson: {},
    badMap: {},
    touched: {},
  });
  const latest = useRef(state);

  const checked = useMemo(
    () => (requiredOnly ? fields.filter((field) => field.required) : fields),
    [fields, requiredOnly],
  );
  const rendered = checked.filter((field) => field.key !== 'outputInputs');

  /** Faults of the fields this form owns: the hidden `outputInputs` list is the server's to judge. */
  const faultsOf = (next: FormState): RuleFault[] =>
    checkConfig(checked, next.config, requiredOnly ? false : closed).filter(
      (fault) => !fault.path.startsWith('outputInputs'),
    );
  const clientFaults = firstByPath(faultsOf(state));
  const serverByPath = firstByPath(serverFaults);

  const commit = (next: FormState) => {
    latest.current = next;
    setState(next);
    onChange({
      ok:
        faultsOf(next).length === 0 &&
        Object.keys(next.badJson).length === 0 &&
        Object.keys(next.badMap).length === 0,
      value: next.config,
    });
  };

  const edit: Ctx['edit'] = (path, value, raw) => {
    const current = latest.current;
    const key = pathKey(path);
    const nextRaw = { ...current.raw };
    if (typeof raw === 'string') nextRaw[key] = raw;
    else if (raw === null) delete nextRaw[key];
    const badJson = { ...current.badJson };
    delete badJson[key];
    commit({
      config: setIn(current.config, path, value) as StepConfig,
      raw: nextRaw,
      badJson,
      badMap: current.badMap,
      touched: { ...current.touched, [String(path[0])]: true },
    });
  };

  const editMap: Ctx['editMap'] = (path, value, hasEmptyKey) => {
    const current = latest.current;
    const key = pathKey(path);
    const badMap = { ...current.badMap };
    if (hasEmptyKey) badMap[key] = true;
    else delete badMap[key];
    commit({
      ...current,
      config: setIn(current.config, path, value) as StepConfig,
      badMap,
      touched: { ...current.touched, [String(path[0])]: true },
    });
  };

  const editJson: Ctx['editJson'] = (path, source) => {
    const current = latest.current;
    const key = pathKey(path);
    const touched = { ...current.touched, [String(path[0])]: true };
    const raw = { ...current.raw, [key]: source };
    const badJson = { ...current.badJson };
    if (source.trim() === '') {
      delete badJson[key];
      commit({
        ...current,
        config: setIn(current.config, path, REMOVE) as StepConfig,
        raw,
        badJson,
        touched,
      });
      return;
    }
    try {
      const parsed: unknown = JSON.parse(source);
      delete badJson[key];
      commit({
        ...current,
        config: setIn(current.config, path, parsed) as StepConfig,
        raw,
        badJson,
        touched,
      });
    } catch {
      badJson[key] = true;
      commit({ ...current, raw, badJson, touched });
    }
  };

  const message = (path: string): string | null => {
    const topKey = path.split(/[.[]/)[0] ?? path;
    const label = paramLabel(t, type, lastKey(path));
    if (state.badJson[path]) return faultText(t, label, { code: 'NOT_JSON', params: {} });
    const client = clientFaults.get(path);
    if (client && (revealAll || state.touched[topKey])) return faultText(t, label, client);
    const server = serverByPath.get(path);
    return server ? faultText(t, label, server) : null;
  };

  const ctx: Ctx = { type, idBase, state, readOnly, message, edit, editJson, editMap };
  const declared = new Set(fields.map((field) => field.key));
  const others = Object.entries(state.config).filter(
    ([key]) => !declared.has(key) && !HIDDEN_KEYS.has(key),
  );

  return (
    <div className="wb-params">
      {rendered.map((field) => (
        <FieldNode key={field.key} field={field} path={[field.key]} ctx={ctx} />
      ))}
      {showOther && (
        <OtherSettings
          entries={others}
          closed={closed}
          readOnly={readOnly}
          onRemove={(key) => edit([key], REMOVE)}
        />
      )}
    </div>
  );
}

interface NodeProps {
  readonly field: ParamField;
  readonly path: Path;
  readonly ctx: Ctx;
}

/** One field, by its kind; object and list fields recurse into their declared fields. */
function FieldNode({ field, path, ctx }: Readonly<NodeProps>) {
  switch (field.kind) {
    case 'object':
      return field.fields.length > 0 ? (
        <ObjectGroup field={field} path={path} ctx={ctx} />
      ) : (
        <JsonControl field={field} path={path} ctx={ctx} />
      );
    case 'list':
      return <ListGroup field={field} path={path} ctx={ctx} />;
    case 'map':
      return <MapGroup field={field} path={path} ctx={ctx} />;
    case 'json':
      return <JsonControl field={field} path={path} ctx={ctx} />;
    case 'boolean':
      return <BooleanControl field={field} path={path} ctx={ctx} />;
    case 'choice':
      return <ChoiceControl field={field} path={path} ctx={ctx} />;
    case 'integer':
    case 'number':
      return <NumberControl field={field} path={path} ctx={ctx} />;
    default:
      return <TextControl field={field} path={path} ctx={ctx} />;
  }
}

/** Ids and ARIA wiring of one control and its message. */
function useWiring(path: Path, ctx: Ctx, extra?: string) {
  const key = pathKey(path);
  const id = `${ctx.idBase}-${key}`;
  const message = ctx.message(key);
  const messageId = `${id}-message`;
  const describedBy = [message ? messageId : undefined, extra].filter(Boolean).join(' ');
  return {
    key,
    id,
    message,
    messageId,
    control: {
      id,
      'aria-invalid': message ? (true as const) : undefined,
      'aria-describedby': describedBy || undefined,
    },
  };
}

function Message({ id, text: body }: Readonly<{ id: string; text: string | null }>) {
  return body ? (
    <p id={id} className="wb-refusal">
      {body}
    </p>
  ) : null;
}

interface ShellProps {
  readonly field: ParamField;
  readonly path: Path;
  readonly ctx: Ctx;
  readonly id: string;
  readonly messageId: string;
  readonly message: string | null;
  readonly children: ReactNode;
  readonly aside?: ReactNode;
}

function Shell({
  field,
  path,
  ctx,
  id,
  messageId,
  message,
  children,
  aside,
}: Readonly<ShellProps>) {
  const { t } = useTranslation();
  return (
    <div className="field wb-params__field">
      <label htmlFor={id}>{paramLabel(t, ctx.type, lastKey(pathKey(path)))}</label>
      {field.required && (
        <span className="wb-params__required">{t('workflowBuilder.form.required')}</span>
      )}
      {children}
      {aside}
      <Message id={messageId} text={message} />
    </div>
  );
}

function TextControl({ field, path, ctx }: Readonly<NodeProps>) {
  const { t } = useTranslation();
  const counterId = field.maxLength !== null ? `${ctx.idBase}-${pathKey(path)}-counter` : undefined;
  const noteId =
    ctx.type === 'data_store.set' && pathKey(path) === 'text'
      ? `${ctx.idBase}-text-note`
      : undefined;
  const wiring = useWiring(path, ctx, [noteId, counterId].filter(Boolean).join(' '));
  const stored = getIn(ctx.state.config, path);
  const shown = stored === undefined ? text(field.default) : text(stored);
  const props = {
    ...wiring.control,
    value: shown,
    readOnly: ctx.readOnly,
    'aria-required': field.required || undefined,
    onChange: (event: { target: { value: string } }) =>
      ctx.edit(path, event.target.value === '' ? REMOVE : event.target.value),
  };
  const long = field.maxLength !== null && field.maxLength > LONG_TEXT;
  return (
    <Shell
      field={field}
      path={path}
      ctx={ctx}
      id={wiring.id}
      messageId={wiring.messageId}
      message={wiring.message}
      aside={
        <>
          {counterId !== undefined && (
            <span id={counterId} className="wb-params__counter">
              {t('workflowBuilder.form.counter', { used: codePoints(shown), max: field.maxLength })}
            </span>
          )}
          {noteId !== undefined && (
            <p id={noteId} className="wb-advanced__hint">
              {t('workflowBuilder.form.dataStoreTextCopied')}
            </p>
          )}
        </>
      }
    >
      {long ? (
        <textarea {...props} rows={5} />
      ) : (
        <input {...props} type="text" autoComplete="off" />
      )}
    </Shell>
  );
}

function NumberControl({ field, path, ctx }: Readonly<NodeProps>) {
  const wiring = useWiring(path, ctx);
  const stored = getIn(ctx.state.config, path);
  const typed = ctx.state.raw[wiring.key];
  const shown = typed ?? (stored === undefined ? text(field.default) : text(stored));
  return (
    <Shell
      field={field}
      path={path}
      ctx={ctx}
      id={wiring.id}
      messageId={wiring.messageId}
      message={wiring.message}
    >
      <input
        {...wiring.control}
        type="text"
        inputMode="decimal"
        autoComplete="off"
        value={shown}
        readOnly={ctx.readOnly}
        aria-required={field.required || undefined}
        onChange={(event) => {
          const typedText = event.target.value;
          if (typedText.trim() === '') return ctx.edit(path, REMOVE, typedText);
          const parsed = parseNumberInput(typedText);
          // Text that is not one number is kept as typed, so the wrong-type message names it.
          ctx.edit(path, parsed ?? typedText, typedText);
        }}
        onBlur={() => {
          if (ctx.state.raw[wiring.key] === undefined) return;
          const kept = getIn(ctx.state.config, path);
          ctx.edit(path, kept === undefined ? REMOVE : kept, null);
        }}
      />
    </Shell>
  );
}

function BooleanControl({ field, path, ctx }: Readonly<NodeProps>) {
  const wiring = useWiring(path, ctx);
  const stored = getIn(ctx.state.config, path);
  const on = stored === undefined ? field.default === true : stored === true;
  return (
    <Shell
      field={field}
      path={path}
      ctx={ctx}
      id={wiring.id}
      messageId={wiring.messageId}
      message={wiring.message}
    >
      <input
        {...wiring.control}
        type="checkbox"
        role="switch"
        checked={on}
        disabled={ctx.readOnly}
        onChange={(event) => ctx.edit(path, event.target.checked)}
      />
    </Shell>
  );
}

function ChoiceControl({ field, path, ctx }: Readonly<NodeProps>) {
  const { t } = useTranslation();
  const wiring = useWiring(path, ctx);
  const stored = getIn(ctx.state.config, path);
  const choices = field.choices ?? [];
  const current = stored === undefined || stored === null ? text(field.default) : text(stored);
  const offered = current === '' || choices.includes(current);
  return (
    <Shell
      field={field}
      path={path}
      ctx={ctx}
      id={wiring.id}
      messageId={wiring.messageId}
      message={wiring.message}
    >
      <select
        {...wiring.control}
        value={current}
        disabled={ctx.readOnly}
        aria-required={field.required || undefined}
        onChange={(event) =>
          ctx.edit(path, event.target.value === '' ? REMOVE : event.target.value)
        }
      >
        {(current === '' || !field.required) && (
          <option value="">{t('workflowBuilder.form.choose')}</option>
        )}
        {!offered && (
          <option value={current}>
            {t('workflowBuilder.form.noLongerOffered', { value: current })}
          </option>
        )}
        {choices.map((choice) => (
          <option key={choice} value={choice}>
            {t(`workflowBuilder.paramChoices.${ctx.type}.${choice}`, { defaultValue: choice })}
          </option>
        ))}
      </select>
    </Shell>
  );
}

function JsonControl({ field, path, ctx }: Readonly<NodeProps>) {
  const wiring = useWiring(path, ctx);
  const stored = getIn(ctx.state.config, path);
  const typed = ctx.state.raw[wiring.key];
  const shown = typed ?? (stored === undefined ? '' : (JSON.stringify(stored, null, 2) ?? ''));
  return (
    <Shell
      field={field}
      path={path}
      ctx={ctx}
      id={wiring.id}
      messageId={wiring.messageId}
      message={wiring.message}
    >
      <textarea
        {...wiring.control}
        className="wb-config__text"
        rows={4}
        spellCheck={false}
        value={shown}
        readOnly={ctx.readOnly}
        aria-required={field.required || undefined}
        onChange={(event) => ctx.editJson(path, event.target.value)}
      />
    </Shell>
  );
}

function Group({
  field,
  path,
  ctx,
  children,
}: Readonly<NodeProps & { readonly children: ReactNode }>) {
  const { t } = useTranslation();
  const wiring = useWiring(path, ctx);
  return (
    <fieldset
      className="wb-params__group"
      aria-describedby={wiring.message ? wiring.messageId : undefined}
    >
      <legend>{paramLabel(t, ctx.type, lastKey(wiring.key))}</legend>
      <Message id={wiring.messageId} text={wiring.message} />
      {children}
      {field.required && (
        <span className="wb-params__required">{t('workflowBuilder.form.required')}</span>
      )}
    </fieldset>
  );
}

function ObjectGroup({ field, path, ctx }: Readonly<NodeProps>) {
  return (
    <Group field={field} path={path} ctx={ctx}>
      {field.fields.map((child) => (
        <FieldNode key={child.key} field={child} path={[...path, child.key]} ctx={ctx} />
      ))}
    </Group>
  );
}

function ListGroup({ field, path, ctx }: Readonly<NodeProps>) {
  const { t } = useTranslation();
  const stored = getIn(ctx.state.config, path);
  const items = Array.isArray(stored) ? (stored as unknown[]) : [];
  const withFields = field.fields.length > 0;
  const write = (next: unknown[]) =>
    ctx.edit(path, next.length === 0 && !field.required ? REMOVE : next);
  return (
    <Group field={field} path={path} ctx={ctx}>
      {items.map((item, index) => {
        const number = index + 1;
        const itemPath = [...path, index];
        const remove = (
          <button
            type="button"
            disabled={ctx.readOnly}
            aria-label={t('workflowBuilder.form.removeItem', { n: number })}
            onClick={() => write(items.filter((_, at) => at !== index))}
          >
            {t('workflowBuilder.form.remove')}
          </button>
        );
        if (withFields) {
          return (
            <ObjectListItem
              key={index}
              field={field}
              path={itemPath}
              number={number}
              item={item}
              ctx={ctx}
            >
              {remove}
            </ObjectListItem>
          );
        }
        return (
          <ItemRow key={index} path={itemPath} number={number} ctx={ctx}>
            {remove}
          </ItemRow>
        );
      })}
      <button
        type="button"
        disabled={ctx.readOnly}
        onClick={() => write([...items, withFields ? {} : ''])}
      >
        {t('workflowBuilder.form.addItem')}
      </button>
    </Group>
  );
}

/** A list item with declared object fields; shows a type message when the stored item is not an object. */
function ObjectListItem({
  field,
  path,
  number,
  item,
  ctx,
  children,
}: Readonly<{
  field: ParamField;
  path: Path;
  number: number;
  item: unknown;
  ctx: Ctx;
  children: ReactNode;
}>) {
  const { t } = useTranslation();
  const wiring = useWiring(path, ctx);
  return (
    <fieldset
      className="wb-params__group wb-params__item"
      aria-describedby={wiring.message ? wiring.messageId : undefined}
    >
      <legend>{t('workflowBuilder.form.item', { n: number })}</legend>
      <Message id={wiring.messageId} text={wiring.message} />
      {isRecord(item) &&
        field.fields.map((child) => (
          <FieldNode key={child.key} field={child} path={[...path, child.key]} ctx={ctx} />
        ))}
      {children}
    </fieldset>
  );
}

/** A list item without declared fields: text, or JSON when the stored item is not text. */
function ItemRow({
  path,
  number,
  ctx,
  children,
}: Readonly<{ path: Path; number: number; ctx: Ctx; children: ReactNode }>) {
  const { t } = useTranslation();
  const item = getIn(ctx.state.config, path);
  return (
    <div className="wb-params__row">
      <input
        type="text"
        aria-label={t('workflowBuilder.form.item', { n: number })}
        value={text(item)}
        readOnly={ctx.readOnly}
        autoComplete="off"
        onChange={(event) => {
          const typed = event.target.value;
          if (typeof item === 'string' || item === undefined) return ctx.edit(path, typed);
          ctx.edit(path, tryJson(typed));
        }}
      />
      {children}
    </div>
  );
}

function tryJson(source: string): unknown {
  try {
    return JSON.parse(source);
  } catch {
    return source;
  }
}

interface Row {
  readonly id: number;
  readonly key: string;
  readonly value: string;
  /** The stored value was not text, so it is edited as JSON. */
  readonly json: boolean;
}

function rowsOf(stored: unknown): Row[] {
  if (!isRecord(stored)) return [];
  return Object.entries(stored).map(([key, value], id) => ({
    id,
    key,
    value: text(value),
    json: typeof value !== 'string',
  }));
}

function MapGroup({ field, path, ctx }: Readonly<NodeProps>) {
  const { t } = useTranslation();
  const [rows, setRows] = useState<Row[]>(() => rowsOf(getIn(ctx.state.config, path)));
  const nextId = useRef(rows.length);

  const write = (next: Row[]) => {
    setRows(next);
    if (next.length === 0) return ctx.editMap(path, field.required ? {} : REMOVE, false);
    const hasEmptyKey = next.some((row) => row.key === '');
    ctx.editMap(
      path,
      Object.fromEntries(next.map((row) => [row.key, row.json ? tryJson(row.value) : row.value])),
      hasEmptyKey,
    );
  };
  const change = (id: number, patch: Partial<Row>) =>
    write(rows.map((row) => (row.id === id ? { ...row, ...patch } : row)));

  const mapPrefix = `${ctx.idBase}-${pathKey(path)}`;

  return (
    <Group field={field} path={path} ctx={ctx}>
      {rows.map((row, index) => {
        const emptyKey = row.key === '';
        const keyErrorId = `${mapPrefix}-row-${row.id}-key-error`;
        return (
          <div key={row.id} className="wb-params__row">
            <input
              type="text"
              aria-label={t('workflowBuilder.form.rowKey', { n: index + 1 })}
              value={row.key}
              readOnly={ctx.readOnly}
              autoComplete="off"
              aria-invalid={emptyKey || undefined}
              aria-describedby={emptyKey ? keyErrorId : undefined}
              onChange={(event) => change(row.id, { key: event.target.value })}
            />
            <input
              type="text"
              aria-label={t('workflowBuilder.form.rowValue', { n: index + 1 })}
              value={row.value}
              readOnly={ctx.readOnly}
              autoComplete="off"
              onChange={(event) => change(row.id, { value: event.target.value })}
            />
            <button
              type="button"
              disabled={ctx.readOnly}
              aria-label={t('workflowBuilder.form.removeRow', { n: index + 1 })}
              onClick={() => write(rows.filter((other) => other.id !== row.id))}
            >
              {t('workflowBuilder.form.remove')}
            </button>
            {emptyKey && <Message id={keyErrorId} text={t('workflowBuilder.form.emptyKey')} />}
          </div>
        );
      })}
      <button
        type="button"
        disabled={ctx.readOnly}
        onClick={() => {
          nextId.current += 1;
          write([...rows, { id: nextId.current, key: '', value: '', json: false }]);
        }}
      >
        {t('workflowBuilder.form.addRow')}
      </button>
    </Group>
  );
}
