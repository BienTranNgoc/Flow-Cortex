import { useEffect, useId, useMemo, useRef, useState } from 'react';
import type { TFunction } from 'i18next';
import { useTranslation } from 'react-i18next';
import type { StepFileSlot } from '@flow-cortex/api-client';
import {
  canAdd,
  canRemove,
  candidatesFor,
  emptyRequired,
  initialModel,
  listOf,
  modelFromStored,
  pickState,
  placeFault,
  slotsOf,
  unreachableSlots,
  withAdded,
  withoutRow,
  withPick,
  type Candidate,
  type EarlierStep,
  type FileEnv,
  type FileFault,
  type FileModel,
  type Pick,
} from './fileRefs';
import { faultText } from './paramLabels';
import { stepDisplayName } from './stepCatalog';

export interface FileReport {
  readonly list: unknown[] | undefined;
  readonly ok: boolean;
  readonly missingSource: boolean;
  readonly touched: boolean;
}

export interface FileRefsSectionProps {
  readonly env: FileEnv;
  readonly stored?: unknown;
  readonly preselect: boolean;
  readonly revealAll: boolean;
  readonly faults: readonly FileFault[];
  readonly describeId?: string | undefined;
  readonly onChange: (report: FileReport) => void;
  readonly readOnly?: boolean | undefined;
}

const FILE_FAULT_CODES = new Set([
  'FORWARD_READ',
  'DUPLICATE_KEY',
  'UNDECLARED_FILE',
  'NEEDS_EARLIER_FILE',
  'INLINE_READS',
  'GENERIC',
]);

const KNOWN_KINDS = new Set(['image', 'video', 'audio']);

const encodePick = (pick: Pick | null): string =>
  pick ? `${pick.stepOrder}:${pick.outputName}` : '';

function decodePick(raw: string): Pick | null {
  if (raw === '') return null;
  const sep = raw.indexOf(':');
  if (sep <= 0) return null;
  const stepOrder = Number(raw.slice(0, sep));
  const outputName = raw.slice(sep + 1);
  if (!Number.isInteger(stepOrder) || outputName === '') return null;
  return { stepOrder, outputName };
}

function fileFaultText(t: TFunction, fault: FileFault): string {
  if (FILE_FAULT_CODES.has(fault.code)) {
    return t(`workflowBuilder.fileRefs.faults.${fault.code}`, fault.params);
  }
  return faultText(t, '', { code: fault.code, params: fault.params });
}

function missingSourceKey(slot: StepFileSlot): string {
  const only = slot.kinds.length === 1 ? slot.kinds[0] : undefined;
  return only && KNOWN_KINDS.has(only)
    ? `workflowBuilder.fileRefs.missingSource.${only}`
    : 'workflowBuilder.fileRefs.missingSource.any';
}

function groupByStep(
  candidates: readonly Candidate[],
): { step: EarlierStep; items: Candidate[] }[] {
  const groups = new Map<number, { step: EarlierStep; items: Candidate[] }>();
  for (const candidate of candidates) {
    const existing = groups.get(candidate.step.order);
    if (existing) existing.items.push(candidate);
    else groups.set(candidate.step.order, { step: candidate.step, items: [candidate] });
  }
  return [...groups.values()];
}

function extraLabel(t: TFunction, extra: unknown): { key: string; text: string } {
  if (typeof extra === 'object' && extra !== null && !Array.isArray(extra)) {
    const record = extra as Record<string, unknown>;
    const key =
      typeof record['inputKey'] === 'string' && record['inputKey'] !== ''
        ? record['inputKey']
        : '?';
    const order = record['stepOrder'];
    const output = record['outputName'];
    if (typeof order === 'number' && typeof output === 'string') {
      return {
        key,
        text: t('workflowBuilder.fileRefs.extraValue', { key, order, output }),
      };
    }
    return { key, text: `${key}: ${JSON.stringify(extra)}` };
  }
  const text = JSON.stringify(extra);
  return { key: text, text };
}

