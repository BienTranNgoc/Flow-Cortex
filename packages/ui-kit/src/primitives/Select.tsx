import * as React from 'react';
import { Combobox as BaseCombobox } from '@base-ui/react/combobox';
import { Select as BaseSelect } from '@base-ui/react/select';
import { cn } from '../lib/cn';

export interface SelectOption {
  value: string;
  label: string;
  disabled?: boolean | undefined;
  description?: string | undefined;
}

export interface SelectProps {
  options: readonly SelectOption[];
  value?: string | null | undefined;
  defaultValue?: string | null | undefined;
  onValueChange?: ((value: string | null) => void) | undefined;
  label?: React.ReactNode;
  placeholder?: string | undefined;
  hint?: React.ReactNode;
  error?: React.ReactNode;
  emptyLabel?: React.ReactNode;
  disabled?: boolean | undefined;
  required?: boolean | undefined;
  readOnly?: boolean | undefined;
  name?: string | undefined;
  id?: string | undefined;
  open?: boolean | undefined;
  defaultOpen?: boolean | undefined;
  onOpenChange?: ((open: boolean) => void) | undefined;
  className?: string | undefined;
  triggerClassName?: string | undefined;
  popupClassName?: string | undefined;
  'aria-label'?: string | undefined;
}

interface ComboboxBaseProps {
  options: readonly SelectOption[];
  label?: React.ReactNode;
  placeholder?: string | undefined;
  hint?: React.ReactNode;
  error?: React.ReactNode;
  emptyLabel: React.ReactNode;
  removeChipLabel?: ((option: SelectOption) => string) | undefined;
  toggleLabel?: string | undefined;
  disabled?: boolean | undefined;
  required?: boolean | undefined;
  readOnly?: boolean | undefined;
  name?: string | undefined;
  id?: string | undefined;
  open?: boolean | undefined;
  defaultOpen?: boolean | undefined;
  onOpenChange?: ((open: boolean) => void) | undefined;
  inputValue?: string | undefined;
  defaultInputValue?: string | undefined;
  onInputValueChange?: ((value: string) => void) | undefined;
  className?: string | undefined;
  popupClassName?: string | undefined;
  'aria-label'?: string | undefined;
}

export interface SingleComboboxProps extends ComboboxBaseProps {
  multiple?: false | undefined;
  value?: string | null | undefined;
  defaultValue?: string | null | undefined;
  onValueChange?: ((value: string | null) => void) | undefined;
}

export interface MultiComboboxProps extends ComboboxBaseProps {
  multiple: true;
  value?: readonly string[] | undefined;
  defaultValue?: readonly string[] | undefined;
  onValueChange?: ((value: string[]) => void) | undefined;
}

export type ComboboxProps = SingleComboboxProps | MultiComboboxProps;

function hasContent(node: React.ReactNode): boolean {
  return node !== undefined && node !== null && node !== false && node !== '';
}

