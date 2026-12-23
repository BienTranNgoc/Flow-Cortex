import {
  useCallback,
  useEffect,
  useId,
  useMemo,
  useRef,
  useState,
  type MutableRefObject,
} from 'react';
import { useTranslation } from 'react-i18next';
import { ApiError } from '@flow-cortex/api-client';
import type {
  ProblemKind,
  StepFiles,
  WorkflowInputField,
  WorkflowStepResponse,
} from '@flow-cortex/api-client';
import { BusyRegion } from '../../app/BusyRegion';
import { Skeleton } from '../../app/Skeleton';
import { useDataStore } from '../workflow/dataStore/useDataStore';
import {
  stepEditBody,
  storedConfig,
  type StepConfig,
  type StepEditBody,
  type StepEditFields,
} from './builderApi';
import {
  fileFaultOf,
  mapRefusal,
  type FieldRefusal,
  type RefusalText,
  type Refusal,
} from './builderErrors';
import { StepPriceLine } from './EstimateText';
import { FieldConflict } from './FieldConflict';
import { slotsOf, type FileEnv } from './fileRefs';
import { FileRefsSection, type FileReport } from './FileRefsSection';
import { InputFieldPicker } from './InputFieldPicker';
import { ParamForm, type ParamFormResult } from './ParamForm';
import { PinControl } from './PinControl';
import { checkConfig } from './paramRules';
import { ProblemLines } from './ProblemLines';
import { ReferencePicker, type PickerStep } from './ReferencePicker';
import { RefusalLine } from './RefusalLine';
import { stepDisplayName, stepTypeLabel } from './stepCatalog';
import { StepConfigJson } from './StepConfigJson';
import { configText, parseConfigText } from './stepConfigText';
import type { StepReader } from './stepReaders';
import { useAutosave, type SaveOutcome } from './useAutosave';
import { useStepTypes } from './useStepTypes';
import type { DraftValues, StepDraft } from './useUnsavedDrafts';
import { useBeforeUnloadGuard } from './useBeforeUnloadGuard';
import { useFieldBaseline } from './useFieldBaseline';
import './WorkflowBuilderPage.css';

type Field = 'name' | 'inputRef' | 'config';

const OWN_FIELDS: ReadonlySet<string> = new Set(['name', 'inputRef', 'config']);
const KEY = 'workflowBuilder.errors.';
const EMPTY_FILES: StepFiles = {
  inputs: [],
  outputs: [],
  source: false,
  remoteSourcesOnly: false,
};

interface StepPanelProps {
  readonly step: WorkflowStepResponse;
  /** The workflow the step belongs to; with it the panel shows the step's estimated credits. */
  readonly workflowId?: string;
  readonly order: number;
  readonly onSave: (stepId: string, body: StepEditBody) => Promise<unknown>;
  readonly onClose: () => void;
  /** Adds a copy of this step right after it. */
  readonly onDuplicate: () => void;
  /** Opens another step's panel, for the readers that block a rename. */
  readonly onSelectStep: (stepId: string) => void;
  /** Refetches the workflow and what hangs off it; typed text is untouched. */
  readonly onReload: () => void;
  /** The server says the viewer is not the owner: the page swaps to its owner-only state with this text. */
  readonly onForbidden: (unsavedText: string) => void;
  readonly readersOf: (stepId: string) => Promise<StepReader[]>;
  /** Called when the server refuses the reference, so a picker can open on it. */
  readonly onReferenceRefused?: () => void;
  /** Every step of the workflow in order, for the reference picker and the duplicate-name fix. */
  readonly steps?: readonly PickerStep[];
  /** The workflow's input form: a step can read one of its answers instead of an earlier step. */
  readonly inputFields?: readonly WorkflowInputField[] | undefined;
  /** What the graph read reports for this step. */
  readonly problems?: readonly ProblemKind[];
  /** Moves the editor to another step's name field, for a name more than one step carries. */
  readonly onFocusStepName?: (stepId: string) => void;
  /**
   * Filled with a function that sends the pending change at once, for Ctrl/Cmd+S and publish. It
   * resolves when the write has been answered and rejects when it was refused or failed.
   */
  readonly flushRef?: MutableRefObject<(() => Promise<void>) | null>;
  /** Kept true while the panel holds typed text no write has carried yet. */
  readonly dirtyRef?: MutableRefObject<boolean>;
  /** Told of the write a closing panel still sends behind its request in flight. */
  readonly onDetached?: ((done: Promise<unknown>) => void) | undefined;
  /** What the page kept of an earlier panel for this step: typed values no write carried, and the refusal. */
  readonly draft?: StepDraft | undefined;
  /** The panel closed: the typed values it leaves behind, or `null` when none differ from the stored ones. */
  readonly onLeave?: ((stepId: string, values: DraftValues | null) => void) | undefined;
}

