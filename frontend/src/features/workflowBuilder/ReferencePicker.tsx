import {
  useEffect,
  useId,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
  type ChangeEvent,
  type KeyboardEvent,
  type RefObject,
} from 'react';
import type { TFunction } from 'i18next';
import { useTranslation } from 'react-i18next';
import type { ProblemKind } from '@flow-cortex/api-client';
import { referenceText, type ReferenceStep } from './referenceText';
import { stepDisplayName, stepTypeLabel } from './stepCatalog';

export interface PickerStep extends ReferenceStep {
  readonly id: string;
  readonly order: number;
  readonly type?: string | undefined;
  /** What the graph read reports for this step, so its row can say so. */
  readonly problems: readonly ProblemKind[];
}

interface ReferencePickerProps {
  readonly id: string;
  readonly value: string;
  readonly onChange: (value: string) => void;
  /** Every step of the workflow in order; the picker lists the ones before `order`. */
  readonly steps: readonly PickerStep[];
  /** Keys of the workflow's data store, listed after the steps. */
  readonly dataKeys?: readonly string[];
  /** One-based order of the step whose reference is edited. */
  readonly order: number;
  readonly open: boolean;
  readonly onOpenChange: (open: boolean) => void;
  readonly fieldRef: RefObject<HTMLInputElement>;
  readonly readOnly?: boolean;
  readonly invalid?: boolean;
  readonly describedBy?: string | undefined;
}

/** One row of the list: an earlier step, or a data-store key. */
type PickerOption =
  | { readonly id: string; readonly step: PickerStep }
  | { readonly id: string; readonly dataKey: string };

const NO_KEYS: readonly string[] = [];

// An `@` and what follows it up to the caret, the part a choice replaces.
const TRIGGER = /@([^\s@{}]*)$/;

/**
 * The input-reference field as an ARIA 1.2 combobox: `@`, or the "Reads from" button, lists the
 * steps before this one nearest first, then the keys of the data store. Whatever follows a chosen
 * step is typed freely, since step types publish no declared outputs to suggest.
 */