function ChevronDownIcon({ className }: { className?: string | undefined }) {
  return (
    <svg
      viewBox="0 0 16 16"
      fill="none"
      aria-hidden="true"
      className={cn('h-4 w-4 shrink-0', className)}
    >
      <path
        d="M4 6l4 4 4-4"
        stroke="currentColor"
        strokeWidth="1.5"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

function CheckIcon({ className }: { className?: string | undefined }) {
  return (
    <svg
      viewBox="0 0 16 16"
      fill="none"
      aria-hidden="true"
      className={cn('h-3.5 w-3.5 shrink-0', className)}
    >
      <path
        d="M3.5 8.5l3 3 6-6.5"
        stroke="currentColor"
        strokeWidth="1.75"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

function CloseIcon({ className }: { className?: string | undefined }) {
  return (
    <svg
      viewBox="0 0 16 16"
      fill="none"
      aria-hidden="true"
      className={cn('h-3 w-3 shrink-0', className)}
    >
      <path
        d="M4.5 4.5l7 7m0-7l-7 7"
        stroke="currentColor"
        strokeWidth="1.5"
        strokeLinecap="round"
      />
    </svg>
  );
}

const POPUP_CLASS =
  'min-w-[var(--anchor-width)] max-h-64 overflow-y-auto rounded-[var(--radius-md)] border border-card-edge bg-paper-2 p-1 text-ink shadow-lg outline-none';

const ITEM_CLASS =
  'flex cursor-pointer select-none items-center justify-between gap-2 rounded-[var(--radius-sm)] px-2.5 py-2 text-[length:var(--fs-sm)] text-ink outline-none transition-colors duration-[var(--dur-quick)] data-[highlighted]:bg-chrome-hover data-[selected]:font-medium data-[disabled]:cursor-not-allowed data-[disabled]:text-ink-4';

function FieldMessages({
  error,
  errorId,
  hint,
  hintId,
}: {
  error?: React.ReactNode;
  errorId?: string | undefined;
  hint?: React.ReactNode;
  hintId?: string | undefined;
}) {
  const showError = hasContent(error);
  const showHint = hasContent(hint);
  if (!showError && !showHint) return null;

  return (
    <div className="space-y-0.5 text-[length:var(--fs-xs)] leading-normal">
      {showError ? (
        <p id={errorId} role="alert" className="text-red">
          {error}
        </p>
      ) : null}
      {showHint ? (
        <p id={hintId} className="text-ink-4">
          {hint}
        </p>
      ) : null}
    </div>
  );
}

export function Select({
  options,
  value,
  defaultValue,
  onValueChange,
  label,
  placeholder,
  hint,
  error,
  emptyLabel,
  disabled = false,
  required = false,
  readOnly = false,
  name,
  id,
  open,
  defaultOpen,
  onOpenChange,
  className,
  triggerClassName,
  popupClassName,
  'aria-label': ariaLabel,
}: SelectProps): React.ReactElement {
  const generatedId = React.useId();
  const fieldId = id ?? generatedId;
  const hasError = hasContent(error);
  const errorId = hasError ? `${fieldId}-error` : undefined;
  const hintId = hasContent(hint) ? `${fieldId}-hint` : undefined;
  const describedBy = [errorId, hintId].filter(Boolean).join(' ') || undefined;

  const itemsMap = React.useMemo(
    () => Object.fromEntries(options.map((opt) => [opt.value, opt.label])),
    [options],
  );

  return (
    <div className={cn('flex flex-col gap-1.5', className)}>
      <BaseSelect.Root<string>
        id={fieldId}
        items={itemsMap}
        disabled={disabled}
        required={required}
        readOnly={readOnly}
        {...(name !== undefined ? { name } : {})}
        {...(value !== undefined ? { value } : {})}
        {...(defaultValue !== undefined ? { defaultValue } : {})}
        {...(open !== undefined ? { open } : {})}
        {...(defaultOpen !== undefined ? { defaultOpen } : {})}
        {...(onValueChange !== undefined
          ? { onValueChange: (next) => onValueChange(next) }
          : {})}
        {...(onOpenChange !== undefined
          ? { onOpenChange: (nextOpen) => onOpenChange(nextOpen) }
          : {})}
      >
        {hasContent(label) ? (
          <BaseSelect.Label className="text-[length:var(--fs-sm)] font-medium text-ink">
            {label}
          </BaseSelect.Label>
        ) : null}
        <BaseSelect.Trigger
          {...(ariaLabel !== undefined ? { 'aria-label': ariaLabel } : {})}
          {...(hasError ? { 'aria-invalid': true as const } : {})}
          {...(describedBy !== undefined ? { 'aria-describedby': describedBy } : {})}
          className={cn(
            'flex h-[var(--control-h)] w-full cursor-pointer items-center justify-between gap-2 rounded-[var(--radius-md)] border px-3 text-left text-[length:var(--fs-input)] transition-colors duration-[var(--dur-quick)]',
            'focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-primary',
            disabled
              ? 'cursor-not-allowed border-border-subtle bg-paper-3 text-ink-4'
              : hasError
                ? 'border-red-strong bg-input-bg text-ink'
                : 'border-input-border bg-input-bg text-ink hover:border-input-border-hover data-[popup-open]:border-primary',
            triggerClassName,
          )}
        >
          <BaseSelect.Value
            {...(placeholder !== undefined ? { placeholder } : {})}
            className="min-w-0 flex-1 truncate data-[placeholder]:text-ink-3"
          />
          <BaseSelect.Icon className="text-ink-4">
            <ChevronDownIcon />
          </BaseSelect.Icon>
        </BaseSelect.Trigger>
        <BaseSelect.Portal>
          <BaseSelect.Positioner
            sideOffset={4}
            alignItemWithTrigger={false}
            className="z-[var(--z-popover)] outline-none"
          >
            <BaseSelect.Popup className={cn(POPUP_CLASS, popupClassName)}>
              <BaseSelect.List className="flex flex-col gap-0.5 outline-none">
                {options.length === 0 ? (
                  hasContent(emptyLabel) ? (
                    <div className="px-2.5 py-2 text-[length:var(--fs-sm)] text-ink-4">{emptyLabel}</div>
                  ) : null
                ) : (
                  options.map((option) => (
                    <BaseSelect.Item
                      key={option.value}
                      value={option.value}
                      label={option.label}
                      disabled={option.disabled ?? false}
                      className={ITEM_CLASS}
                    >
                      <span className="min-w-0 flex-1">
                        <BaseSelect.ItemText className="block truncate">
                          {option.label}
                        </BaseSelect.ItemText>
                        {option.description ? (
                          <span className="block truncate text-[length:var(--fs-xs)] text-ink-4">
                            {option.description}
                          </span>
                        ) : null}
                      </span>
                      <BaseSelect.ItemIndicator className="text-primary-ink">
                        <CheckIcon />
                      </BaseSelect.ItemIndicator>
                    </BaseSelect.Item>
                  ))
                )}
              </BaseSelect.List>
            </BaseSelect.Popup>
          </BaseSelect.Positioner>
        </BaseSelect.Portal>
      </BaseSelect.Root>
      <FieldMessages error={error} errorId={errorId} hint={hint} hintId={hintId} />
    </div>
  );
}

const optionLabel = (option: SelectOption): string => option.label;
const optionValue = (option: SelectOption): string => option.value;
const isSameOption = (a: SelectOption, b: SelectOption): boolean => a.value === b.value;

export function Combobox(props: ComboboxProps): React.ReactElement {
  const {
    options,
    label,
    placeholder,
    hint,
    error,
    emptyLabel,
    removeChipLabel,
    toggleLabel,
    disabled = false,
    required = false,
    readOnly = false,
    name,
    id,
    open,
    defaultOpen,
    onOpenChange,
    inputValue,
    defaultInputValue,
    onInputValueChange,
    className,
    popupClassName,
    'aria-label': ariaLabel,
  } = props;

  const generatedId = React.useId();
  const inputId = id ?? generatedId;
  const hasError = hasContent(error);
  const errorId = hasError ? `${inputId}-error` : undefined;
  const hintId = hasContent(hint) ? `${inputId}-hint` : undefined;
  const describedBy = [errorId, hintId].filter(Boolean).join(' ') || undefined;

  const optionByValue = React.useMemo(
    () => new Map(options.map((opt) => [opt.value, opt])),
    [options],
  );

  const popup = (
    <BaseCombobox.Portal>
      <BaseCombobox.Positioner sideOffset={4} className="z-[var(--z-popover)] outline-none">
        <BaseCombobox.Popup className={cn(POPUP_CLASS, popupClassName)}>
          <BaseCombobox.Empty className="px-2.5 py-2 text-[length:var(--fs-sm)] text-ink-4 empty:hidden">
            {emptyLabel}
          </BaseCombobox.Empty>
          <BaseCombobox.List className="flex flex-col gap-0.5 outline-none">
            {(item: SelectOption) => (
              <BaseCombobox.Item
                key={item.value}
                value={item}
                disabled={item.disabled ?? false}
                className={ITEM_CLASS}
              >
                <span className="min-w-0 flex-1">
                  <span className="block truncate">{item.label}</span>
                  {item.description ? (
                    <span className="block truncate text-[length:var(--fs-xs)] text-ink-4">
                      {item.description}
                    </span>
                  ) : null}
                </span>
                <BaseCombobox.ItemIndicator className="text-primary-ink">
                  <CheckIcon />
                </BaseCombobox.ItemIndicator>
              </BaseCombobox.Item>
            )}
          </BaseCombobox.List>
        </BaseCombobox.Popup>
      </BaseCombobox.Positioner>
    </BaseCombobox.Portal>
  );

  const controlSurfaceClass = cn(
    'flex min-h-[var(--control-h)] w-full items-center gap-1.5 rounded-[var(--radius-md)] border px-2.5 py-1 transition-colors duration-[var(--dur-quick)]',
    'focus-within:outline-2 focus-within:outline-offset-2 focus-within:outline-primary',
    disabled
      ? 'cursor-not-allowed border-border-subtle bg-paper-3 text-ink-4'
      : hasError
        ? 'border-red-strong bg-input-bg text-ink'
        : 'border-input-border bg-input-bg text-ink hover:border-input-border-hover focus-within:border-primary',
  );

  if (props.multiple) {
    const resolvedValue =
      props.value !== undefined
        ? props.value
            .map((v) => optionByValue.get(v))
            .filter((opt): opt is SelectOption => opt !== undefined)
        : undefined;
    const resolvedDefaultValue =
      props.defaultValue !== undefined
        ? props.defaultValue
            .map((v) => optionByValue.get(v))
            .filter((opt): opt is SelectOption => opt !== undefined)
        : undefined;

    return (
      <div className={cn('flex flex-col gap-1.5', className)}>
        {hasContent(label) ? (
          <label htmlFor={inputId} className="text-[length:var(--fs-sm)] font-medium text-ink">
            {label}
          </label>
        ) : null}
        <BaseCombobox.Root<SelectOption, true>
          multiple
          items={options}
          itemToStringLabel={optionLabel}
          itemToStringValue={optionValue}
          isItemEqualToValue={isSameOption}
          disabled={disabled}
          required={required}
          readOnly={readOnly}
          {...(name !== undefined ? { name } : {})}
          {...(resolvedValue !== undefined ? { value: resolvedValue } : {})}
          {...(resolvedDefaultValue !== undefined ? { defaultValue: resolvedDefaultValue } : {})}
          {...(open !== undefined ? { open } : {})}
          {...(defaultOpen !== undefined ? { defaultOpen } : {})}
          {...(inputValue !== undefined ? { inputValue } : {})}
          {...(defaultInputValue !== undefined ? { defaultInputValue } : {})}
          {...(props.onValueChange !== undefined
            ? {
                onValueChange: (selected) =>
                  props.onValueChange?.(selected.map((opt) => opt.value)),
              }
            : {})}
          {...(onOpenChange !== undefined
            ? { onOpenChange: (nextOpen) => onOpenChange(nextOpen) }
            : {})}
          {...(onInputValueChange !== undefined
            ? { onInputValueChange: (nextInput) => onInputValueChange(nextInput) }
            : {})}
        >
          <div className={controlSurfaceClass}>
            <BaseCombobox.Chips className="flex min-w-0 flex-1 flex-wrap items-center gap-1">
              <BaseCombobox.Value>
                {(selected: readonly SelectOption[]) =>
                  selected.map((option) => (
                    <BaseCombobox.Chip
                      key={option.value}
                      className="inline-flex items-center gap-1 rounded-[var(--radius-sm)] border border-border-subtle bg-paper-3 px-2 py-0.5 text-[length:var(--fs-xs)] font-medium text-ink"
                    >
                      <span>{option.label}</span>
                      <BaseCombobox.ChipRemove
                        aria-label={removeChipLabel ? removeChipLabel(option) : option.label}
                        className="inline-flex h-4 w-4 cursor-pointer items-center justify-center rounded-[var(--radius-sm)] text-ink-4 hover:bg-chrome-hover hover:text-ink"
                      >
                        <CloseIcon />
                      </BaseCombobox.ChipRemove>
                    </BaseCombobox.Chip>
                  ))
                }
              </BaseCombobox.Value>
              <BaseCombobox.Input
                id={inputId}
                disabled={disabled}
                {...(placeholder !== undefined ? { placeholder } : {})}
                {...(ariaLabel !== undefined ? { 'aria-label': ariaLabel } : {})}
                {...(hasError ? { 'aria-invalid': true as const } : {})}
                {...(describedBy !== undefined ? { 'aria-describedby': describedBy } : {})}
                className="min-w-[6rem] flex-1 bg-transparent text-[length:var(--fs-input)] text-ink placeholder:text-ink-3 outline-none disabled:cursor-not-allowed disabled:text-ink-4"
              />
            </BaseCombobox.Chips>
            <BaseCombobox.Trigger
              disabled={disabled}
              {...(toggleLabel !== undefined ? { 'aria-label': toggleLabel } : {})}
              className="inline-flex h-7 w-7 shrink-0 cursor-pointer items-center justify-center rounded-[var(--radius-sm)] text-ink-4 hover:bg-chrome-hover hover:text-ink disabled:cursor-not-allowed"
            >
              <ChevronDownIcon />
            </BaseCombobox.Trigger>
          </div>
          {popup}
        </BaseCombobox.Root>
        <FieldMessages error={error} errorId={errorId} hint={hint} hintId={hintId} />
      </div>
    );
  }

  const resolvedValue =
    props.value !== undefined
      ? props.value === null
        ? null
        : (optionByValue.get(props.value) ?? null)
      : undefined;
  const resolvedDefaultValue =
    props.defaultValue !== undefined
      ? props.defaultValue === null
        ? null
        : (optionByValue.get(props.defaultValue) ?? null)
      : undefined;

  return (
    <div className={cn('flex flex-col gap-1.5', className)}>
      {hasContent(label) ? (
        <label htmlFor={inputId} className="text-[length:var(--fs-sm)] font-medium text-ink">
          {label}
        </label>
      ) : null}
      <BaseCombobox.Root<SelectOption, false>
        items={options}
        itemToStringLabel={optionLabel}
        itemToStringValue={optionValue}
        isItemEqualToValue={isSameOption}
        disabled={disabled}
        required={required}
        readOnly={readOnly}
        {...(name !== undefined ? { name } : {})}
        {...(resolvedValue !== undefined ? { value: resolvedValue } : {})}
        {...(resolvedDefaultValue !== undefined ? { defaultValue: resolvedDefaultValue } : {})}
        {...(open !== undefined ? { open } : {})}
        {...(defaultOpen !== undefined ? { defaultOpen } : {})}
        {...(inputValue !== undefined ? { inputValue } : {})}
        {...(defaultInputValue !== undefined ? { defaultInputValue } : {})}
        {...(props.onValueChange !== undefined
          ? { onValueChange: (selected) => props.onValueChange?.(selected ? selected.value : null) }
          : {})}
        {...(onOpenChange !== undefined
          ? { onOpenChange: (nextOpen) => onOpenChange(nextOpen) }
          : {})}
        {...(onInputValueChange !== undefined
          ? { onInputValueChange: (nextInput) => onInputValueChange(nextInput) }
          : {})}
      >
        <div className={controlSurfaceClass}>
          <BaseCombobox.Input
            id={inputId}
            disabled={disabled}
            {...(placeholder !== undefined ? { placeholder } : {})}
            {...(ariaLabel !== undefined ? { 'aria-label': ariaLabel } : {})}
            {...(hasError ? { 'aria-invalid': true as const } : {})}
            {...(describedBy !== undefined ? { 'aria-describedby': describedBy } : {})}
            className="min-w-0 flex-1 bg-transparent text-[length:var(--fs-input)] text-ink placeholder:text-ink-3 outline-none disabled:cursor-not-allowed disabled:text-ink-4"
          />
          <BaseCombobox.Trigger
            disabled={disabled}
            {...(toggleLabel !== undefined ? { 'aria-label': toggleLabel } : {})}
            className="inline-flex h-7 w-7 shrink-0 cursor-pointer items-center justify-center rounded-[var(--radius-sm)] text-ink-4 hover:bg-chrome-hover hover:text-ink disabled:cursor-not-allowed"
          >
            <ChevronDownIcon />
          </BaseCombobox.Trigger>
        </div>
        {popup}
      </BaseCombobox.Root>
      <FieldMessages error={error} errorId={errorId} hint={hint} hintId={hintId} />
    </div>
  );
}