// The head of `{step:HEAD...}`: an order or a name, up to the path or the closing brace.
const REFERENCE_HEAD = /^\{step:([^.[\]{}]*)/;

/** Keys the form never draws as a field: the file-reference list (P2b) and the pins (P3). */
const UNDRAWN = new Set(['outputInputs', 'model', 'tier']);

/** Whether the form has a control or a message for a server path: its top-level key is a drawn field. */
const isDrawn = (path: string, declared: ReadonlySet<string>) => {
  const key = path.split(/[.[]/)[0] ?? path;
  return declared.has(key) && !UNDRAWN.has(key);
};

/** Name, input reference and raw settings of one step; Save sends only what changed. */
export function StepPanel({
  step,
  workflowId,
  order,
  onSave,
  onClose,
  onDuplicate,
  onSelectStep,
  onReload,
  onForbidden,
  readersOf,
  onReferenceRefused,
  steps = [],
  inputFields,
  problems = [],
  onFocusStepName,
  flushRef,
  dirtyRef,
  onDetached,
  draft,
  onLeave,
}: Readonly<StepPanelProps>) {
  const { t } = useTranslation();
  const headingId = useId();
  const nameId = useId();
  const refId = useId();
  const noticeRef = useRef<HTMLDivElement>(null);
  const nameRef = useRef<HTMLInputElement>(null);
  const refRef = useRef<HTMLInputElement>(null);
  const configRef = useRef<HTMLTextAreaElement>(null);
  const formRef = useRef<HTMLDivElement>(null);
  const lastBody = useRef<StepEditBody | null>(null);

  // Without the list the picker still offers the steps, and a key can be typed.
  const store = useDataStore(workflowId ?? '', Boolean(workflowId));
  const dataKeys = useMemo(
    () => (store.data?.entries ?? []).flatMap((entry) => entry.key ?? []).sort(),
    [store.data],
  );
  // A file is left out: only the first step receives it, and no step reads it as text.
  const formFields = useMemo(
    () => (inputFields ?? []).filter((field) => field.type !== 'file'),
    [inputFields],
  );

  const storedName = step.name ?? '';
  const storedRef = step.inputRef ?? '';
  const storedText = configText(storedConfig(step));
  const [name, setName] = useState(draft?.values.name ?? storedName);
  const [inputRef, setInputRef] = useState(draft?.values.inputRef ?? storedRef);
  const [text, setText] = useState(draft?.values.config ?? storedText);
  // The form restarts from the text whenever the text changes from outside it (Advanced, a conflict).
  const [formEpoch, setFormEpoch] = useState(0);
  // A form field holds a value the server would refuse: nothing is sent until it is fixed.
  const [formBad, setFormBad] = useState(false);
  const [fileReport, setFileReport] = useState<FileReport | null>(null);
  const [advancedOpen, setAdvancedOpen] = useState(false);
  const [refusal, setRefusal] = useState<Refusal | null>(draft?.refusal ?? null);
  const [readers, setReaders] = useState<StepReader[]>([]);
  const [gone, setGone] = useState(false);
  const [sessionLost, setSessionLost] = useState(false);
  const [pickerOpen, setPickerOpen] = useState(false);

  const stepTypes = useStepTypes();
  const entry = stepTypes.lookup(step.type);
  const schema = entry?.schema.declared ? entry.schema : undefined;
  const hasSlots = slotsOf(entry?.files).length > 0;
  const fileEnv = useMemo<FileEnv>(
    () => ({
      files: entry?.files ?? EMPTY_FILES,
      order,
      steps: steps.map((item) => ({ order: item.order, name: item.name, type: item.type })),
      filesOf: (type) => stepTypes.lookup(type)?.files,
    }),
    [entry?.files, order, steps, stepTypes],
  );
  let settingsView: 'form' | 'pending' | 'failed' | 'json' = 'json';
  if (schema) settingsView = 'form';
  else if (stepTypes.isPending) settingsView = 'pending';
  else if (stepTypes.isError) settingsView = 'failed';

  /** A change of the text that did not come from the form: the form starts over from it. */
  const setTextFromOutside = useCallback((next: string) => {
    setText(next);
    setFormBad(false);
    setFileReport(null);
    setFormEpoch((epoch) => epoch + 1);
  }, []);
  const onFormChange = ({ ok, value }: ParamFormResult) => {
    const next: StepConfig = { ...value };
    if (hasSlots) {
      if (lastParsed.current.outputInputs !== undefined) {
        next.outputInputs = lastParsed.current.outputInputs;
      } else {
        delete next.outputInputs;
      }
    }
    setText(configText(next));
    setFormBad(!ok);
  };
  /** A pin change rewrites the text and restarts the form from it, so a later form edit cannot bring the old pin back. */
  const onPinChange = (next: StepConfig) => setTextFromOutside(configText(next));
  const onFileChange = useCallback((report: FileReport) => {
    setFileReport(report);
    if (!report.touched) return;
    const next: StepConfig = { ...lastParsed.current };
    if (report.list !== undefined) next.outputInputs = report.list;
    else delete next.outputInputs;
    setText(configText(next));
  }, []);

  const parsed = parseConfigText(text);
  // The form starts from the last text that parsed, so half-typed JSON in Advanced does not blank it.
  const lastParsed = useRef<StepConfig>({});
  if (parsed.ok) lastParsed.current = parsed.value;
  // Compared in the form the server stores, so a compact or padded entry is not a conflict once saved.
  const typedConfig = parsed.ok ? configText(parsed.value) : text;
  // Derived from the config itself, so it holds however the text arrived (form, Advanced, a kept
  // draft). A config that is still the stored one is not sent, so it never blocks the other fields.
  const configInvalid =
    schema !== undefined &&
    parsed.ok &&
    typedConfig !== storedText &&
    checkConfig(schema.fields, parsed.value, schema.closed).some(
      (fault) => !fault.path.startsWith('outputInputs'),
    );
  const storedOutputInputs = storedConfig(step)?.outputInputs;
  const hasStoredOutputInputs = Array.isArray(storedOutputInputs) && storedOutputInputs.length > 0;
  const filesBad =
    hasSlots &&
    fileReport !== null &&
    !fileReport.ok &&
    (fileReport.touched || !hasStoredOutputInputs);
  const configOk = parsed.ok && !formBad && !configInvalid && !filesBad;
  const nameConflict = useFieldBaseline(storedName, name.trim(), setName);
  const refConflict = useFieldBaseline(storedRef, inputRef.trim(), setInputRef);
  const configConflict = useFieldBaseline(storedText, typedConfig, setTextFromOutside);
  const conflicted = Boolean(
    nameConflict.conflict !== null ||
    refConflict.conflict !== null ||
    configConflict.conflict !== null,
  );

  const unsent =
    name.trim() !== storedName ||
    inputRef.trim() !== storedRef ||
    typedConfig !== storedText ||
    formBad ||
    (filesBad && fileReport?.touched === true);
  useBeforeUnloadGuard(unsent);

  const unsavedText = () =>
    [
      name.trim() !== storedName && `${t('workflowBuilder.panel.name')}: ${name}`,
      inputRef.trim() !== storedRef && `${t('workflowBuilder.panel.inputRef')}: ${inputRef}`,
      typedConfig !== storedText && `${t('workflowBuilder.panel.config')}:\n${text}`,
    ]
      .filter(Boolean)
      .join('\n\n');

  /** The fields whose typed text differs from the stored one, as typed. */
  const leftBehind = (): DraftValues => ({
    ...(name.trim() !== storedName && { name: name.trim() }),
    ...(inputRef.trim() !== storedRef && { inputRef: inputRef.trim() }),
    ...(typedConfig !== storedText && { config: text }),
  });

  const fail = (body: StepEditBody, error: unknown): SaveOutcome => {
    if (error instanceof ApiError && error.status === 401) {
      // The shell starts the sign-in; nothing more is sent and the typed text stays on screen.
      setSessionLost(true);
      return 'failed';
    }
    if (error instanceof ApiError && error.status === 403) {
      onForbidden(unsavedText());
      return 'failed';
    }
    const next = mapRefusal(body.name === undefined ? 'editStep' : 'renameStep', error);
    setRefusal(next);
    if (next.key === `${KEY}stepGone`) setGone(true);
    if (next.key === `${KEY}referenceInvalid`) onReferenceRefused?.();
    if (next.key === `${KEY}nameReferenced`) {
      setName(storedName);
      if (step.id) void readersOf(step.id).then(setReaders);
    }
    return next.fields.some(isOwnField) || next.key === `${KEY}nameReferenced`
      ? 'rejected'
      : 'failed';
  };

  const send = async (body: StepEditBody): Promise<SaveOutcome> => {
    if (!step.id) return 'failed';
    lastBody.current = body;
    setRefusal(null);
    setReaders([]);
    try {
      await onSave(step.id, body);
      return 'ok';
    } catch (error) {
      return fail(body, error);
    }
  };

  /** The changed keys of every field, or of `only` when one conflicting field is settled. */
  const changedBody = (only?: Field): StepEditBody | null => {
    if (!configOk || !parsed.ok) return null;
    const next: StepEditFields = {};
    if (!only || only === 'name') next.name = name.trim();
    if (!only || only === 'inputRef') next.inputRef = inputRef.trim();
    if (!only || only === 'config') next.config = parsed.value;
    return stepEditBody(
      { name: storedName, inputRef: storedRef, config: storedConfig(step) ?? {} },
      next,
    );
  };

  const sendChanged = (only?: Field): Promise<SaveOutcome> => {
    const body = changedBody(only);
    return body ? send(body) : Promise.resolve('ok');
  };

  const resend = (): Promise<SaveOutcome> => {
    const body = lastBody.current;
    return body ? send(body) : Promise.resolve('ok');
  };

  // Invalid JSON, an open conflict, a lost session or a vanished step is never sent.
  const autosave = useAutosave({
    dirty: unsent,
    valid: configOk && !conflicted && !sessionLost && !gone,
    signature: JSON.stringify([name, inputRef, text, formBad, filesBad]),
    send: sendChanged,
    resend,
    onDetached,
    onLeave: (state) => onLeave?.(step.id ?? '', state === 'clean' ? null : leftBehind()),
  });
  const saving = autosave.saving;
  const flushNow = autosave.flush;
  const settleNow = autosave.settle;

  /** Settles one conflicting field with the typed text. */
  const save = (only: Field) => {
    if (!configOk || saving || sessionLost || gone) return;
    void autosave.submit(() => sendChanged(only));
  };

  useEffect(() => {
    if (!flushRef) return;
    flushRef.current = settleNow;
    return () => {
      flushRef.current = null;
    };
  }, [flushRef, settleNow]);

  useEffect(() => {
    if (!dirtyRef) return;
    dirtyRef.current = unsent;
    return () => {
      dirtyRef.current = false;
    };
  }, [dirtyRef, unsent]);

  const fieldRefusal = (field: Field): RefusalText | undefined =>
    refusal?.fields.find((entry) => entry.field === field) ??
    (field === 'name' && refusal?.key === `${KEY}nameReferenced` ? refusal : undefined);
  const nameRefusal = fieldRefusal('name');
  const refRefusal = fieldRefusal('inputRef');
  const configRefusal = fieldRefusal('config');

  // With the form, a rule line of this step goes under the field it names; the other config
  // refusals go above the form, except the plain "not an object" one, which belongs to Advanced.
  const declaredKeys = new Set(schema?.fields.map((field) => field.key));
  const configEntries =
    settingsView === 'form'
      ? (refusal?.fields.filter(
          (item) =>
            item.field === 'config' ||
            (hasSlots && item.field === 'type' && fileFaultOf(item) !== null),
        ) ?? [])
      : [];
  const isPlacedParam = (item: FieldRefusal) =>
    item.field === 'config' &&
    item.configFault !== undefined &&
    item.order === order &&
    isDrawn(item.configFault.path, declaredKeys);
  const isPlacedFile = (item: FieldRefusal) =>
    hasSlots && item.order === order && fileFaultOf(item) !== null;
  const placed = configEntries.filter(isPlacedParam);
  const placedFiles = configEntries.filter(isPlacedFile);
  const serverFaults = placed.flatMap((item) => item.configFault ?? []);
  const fileFaults = placedFiles.flatMap((item) => fileFaultOf(item) ?? []);
  const unplaced = configEntries.find((item) => !isPlacedParam(item) && !isPlacedFile(item));
  const notObject = unplaced?.key === `${KEY}configNotObject`;
  const aboveForm = notObject ? undefined : unplaced;
  const jsonRefusal = settingsView === 'form' ? (notObject ? unplaced : undefined) : configRefusal;
  const general =
    gone ||
    nameRefusal ||
    refRefusal ||
    configRefusal ||
    placedFiles.length > 0 ||
    refusal?.fields.some(isOwnField)
      ? null
      : refusal;
  // A problem the member can only fix in the JSON opens Advanced by itself.
  const advancedShown =
    advancedOpen || !parsed.ok || jsonRefusal !== undefined || configConflict.conflict !== null;

  // Focus follows the refusal: the notice for a vanished step, else the field it concerns.
  useEffect(() => {
    if (!refusal) return;
    if (gone) noticeRef.current?.focus();
    else if (nameRefusal) nameRef.current?.focus();
    else if (refRefusal) refRef.current?.focus();
    else if (placed.length > 0 || fileFaults.length > 0) {
      formRef.current?.querySelector<HTMLElement>('[aria-invalid="true"]')?.focus();
    } else if (configRefusal) configRef.current?.focus();
    // Only a new refusal moves focus, never a re-render of the same one.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [refusal, gone]);

  const openPicker = () => {
    refRef.current?.focus();
    setPickerOpen(true);
  };

  const fixProblem = (kind: ProblemKind) => {
    if (kind === 'MALFORMED') {
      refRef.current?.focus();
    } else if (kind === 'AMBIGUOUS_NAME') {
      const head = REFERENCE_HEAD.exec(storedRef)?.[1]?.trim();
      const first = steps.find((other) => other.name?.trim() === head);
      if (first?.id === step.id) nameRef.current?.focus();
      else if (first) onFocusStepName?.(first.id);
    } else {
      openPicker();
    }
  };

  const configJson = (
    <StepConfigJson
      text={text}
      onChange={setTextFromOutside}
      problem={parsed.ok ? null : parsed.problem}
      refusal={jsonRefusal}
      fieldRef={configRef}
      readOnly={gone}
      conflictId={configConflict.conflict !== null ? `${headingId}-config-conflict` : undefined}
    >
      {configConflict.conflict !== null && (
        <FieldConflict
          id={`${headingId}-config-conflict`}
          theirs={configConflict.conflict}
          onKeepMine={() => {
            configConflict.keepMine();
            save('config');
          }}
          onUseTheirs={configConflict.useTheirs}
        />
      )}
    </StepConfigJson>
  );

  const describe = (error: boolean, errorId: string, conflictId: string, conflict: boolean) =>
    [error ? errorId : undefined, conflict ? conflictId : undefined].filter(Boolean).join(' ') ||
    undefined;

  return (
    <section className="wb-panel" aria-labelledby={headingId} onBlur={() => flushNow()}>
      <div className="wb-panel__head">
        <h2 id={headingId} className="wb-panel__title">
          {t('workflowBuilder.panel.heading', { order })}
          <span className="wb-panel__type">{stepTypeLabel(t, step.type ?? '')}</span>
        </h2>
        <span className="wb-panel__head-actions">
          <button type="button" onClick={onDuplicate}>
            {t('workflowBuilder.panel.duplicate')}
          </button>
          <button type="button" onClick={onClose}>
            {t('workflowBuilder.panel.close')}
          </button>
        </span>
      </div>
      {gone && (
        <div ref={noticeRef} tabIndex={-1}>
          <RefusalLine refusal={refusal} />
        </div>
      )}
      <RefusalLine refusal={general} onReload={onReload} />
      <div className="field">
        <label htmlFor={nameId}>{t('workflowBuilder.panel.name')}</label>
        <input
          id={nameId}
          ref={nameRef}
          data-panel-name=""
          value={name}
          readOnly={gone}
          onChange={(event) => setName(event.target.value)}
          aria-invalid={nameRefusal ? true : undefined}
          aria-describedby={describe(
            Boolean(nameRefusal),
            `${nameId}-error`,
            `${nameId}-conflict`,
            nameConflict.conflict !== null,
          )}
          autoComplete="off"
        />
        <RefusalLine refusal={nameRefusal} id={`${nameId}-error`} />
        {readers.length > 0 && (
          <div className="wb-name-readers">
            {t('workflowBuilder.readers.readBy')}
            <ul className="wb-name-readers">
              {readers.map((reader) => (
                <li key={reader.id}>
                  <button type="button" onClick={() => onSelectStep(reader.id)}>
                    {t('workflowBuilder.readers.row', {
                      order: reader.order,
                      name: stepDisplayName(t, reader),
                    })}
                  </button>
                </li>
              ))}
            </ul>
          </div>
        )}
        {nameConflict.conflict !== null && (
          <FieldConflict
            id={`${nameId}-conflict`}
            theirs={nameConflict.conflict}
            onKeepMine={() => {
              nameConflict.keepMine();
              save('name');
            }}
            onUseTheirs={nameConflict.useTheirs}
          />
        )}
      </div>
      <ProblemLines problems={problems} inputRef={storedRef} onFix={fixProblem} />
      <div className="field">
        <label htmlFor={refId}>{t('workflowBuilder.panel.inputRef')}</label>
        <ReferencePicker
          id={refId}
          fieldRef={refRef}
          value={inputRef}
          onChange={setInputRef}
          steps={steps}
          dataKeys={dataKeys}
          formFields={formFields}
          order={order}
          open={pickerOpen}
          onOpenChange={setPickerOpen}
          readOnly={gone}
          invalid={Boolean(refRefusal)}
          describedBy={describe(
            Boolean(refRefusal),
            `${refId}-error`,
            `${refId}-conflict`,
            refConflict.conflict !== null,
          )}
        />
        <RefusalLine refusal={refRefusal} id={`${refId}-error`} />
        {(order > 1 || dataKeys.length > 0 || formFields.length > 0) && (
          <button type="button" disabled={gone} onClick={openPicker}>
            {t('workflowBuilder.readsFrom.open')}
          </button>
        )}
        <InputFieldPicker
          fields={inputFields}
          inputRef={inputRef}
          disabled={gone}
          onChange={setInputRef}
        />
        {refConflict.conflict !== null && (
          <FieldConflict
            id={`${refId}-conflict`}
            theirs={refConflict.conflict}
            onKeepMine={() => {
              refConflict.keepMine();
              save('inputRef');
            }}
            onUseTheirs={refConflict.useTheirs}
          />
        )}
      </div>
      {entry && settingsView !== 'pending' && (
        <PinControl
          entry={entry}
          config={lastParsed.current}
          readOnly={gone}
          onChange={onPinChange}
        />
      )}
      {workflowId && step.id && (
        <StepPriceLine workflowId={workflowId} stepId={step.id} type={step.type ?? ''} />
      )}
      {step.type?.endsWith('.deliver') && (
        <p className="wb-params__none">{t('workflowBuilder.form.deliveryOwnRuns')}</p>
      )}
      {settingsView === 'pending' && (
        <BusyRegion label={t('workflowBuilder.form.loading')}>
          <Skeleton shape="row" count={3} />
        </BusyRegion>
      )}
      {settingsView === 'failed' && (
        <div role="alert" className="wb-refusal-row">
          <p className="wb-refusal">{t('workflowBuilder.form.catalogFailed')}</p>
          <button type="button" onClick={() => void stepTypes.refetch()}>
            {t('workflowBuilder.form.catalogRetry')}
          </button>
        </div>
      )}
      {settingsView === 'form' && schema && (
        <div ref={formRef} className="wb-params-region">
          <RefusalLine refusal={aboveForm} />
          {!hasSlots &&
            schema.fields.length === 0 &&
            Object.keys(lastParsed.current).length === 0 && (
              <p className="wb-params__none">{t('workflowBuilder.form.noSettings')}</p>
            )}
          {hasSlots && (
            <FileRefsSection
              key={`files-${formEpoch}`}
              env={fileEnv}
              stored={lastParsed.current.outputInputs}
              preselect={false}
              revealAll
              faults={fileFaults}
              onChange={onFileChange}
              readOnly={gone}
            />
          )}
          <ParamForm
            key={`form-${formEpoch}`}
            type={step.type ?? ''}
            fields={schema.fields}
            closed={schema.closed}
            config={lastParsed.current}
            onChange={onFormChange}
            serverFaults={serverFaults}
            revealAll
            showOther
            requiredOnly={false}
            readOnly={gone}
          />
        </div>
      )}
      {settingsView === 'form' || settingsView === 'json' ? (
        <details
          className="wb-advanced"
          open={settingsView === 'json' || advancedShown}
          onToggle={(event) => {
            if (settingsView === 'form') setAdvancedOpen(event.currentTarget.open);
          }}
        >
          <summary>{t('workflowBuilder.form.advanced')}</summary>
          {settingsView === 'form' && (
            <p className="wb-advanced__hint">{t('workflowBuilder.form.advancedHint')}</p>
          )}
          {configJson}
        </details>
      ) : (
        configJson
      )}
      <div className="wb-dialog__actions">
        <p role="status" aria-live="polite" className="wb-save-status">
          {t(`workflowBuilder.autosave.${autosave.status}`)}
        </p>
        {autosave.status === 'failed' && (
          <button type="button" onClick={autosave.retry}>
            {t('workflowBuilder.autosave.retry')}
          </button>
        )}
        <button
          type="button"
          disabled={!configOk || saving || conflicted || sessionLost || gone}
          aria-busy={saving || undefined}
          onClick={() => flushNow(true)}
        >
          {saving ? t('workflowBuilder.panel.saving') : t('workflowBuilder.panel.save')}
        </button>
      </div>
    </section>
  );
}

function isOwnField(entry: { field: string }) {
  return OWN_FIELDS.has(entry.field);
}