export function ReferencePicker({
  id,
  value,
  onChange,
  steps,
  dataKeys = NO_KEYS,
  order,
  open,
  onOpenChange,
  fieldRef,
  readOnly,
  invalid,
  describedBy,
}: Readonly<ReferencePickerProps>) {
  const { t } = useTranslation();
  const listId = useId();
  // Where the `@` sits in the value; null when the button opened the list and a choice replaces all.
  const [anchor, setAnchor] = useState<number | null>(null);
  const [query, setQuery] = useState('');
  const [active, setActive] = useState(-1);
  const caret = useRef<number | null>(null);

  const earlier = useMemo(
    () => steps.filter((step) => step.order < order).sort((a, b) => b.order - a.order),
    [steps, order],
  );
  const needle = query.trim().toLocaleLowerCase();
  const options = useMemo(
    (): PickerOption[] => [
      ...earlier
        .filter(
          (step) =>
            needle === '' ||
            (step.name ?? '').toLocaleLowerCase().includes(needle) ||
            String(step.order).includes(needle) ||
            stepTypeLabel(t, step.type ?? '')
              .toLocaleLowerCase()
              .includes(needle),
        )
        .map((step) => ({ id: step.id, step })),
      ...dataKeys
        .filter((key) => key.toLocaleLowerCase().includes(needle))
        .map((dataKey) => ({ id: `data-${dataKey}`, dataKey })),
    ],
    [earlier, dataKeys, needle, t],
  );
  const offersNothing = earlier.length === 0 && dataKeys.length === 0;

  // Puts the caret where a path would be typed once the chosen text is in the field.
  useLayoutEffect(() => {
    if (caret.current === null) return;
    fieldRef.current?.setSelectionRange(caret.current, caret.current);
    caret.current = null;
  }, [value, fieldRef]);

  const close = () => {
    onOpenChange(false);
    setAnchor(null);
    setQuery('');
    setActive(-1);
  };

  // A list opened from outside (button, problem fix) starts without a trigger and a highlight.
  useEffect(() => {
    if (open) return;
    setAnchor(null);
    setQuery('');
    setActive(-1);
  }, [open]);

  const choose = (option: PickerOption) => {
    const isStep = 'step' in option;
    const text = isStep ? referenceText(option.step.order, steps) : `{data:${option.dataKey}}`;
    const start = anchor ?? 0;
    const end = anchor === null ? value.length : anchor + 1 + query.length;
    // A path may follow a step inside the braces; an entry is always read whole.
    caret.current = start + text.length - (isStep ? 1 : 0);
    onChange(value.slice(0, start) + text + value.slice(end));
    close();
    fieldRef.current?.focus();
  };

  const change = (event: ChangeEvent<HTMLInputElement>) => {
    const next = event.target.value;
    onChange(next);
    const before = next.slice(0, event.target.selectionStart ?? next.length);
    const match = TRIGGER.exec(before);
    if (match) {
      setAnchor(match.index);
      setQuery(match[1] ?? '');
      setActive(-1);
      onOpenChange(true);
    } else if (open) {
      close();
    }
  };

  const keyDown = (event: KeyboardEvent<HTMLInputElement>) => {
    if (!open) return;
    const last = options.length - 1;
    if (event.key === 'Escape') {
      event.preventDefault();
      close();
    } else if (event.key === 'ArrowDown' && last >= 0) {
      event.preventDefault();
      setActive((index) => Math.min(index + 1, last));
    } else if (event.key === 'ArrowUp' && last >= 0) {
      event.preventDefault();
      setActive((index) => Math.max(index - 1, 0));
    } else if (event.key === 'Home' && last >= 0) {
      event.preventDefault();
      setActive(0);
    } else if (event.key === 'End' && last >= 0) {
      event.preventDefault();
      setActive(last);
    } else if (event.key === 'Enter') {
      const chosen = options[active];
      // Enter with nothing highlighted, or no match, writes nothing.
      if (chosen) {
        event.preventDefault();
        choose(chosen);
      }
    }
  };

  const optionId = (option: PickerOption) => `${listId}-${option.id}`;
  const activeOption = options[active];
  const shown = open && !readOnly;
  const noMatch = options.length === 0;
  const noMatchText = t(
    dataKeys.length === 0
      ? 'workflowBuilder.picker.noMatch'
      : 'workflowBuilder.picker.noMatchWithData',
  );
  let status = '';
  if (shown && !offersNothing) {
    status = noMatch ? noMatchText : t('workflowBuilder.picker.results', { count: options.length });
  }
  const emptyText = offersNothing ? t('workflowBuilder.picker.none') : noMatchText;

  return (
    <>
      <input
        id={id}
        ref={fieldRef}
        role="combobox"
        aria-autocomplete="list"
        aria-haspopup="listbox"
        aria-expanded={shown}
        aria-controls={shown ? listId : undefined}
        aria-activedescendant={shown && activeOption ? optionId(activeOption) : undefined}
        value={value}
        readOnly={readOnly}
        onChange={change}
        onKeyDown={keyDown}
        onBlur={() => {
          if (open) close();
        }}
        aria-invalid={invalid ? true : undefined}
        aria-describedby={describedBy}
        autoComplete="off"
        spellCheck={false}
      />
      <p role="status" aria-live="polite" className="visually-hidden">
        {status}
      </p>
      {shown &&
        (noMatch ? (
          <p id={listId} className="wb-picker__empty">
            {emptyText}
          </p>
        ) : (
          <ul
            id={listId}
            role="listbox"
            aria-label={t(
              dataKeys.length === 0
                ? 'workflowBuilder.picker.label'
                : 'workflowBuilder.picker.labelWithData',
            )}
            className="wb-picker"
            // Keys stay in the field (aria-activedescendant); the list only takes the pointer. Choosing on
            // mousedown, with the default prevented, keeps focus in the field so its blur never closes the list first.
            onMouseDown={(event) => {
              event.preventDefault();
              const option = (event.target as HTMLElement).closest<HTMLElement>('[data-index]');
              const picked = options[Number(option?.dataset['index'])];
              if (picked) choose(picked);
            }}
          >
            {options.map((option, index) => (
              <li
                key={option.id}
                id={optionId(option)}
                role="option"
                aria-selected={index === active}
                data-index={index}
                className="wb-picker__option"
              >
                {'step' in option
                  ? optionText(t, option.step)
                  : t('workflowBuilder.picker.dataOption', { key: option.dataKey })}
              </li>
            ))}
          </ul>
        ))}
    </>
  );
}

function optionText(t: TFunction, step: PickerStep): string {
  const text = t('workflowBuilder.picker.option', {
    order: step.order,
    name: stepDisplayName(t, step),
    type: stepTypeLabel(t, step.type ?? ''),
  });
  const problems = step.problems.map((kind) => t(`workflowBuilder.picker.problems.${kind}`));
  return problems.length > 0 ? `${text}, ${problems.join(', ')}` : text;
}
