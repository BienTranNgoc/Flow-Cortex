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
  /** One-based order of the step whose reference is edited. */
  readonly order: number;
  readonly open: boolean;
  readonly onOpenChange: (open: boolean) => void;
  readonly fieldRef: RefObject<HTMLInputElement>;
  readonly readOnly?: boolean;
  readonly invalid?: boolean;
  readonly describedBy?: string | undefined;
}

// An `@` and what follows it up to the caret, the part a choice replaces.
const TRIGGER = /@([^\s@{}]*)$/;

/**
 * The input-reference field as an ARIA 1.2 combobox: `@`, or the "Reads from" button, lists the
 * steps before this one nearest first. Whatever follows the chosen head is typed freely, since step
 * types publish no declared outputs to suggest.
 */
export function ReferencePicker({
  id,
  value,
  onChange,
  steps,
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
    () =>
      earlier.filter(
        (step) =>
          needle === '' ||
          (step.name ?? '').toLocaleLowerCase().includes(needle) ||
          String(step.order).includes(needle) ||
          stepTypeLabel(t, step.type ?? '')
            .toLocaleLowerCase()
            .includes(needle),
      ),
    [earlier, needle, t],
  );

  // Puts the caret before the closing brace once the chosen text is in the field.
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

  const choose = (step: PickerStep) => {
    const text = referenceText(step.order, steps);
    const start = anchor ?? 0;
    const end = anchor === null ? value.length : anchor + 1 + query.length;
    caret.current = start + text.length - 1;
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

  const optionId = (step: PickerStep) => `${listId}-${step.id}`;
  const activeStep = options[active];
  const shown = open && !readOnly;
  const noMatch = options.length === 0;
  let status = '';
  if (shown && earlier.length > 0) {
    status = noMatch
      ? t('workflowBuilder.picker.noMatch')
      : t('workflowBuilder.picker.results', { count: options.length });
  }
  const emptyText = t(
    earlier.length === 0 ? 'workflowBuilder.picker.none' : 'workflowBuilder.picker.noMatch',
  );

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
        aria-activedescendant={shown && activeStep ? optionId(activeStep) : undefined}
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
            aria-label={t('workflowBuilder.picker.label')}
            className="wb-picker"
          >
            {options.map((step, index) => (
              // Keys normally stay in the field (aria-activedescendant); the Enter and Space handler serves a
              // technology that moves focus to the option itself, so an option never acts on a click alone.
              <li
                key={step.id}
                id={optionId(step)}
                role="option"
                aria-selected={index === active}
                className="wb-picker__option"
                // Keeps focus in the field so the blur handler does not close the list first.
                onMouseDown={(event) => event.preventDefault()}
                onClick={() => choose(step)}
                onKeyDown={(event) => {
                  if (event.key !== 'Enter' && event.key !== ' ') return;
                  event.preventDefault();
                  choose(step);
                }}
              >
                {optionText(t, step)}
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