function initState(
  env: FileEnv,
  stored: unknown,
  preselect: boolean,
): {
  model: FileModel;
  preselected: Set<string>;
} {
  if (stored !== undefined || !preselect) {
    return { model: modelFromStored(env.files, stored), preselected: new Set() };
  }
  const model = initialModel(env);
  const preselected = new Set<string>();
  for (const slot of slotsOf(env.files)) {
    if (!slot.numbered && (model.rows[slot.key]?.[0] ?? null) !== null) {
      preselected.add(slot.key);
    }
  }
  return { model, preselected };
}

export function FileRefsSection({
  env,
  stored,
  preselect,
  revealAll,
  faults,
  describeId,
  onChange,
  readOnly,
}: Readonly<FileRefsSectionProps>) {
  const { t } = useTranslation();
  const baseId = useId();
  const initial = useMemo(() => initState(env, stored, preselect), []); // eslint-disable-line react-hooks/exhaustive-deps
  const [model, setModel] = useState<FileModel>(initial.model);
  const [preselected, setPreselected] = useState<ReadonlySet<string>>(initial.preselected);
  const [touchedRows, setTouchedRows] = useState<ReadonlySet<string>>(() => new Set());
  const [touched, setTouched] = useState(false);

  const onChangeRef = useRef(onChange);
  onChangeRef.current = onChange;
  const lastSignature = useRef<string | null>(null);
  const selectRefs = useRef<Map<string, HTMLSelectElement>>(new Map());
  const addRefs = useRef<Map<string, HTMLButtonElement>>(new Map());
  // index -1: no row is left, focus the slot's Add button
  const pendingFocus = useRef<{ slot: string; index: number } | null>(null);

  const slots = slotsOf(env.files);
  const unreachable = useMemo(() => unreachableSlots(env, model), [env, model]);
  const unreachableSet = useMemo(() => new Set(unreachable), [unreachable]);
  const missingSource = unreachable.length > 0;
  const ok = !missingSource && emptyRequired(env.files, model).length === 0;
  const list = useMemo(() => listOf(env.files, model), [env.files, model]);

  useEffect(() => {
    const report: FileReport = { list, ok, missingSource, touched };
    const signature = JSON.stringify(report);
    if (signature === lastSignature.current) return;
    lastSignature.current = signature;
    onChangeRef.current(report);
  }, [list, ok, missingSource, touched]);

  useEffect(() => {
    const target = pendingFocus.current;
    if (!target) return;
    pendingFocus.current = null;
    if (target.index < 0) addRefs.current.get(target.slot)?.focus();
    else selectRefs.current.get(`${target.slot}:${target.index}`)?.focus();
  });

  const { rowFaults, sectionFaults } = useMemo(() => {
    const byRow = new Map<string, FileFault[]>();
    const unplaced: FileFault[] = [];
    const singleRow = slots.length === 1 && !slots[0]?.numbered ? `${slots[0]?.key ?? ''}:0` : null;
    for (const fault of faults) {
      const origin = placeFault(env.files, model, fault);
      const isRowFault =
        fault.stepOrder !== undefined || fault.inputKey !== undefined || fault.index !== undefined;
      const key = origin
        ? `${origin.slot}:${origin.index}`
        : singleRow && isRowFault
          ? singleRow
          : null;
      if (key) {
        const bucket = byRow.get(key) ?? [];
        bucket.push(fault);
        byRow.set(key, bucket);
      } else {
        unplaced.push(fault);
      }
    }
    return { rowFaults: byRow, sectionFaults: unplaced };
  }, [env.files, model, faults, slots]);

  const choose = (slotKey: string, index: number, raw: string) => {
    setModel((current) => withPick(current, slotKey, index, decodePick(raw)));
    setPreselected((current) => {
      if (!current.has(slotKey)) return current;
      const next = new Set(current);
      next.delete(slotKey);
      return next;
    });
    setTouchedRows((current) => {
      const id = `${slotKey}:${index}`;
      if (current.has(id)) return current;
      const next = new Set(current);
      next.add(id);
      return next;
    });
    setTouched(true);
  };

  const addRow = (slotKey: string) => {
    setModel((current) => withAdded(current, slotKey));
    setTouched(true);
  };

  const removeRow = (slotKey: string, index: number, count: number) => {
    pendingFocus.current = {
      slot: slotKey,
      index: count <= 1 ? -1 : Math.min(index, count - 2),
    };
    setModel((current) => withoutRow(current, slotKey, index));
    setTouched(true);
  };

  const removeExtra = (index: number) => {
    setModel((current) => ({
      ...current,
      extras: current.extras.filter((_, at) => at !== index),
    }));
    setTouched(true);
  };

  if (slots.length === 0) return null;

  const firstUnreachable = unreachable[0];

  return (
    <fieldset className="wb-file-refs">
      <legend>{t('workflowBuilder.fileRefs.legend')}</legend>
      {sectionFaults.map((fault, index) => (
        <p key={`${fault.code}-${index}`} role="alert" className="wb-refusal">
          {fileFaultText(t, fault)}
        </p>
      ))}
      {slots.map((slot) => {
        const slotLabel = t(`workflowBuilder.stepPorts.in.${slot.key}`, { defaultValue: slot.key });
        const requirement = t(
          slot.required ? 'workflowBuilder.fileRefs.required' : 'workflowBuilder.fileRefs.optional',
        );
        const rows = model.rows[slot.key] ?? [null];
        const candidates = candidatesFor(env, slot);
        const groups = groupByStep(candidates);
        const isUnreachable = unreachableSet.has(slot.key);
        const atMax = !canAdd(slot, rows.length);
        const maxId = `${baseId}-${slot.key}-max`;

        return (
          <div key={slot.key} className="wb-file-refs__slot">
            {isUnreachable && (
              <p id={firstUnreachable === slot.key ? describeId : undefined} className="wb-refusal">
                {t(missingSourceKey(slot))}
              </p>
            )}
            {rows.map((pick, index) => {
              const rowKey = `${slot.key}:${index}`;
              const selectId = `${baseId}-${slot.key}-${index}`;
              const errorId = `${selectId}-error`;
              const rowName = slot.numbered
                ? t('workflowBuilder.fileRefs.numberedSlot', { slot: slotLabel, n: index + 1 })
                : slotLabel;
              const fullLabel = t('workflowBuilder.fileRefs.slotLabel', {
                slot: rowName,
                requirement,
              });
              const value = encodePick(pick);
              const inCandidates =
                pick !== null &&
                candidates.some(
                  (c) =>
                    c.pick.stepOrder === pick.stepOrder && c.pick.outputName === pick.outputName,
                );
              const legacyState = pick !== null && !inCandidates ? pickState(env, pick) : null;
              const legacyInvalid = legacyState !== null && legacyState !== 'ok';
              const placed = rowFaults.get(rowKey) ?? [];
              const emptyError =
                slot.required &&
                pick === null &&
                !isUnreachable &&
                (revealAll || touchedRows.has(rowKey));
              const message =
                placed[0] !== undefined
                  ? fileFaultText(t, placed[0])
                  : emptyError
                    ? t('workflowBuilder.fileRefs.chooseFor', { slot: rowName })
                    : null;
              const invalid = placed.length > 0 || legacyInvalid || emptyError;
              const isPreselected = !slot.numbered && preselected.has(slot.key) && pick !== null;

              let legacyText: string | null = null;
              if (pick !== null && legacyState !== null) {
                if (legacyState === 'stale') {
                  legacyText = t('workflowBuilder.fileRefs.stale', { name: pick.outputName });
                } else if (legacyState === 'missing') {
                  legacyText = t('workflowBuilder.fileRefs.missingStep', { order: pick.stepOrder });
                } else if (legacyState === 'later') {
                  legacyText = t('workflowBuilder.fileRefs.laterStep', { order: pick.stepOrder });
                } else {
                  const step = env.steps.find((entry) => entry.order === pick.stepOrder);
                  legacyText = t('workflowBuilder.fileRefs.option', {
                    order: pick.stepOrder,
                    name: step ? stepDisplayName(t, step) : '',
                    output: t(`workflowBuilder.stepPorts.out.${pick.outputName}`, {
                      defaultValue: pick.outputName,
                    }),
                  });
                }
              }

              return (
                <div key={rowKey} className="field wb-file-refs__row">
                  <div className="wb-file-refs__head">
                    <label htmlFor={selectId}>{fullLabel}</label>
                    {isPreselected && (
                      <span className="wb-file-refs__badge">
                        {t('workflowBuilder.fileRefs.preselected')}
                      </span>
                    )}
                  </div>
                  <div className="wb-file-refs__control">
                    <select
                      id={selectId}
                      ref={(node) => {
                        if (node) selectRefs.current.set(rowKey, node);
                        else selectRefs.current.delete(rowKey);
                      }}
                      value={value}
                      disabled={readOnly}
                      aria-invalid={invalid || undefined}
                      aria-describedby={message !== null ? errorId : undefined}
                      onChange={(event) => choose(slot.key, index, event.target.value)}
                    >
                      <option value="">
                        {slot.runUpload
                          ? t('workflowBuilder.fileRefs.runUpload')
                          : t('workflowBuilder.fileRefs.choose')}
                      </option>
                      {legacyText !== null && <option value={value}>{legacyText}</option>}
                      {groups.map((group) => {
                        const stepName = stepDisplayName(t, group.step);
                        return (
                          <optgroup
                            key={group.step.order}
                            label={t('workflowBuilder.fileRefs.stepGroup', {
                              order: group.step.order,
                              name: stepName,
                            })}
                          >
                            {group.items.map((candidate) => {
                              const optionValue = encodePick(candidate.pick);
                              const outputLabel = t(
                                `workflowBuilder.stepPorts.out.${candidate.pick.outputName}`,
                                { defaultValue: candidate.pick.outputName },
                              );
                              return (
                                <option key={optionValue} value={optionValue}>
                                  {t('workflowBuilder.fileRefs.option', {
                                    order: group.step.order,
                                    name: stepName,
                                    output: outputLabel,
                                  })}
                                </option>
                              );
                            })}
                          </optgroup>
                        );
                      })}
                    </select>
                    {slot.numbered && (
                      <button
                        type="button"
                        disabled={readOnly || !canRemove(slot, rows.length)}
                        onClick={() => removeRow(slot.key, index, rows.length)}
                      >
                        {t('workflowBuilder.fileRefs.removeRow', {
                          slot: slotLabel,
                          n: index + 1,
                        })}
                      </button>
                    )}
                  </div>
                  {message !== null && (
                    <p id={errorId} role="alert" className="wb-refusal">
                      {message}
                    </p>
                  )}
                </div>
              );
            })}
            {slot.numbered && (
              <div className="wb-file-refs__actions">
                <button
                  type="button"
                  ref={(node) => {
                    if (node) addRefs.current.set(slot.key, node);
                    else addRefs.current.delete(slot.key);
                  }}
                  disabled={readOnly || atMax}
                  aria-describedby={atMax ? maxId : undefined}
                  onClick={() => addRow(slot.key)}
                >
                  {t('workflowBuilder.fileRefs.add', { slot: slotLabel })}
                </button>
                {atMax && (
                  <span id={maxId} className="wb-file-refs__hint">
                    {t('workflowBuilder.fileRefs.atMost', { max: slot.max })}
                  </span>
                )}
              </div>
            )}
          </div>
        );
      })}
      {model.extras.length > 0 && (
        <div className="wb-file-refs__extras">
          <p className="wb-file-refs__extras-title">{t('workflowBuilder.fileRefs.otherRefs')}</p>
          <ul>
            {model.extras.map((extra, index) => {
              const info = extraLabel(t, extra);
              return (
                <li key={`${info.key}-${index}`} className="wb-file-refs__extra">
                  <span>{info.text}</span>
                  <button
                    type="button"
                    disabled={readOnly}
                    aria-label={t('workflowBuilder.fileRefs.removeExtra', { key: info.key })}
                    onClick={() => removeExtra(index)}
                  >
                    {t('workflowBuilder.form.remove')}
                  </button>
                </li>
              );
            })}
          </ul>
        </div>
      )}
    </fieldset>
  );
}
