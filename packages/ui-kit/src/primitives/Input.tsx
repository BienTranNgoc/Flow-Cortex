import * as React from 'react';
import { cn } from '../lib/cn';

export interface FieldCounter {
  current: number;
  max: number;
}

export interface InputProps extends Omit<React.InputHTMLAttributes<HTMLInputElement>, 'size'> {
  label?: React.ReactNode;
  hint?: React.ReactNode;
  error?: React.ReactNode;
  prefixIcon?: React.ReactNode;
  suffixSlot?: React.ReactNode;
  showCounter?: boolean | undefined;
  counter?: FieldCounter | undefined;
  wrapperClassName?: string | undefined;
}

export interface TextareaProps extends React.TextareaHTMLAttributes<HTMLTextAreaElement> {
  label?: React.ReactNode;
  hint?: React.ReactNode;
  error?: React.ReactNode;
  showCounter?: boolean | undefined;
  counter?: FieldCounter | undefined;
  wrapperClassName?: string | undefined;
}

function hasContent(node: React.ReactNode): boolean {
  return node !== undefined && node !== null && node !== false && node !== '';
}

interface FieldFooterProps {
  error?: React.ReactNode;
  errorId?: string | undefined;
  hint?: React.ReactNode;
  hintId?: string | undefined;
  counter?: FieldCounter | undefined;
}

function FieldFooter({ error, errorId, hint, hintId, counter }: FieldFooterProps) {
  const showError = hasContent(error);
  const showHint = hasContent(hint);
  if (!showError && !showHint && counter === undefined) return null;

  const isOverLimit = counter !== undefined && counter.current > counter.max;

  return (
    <div className="flex items-start justify-between gap-2 text-[length:var(--fs-xs)] leading-normal">
      <div className="min-w-0 flex-1 space-y-0.5">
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
      {counter !== undefined ? (
        <span
          className={cn(
            'shrink-0 tabular-nums',
            isOverLimit ? 'font-medium text-red' : 'text-ink-4',
          )}
        >
          {counter.current}/{counter.max}
        </span>
      ) : null}
    </div>
  );
}

export const Input = React.forwardRef<HTMLInputElement, InputProps>(function Input(
  {
    id,
    label,
    hint,
    error,
    prefixIcon,
    suffixSlot,
    showCounter = false,
    counter,
    wrapperClassName,
    className,
    disabled = false,
    value,
    defaultValue,
    maxLength,
    onChange,
    'aria-describedby': ariaDescribedBy,
    ...rest
  },
  ref,
) {
  const generatedId = React.useId();
  const inputId = id ?? generatedId;
  const hasError = hasContent(error);
  const errorId = hasError ? `${inputId}-error` : undefined;
  const hintId = hasContent(hint) ? `${inputId}-hint` : undefined;
  const describedBy = [ariaDescribedBy, errorId, hintId].filter(Boolean).join(' ') || undefined;

  const [uncontrolledLength, setUncontrolledLength] = React.useState<number>(() =>
    defaultValue !== undefined ? String(defaultValue).length : 0,
  );
  const currentLength = value !== undefined ? String(value).length : uncontrolledLength;
  const resolvedCounter =
    counter ??
    (showCounter && maxLength !== undefined ? { current: currentLength, max: maxLength } : undefined);

  const handleChange: React.ChangeEventHandler<HTMLInputElement> = (event) => {
    if (value === undefined) {
      setUncontrolledLength(event.target.value.length);
    }
    onChange?.(event);
  };

  return (
    <div className={cn('flex flex-col gap-1.5', wrapperClassName)}>
      {hasContent(label) ? (
        <label htmlFor={inputId} className="text-[length:var(--fs-sm)] font-medium text-ink">
          {label}
        </label>
      ) : null}
      <div
        className={cn(
          'flex h-[var(--control-h)] items-center gap-2 rounded-[var(--radius-md)] border px-3 transition-colors duration-[var(--dur-quick)]',
          'focus-within:outline-2 focus-within:outline-offset-2 focus-within:outline-primary',
          disabled
            ? 'cursor-not-allowed border-border-subtle bg-paper-3'
            : hasError
              ? 'border-red-strong bg-input-bg'
              : 'border-input-border bg-input-bg hover:border-input-border-hover focus-within:border-primary',
        )}
      >
        {hasContent(prefixIcon) ? (
          <span aria-hidden="true" className="flex shrink-0 items-center text-ink-4">
            {prefixIcon}
          </span>
        ) : null}
        <input
          ref={ref}
          id={inputId}
          disabled={disabled}
          {...(value !== undefined ? { value } : {})}
          {...(defaultValue !== undefined ? { defaultValue } : {})}
          {...(maxLength !== undefined ? { maxLength } : {})}
          {...(hasError ? { 'aria-invalid': true as const } : {})}
          {...(describedBy !== undefined ? { 'aria-describedby': describedBy } : {})}
          onChange={handleChange}
          className={cn(
            'min-w-0 flex-1 bg-transparent text-[length:var(--fs-input)] text-input-text placeholder:text-input-placeholder outline-none',
            'disabled:cursor-not-allowed disabled:text-ink-4',
            className,
          )}
          {...rest}
        />
        {hasContent(suffixSlot) ? (
          <span className="flex shrink-0 items-center">{suffixSlot}</span>
        ) : null}
      </div>
      <FieldFooter
        error={error}
        errorId={errorId}
        hint={hint}
        hintId={hintId}
        counter={resolvedCounter}
      />
    </div>
  );
});

