import { forwardRef, useId, type ComponentPropsWithoutRef, type ReactNode } from 'react';
import { cn } from '../lib/cn';
import './Textarea.css';

export interface TextareaProps extends ComponentPropsWithoutRef<'textarea'> {
  readonly label: string;
  /** Keeps the label for assistive technology only. */
  readonly labelHidden?: boolean | undefined;
  readonly hint?: ReactNode;
  /** Marks the field invalid and says why. */
  readonly error?: ReactNode;
  /** Grows with its text where the browser supports `field-sizing`; elsewhere it scrolls. */
  readonly autoGrow?: boolean | undefined;
}

export const Textarea = forwardRef<HTMLTextAreaElement, TextareaProps>(function Textarea(
  { label, labelHidden = false, hint, error, autoGrow = false, id, className, ...rest },
  ref,
) {
  const generatedId = useId();
  const fieldId = id ?? generatedId;
  const hintId = `${fieldId}-hint`;
  const errorId = `${fieldId}-error`;
  const describedBy = [rest['aria-describedby'], hint && hintId, error && errorId]
    .filter(Boolean)
    .join(' ');

  return (
    <div className={cn('fc-textarea', className)}>
      <label
        htmlFor={fieldId}
        className={cn('fc-textarea__label', labelHidden && 'fc-textarea__label--hidden')}
      >
        {label}
      </label>
      <textarea
        {...rest}
        ref={ref}
        id={fieldId}
        className={cn('fc-textarea__field', autoGrow && 'fc-textarea__field--grow')}
        aria-invalid={error ? true : rest['aria-invalid']}
        aria-describedby={describedBy || undefined}
      />
      {hint && (
        <p id={hintId} className="fc-textarea__hint">
          {hint}
        </p>
      )}
      {error && (
        <p id={errorId} className="fc-textarea__error">
          {error}
        </p>
      )}
    </div>
  );
});
