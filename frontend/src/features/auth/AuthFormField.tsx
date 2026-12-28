import { useState, type ReactNode } from 'react';
import type { UseFormRegisterReturn } from 'react-hook-form';
import { joinDescribedBy } from './authToast';
import { PasswordRevealButton } from './PasswordRevealButton';

interface AuthFormFieldProps {
  id: string;
  label: string;
  type?: string;
  autoComplete: string;
  placeholder?: string | undefined;
  errorMessage?: string | undefined;
  describedById?: string | undefined;
  field: UseFormRegisterReturn;
  onInputFocus?: (() => void) | undefined;
  onInputBlur?: (() => void) | undefined;
  onFocusWithinChange?: ((focused: boolean) => void) | undefined;
  children?: ReactNode;
}

export function AuthFormField({
  id,
  label,
  type = 'text',
  autoComplete,
  placeholder,
  errorMessage,
  describedById,
  field,
  onInputFocus,
  onInputBlur,
  onFocusWithinChange,
  children,
}: Readonly<AuthFormFieldProps>) {
  const [shown, setShown] = useState(false);
  const isPassword = type === 'password';

  return (
    <div className="auth-field">
      <label htmlFor={id} className="auth-label">
        {label}
      </label>
      <div
        className="auth-control"
        onFocus={onFocusWithinChange ? () => onFocusWithinChange(true) : undefined}
        onBlur={
          onFocusWithinChange
            ? (event) => {
                if (!event.currentTarget.contains(event.relatedTarget as Node | null)) {
                  onFocusWithinChange(false);
                }
              }
            : undefined
        }
      >
        <input
          id={id}
          type={isPassword && shown ? 'text' : type}
          className="auth-input"
          autoComplete={autoComplete}
          placeholder={placeholder}
          aria-invalid={errorMessage ? 'true' : 'false'}
          aria-describedby={joinDescribedBy(errorMessage ? `${id}-error` : undefined, describedById)}
          {...field}
          onFocus={onInputFocus}
          onBlur={(event) => {
            onInputBlur?.();
            return field.onBlur(event);
          }}
        />
        {isPassword && (
          <PasswordRevealButton
            shown={shown}
            controlsId={id}
            onToggle={() => setShown((prev) => !prev)}
          />
        )}
      </div>
      {children}
      {errorMessage && (
        <p id={`${id}-error`} role="alert" className="auth-error">
          {errorMessage}
        </p>
      )}
    </div>
  );
}