export const Textarea = React.forwardRef<HTMLTextAreaElement, TextareaProps>(function Textarea(
  {
    id,
    label,
    hint,
    error,
    showCounter = false,
    counter,
    wrapperClassName,
    className,
    disabled = false,
    value,
    defaultValue,
    maxLength,
    onChange,
    'aria-describedby': ariaDescribedBy,
    ...rest
  },
  ref,
) {
  const generatedId = React.useId();
  const textareaId = id ?? generatedId;
  const hasError = hasContent(error);
  const errorId = hasError ? `${textareaId}-error` : undefined;
  const hintId = hasContent(hint) ? `${textareaId}-hint` : undefined;
  const describedBy = [ariaDescribedBy, errorId, hintId].filter(Boolean).join(' ') || undefined;

  const [uncontrolledLength, setUncontrolledLength] = React.useState<number>(() =>
    defaultValue !== undefined ? String(defaultValue).length : 0,
  );
  const currentLength = value !== undefined ? String(value).length : uncontrolledLength;
  const resolvedCounter =
    counter ??
    (showCounter && maxLength !== undefined ? { current: currentLength, max: maxLength } : undefined);

  const handleChange: React.ChangeEventHandler<HTMLTextAreaElement> = (event) => {
    if (value === undefined) {
      setUncontrolledLength(event.target.value.length);
    }
    onChange?.(event);
  };

  return (
    <div className={cn('flex flex-col gap-1.5', wrapperClassName)}>
      {hasContent(label) ? (
        <label htmlFor={textareaId} className="text-[length:var(--fs-sm)] font-medium text-ink">
          {label}
        </label>
      ) : null}
      <textarea
        ref={ref}
        id={textareaId}
        disabled={disabled}
        {...(value !== undefined ? { value } : {})}
        {...(defaultValue !== undefined ? { defaultValue } : {})}
        {...(maxLength !== undefined ? { maxLength } : {})}
        {...(hasError ? { 'aria-invalid': true as const } : {})}
        {...(describedBy !== undefined ? { 'aria-describedby': describedBy } : {})}
        onChange={handleChange}
        className={cn(
          'min-h-[5.5rem] w-full rounded-[var(--radius-md)] border px-3 py-2 text-[length:var(--fs-input)] text-input-text placeholder:text-input-placeholder transition-colors duration-[var(--dur-quick)]',
          'focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-primary',
          'disabled:cursor-not-allowed disabled:border-border-subtle disabled:bg-paper-3 disabled:text-ink-4',
          hasError
            ? 'border-red-strong bg-input-bg'
            : 'border-input-border bg-input-bg hover:border-input-border-hover focus-visible:border-primary',
          className,
        )}
        {...rest}
      />
      <FieldFooter
        error={error}
        errorId={errorId}
        hint={hint}
        hintId={hintId}
        counter={resolvedCounter}
      />
    </div>
  );
});
