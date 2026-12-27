import { cn } from './lib/cn';
import { evaluatePasswordPolicy } from './passwordPolicy';

export interface PasswordPolicyChecklistLabels {
  readonly heading: string;
  readonly minLength: string;
  readonly maxBytesExceeded?: string | undefined;
  readonly uppercase: string;
  readonly lowercase: string;
  readonly digit: string;
  readonly special: string;
  readonly statusIdle: string;
  readonly statusMet: string;
  readonly statusInvalid: string;
}

export interface PasswordChecklistVisibilityInput {
  readonly focused: boolean;
  readonly password: string;
  readonly showErrors: boolean;
}

export function shouldShowPasswordChecklist({
  focused,
  password,
  showErrors,
}: PasswordChecklistVisibilityInput): boolean {
  if (focused || showErrors) return true;
  if (password.length === 0) return false;
  return !evaluatePasswordPolicy(password).isValid;
}

export interface PasswordPolicyChecklistProps {
  readonly id?: string | undefined;
  readonly password: string;
  readonly showErrors?: boolean | undefined;
  readonly visible?: boolean | undefined;
  readonly labels: PasswordPolicyChecklistLabels;
  readonly className?: string | undefined;
}

type CriterionState = 'idle' | 'met' | 'invalid';

function stateOf(met: boolean, showErrors: boolean, forceInvalid = false): CriterionState {
  if (forceInvalid) return 'invalid';
  if (met) return 'met';
  return showErrors ? 'invalid' : 'idle';
}

function pillStateClassName(state: CriterionState): string {
  if (state === 'met') return 'border-green/40 bg-green-soft text-green';
  if (state === 'invalid') return 'border-red-strong/50 bg-red-soft text-red';
  return 'border-border-subtle bg-paper-2 text-ink-4';
}

function meterToneClassName(metCount: number, total: number, lengthExceeded: boolean): string {
  if (lengthExceeded) return 'bg-red';
  if (metCount === total) return 'bg-green';
  if (metCount >= 3) return 'bg-warning';
  return 'bg-red';
}

function counterToneClassName(
  metCount: number,
  total: number,
  lengthExceeded: boolean,
  showErrors: boolean,
): string {
  if (lengthExceeded) return 'text-red';
  if (metCount === total) return 'text-green';
  if (showErrors) return 'text-red';
  if (metCount >= 3) return 'text-warning';
  return 'text-ink-4';
}

function stateAnnouncement(state: CriterionState, labels: PasswordPolicyChecklistLabels): string {
  if (state === 'met') return labels.statusMet;
  if (state === 'invalid') return labels.statusInvalid;
  return labels.statusIdle;
}

function CriterionIcon({ state }: Readonly<{ state: CriterionState }>) {
  if (state === 'met') {
    return (
      <svg
        xmlns="http://www.w3.org/2000/svg"
        viewBox="0 0 16 16"
        width="12"
        height="12"
        fill="none"
        stroke="currentColor"
        strokeWidth="2.2"
        strokeLinecap="round"
        strokeLinejoin="round"
        aria-hidden="true"
        className="shrink-0"
      >
        <path d="M3.5 8.5 6.5 11.5 12.5 4.5" />
      </svg>
    );
  }
  if (state === 'invalid') {
    return (
      <svg
        xmlns="http://www.w3.org/2000/svg"
        viewBox="0 0 16 16"
        width="12"
        height="12"
        fill="none"
        stroke="currentColor"
        strokeWidth="2.2"
        strokeLinecap="round"
        strokeLinejoin="round"
        aria-hidden="true"
        className="shrink-0"
      >
        <path d="M4.5 4.5 11.5 11.5M11.5 4.5 4.5 11.5" />
      </svg>
    );
  }
  return (
    <svg
      xmlns="http://www.w3.org/2000/svg"
      viewBox="0 0 16 16"
      width="12"
      height="12"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.6"
      aria-hidden="true"
      className="shrink-0"
    >
      <circle cx="8" cy="8" r="4" />
    </svg>
  );
}

/** Live password-policy checklist shared by Member Auth and Admin user creation forms. */
export function PasswordPolicyChecklist({
  id,
  password,
  showErrors = false,
  visible = true,
  labels,
  className,
}: Readonly<PasswordPolicyChecklistProps>) {
  if (!visible) return null;

  const result = evaluatePasswordPolicy(password);
  const lengthExceeded = password.length > 0 && !result.maxBytes;
  const lengthLabel =
    lengthExceeded && labels.maxBytesExceeded ? labels.maxBytesExceeded : labels.minLength;
  const items: readonly { key: string; label: string; state: CriterionState }[] = [
    {
      key: 'length',
      label: lengthLabel,
      state: stateOf(result.minLength && result.maxBytes, showErrors, lengthExceeded),
    },
    {
      key: 'uppercase',
      label: labels.uppercase,
      state: stateOf(result.hasUppercase, showErrors),
    },
    {
      key: 'lowercase',
      label: labels.lowercase,
      state: stateOf(result.hasLowercase, showErrors),
    },
    {
      key: 'digit',
      label: labels.digit,
      state: stateOf(result.hasDigit, showErrors),
    },
    {
      key: 'special',
      label: labels.special,
      state: stateOf(result.hasSpecial, showErrors),
    },
  ];
  const metCount = items.filter((item) => item.state === 'met').length;
  const filledSegments = lengthExceeded ? items.length : metCount;
  const meterTone = meterToneClassName(metCount, items.length, lengthExceeded);
  const counterTone = counterToneClassName(metCount, items.length, lengthExceeded, showErrors);

  return (
    <div
      data-password-checklist=""
      className={cn(
        'mt-2 rounded-[var(--radius-md)] border border-border-subtle bg-paper px-3 py-2.5 shadow-sm',
        className,
      )}
    >
      <div className="flex items-center justify-between gap-2 text-[length:var(--fs-xs)]">
        <span className={cn('font-medium', lengthExceeded ? 'text-red' : 'text-ink-3')}>
          {lengthExceeded && labels.maxBytesExceeded ? labels.maxBytesExceeded : labels.heading}
        </span>
        <span className={cn('font-semibold tabular-nums', counterTone)}>
          {metCount}/{items.length}
        </span>
      </div>
      <div className="mt-1.5 grid grid-cols-5 gap-1.5" aria-hidden="true">
        {items.map((item, index) => (
          <span
            key={item.key}
            className={cn(
              'h-1.5 rounded-[var(--radius-full)] transition-colors duration-150',
              index < filledSegments ? meterTone : 'bg-paper-3',
            )}
          />
        ))}
      </div>
      <ul
        id={id}
        aria-label={labels.heading}
        className="mt-2 flex list-none flex-wrap gap-1.5 p-0"
      >
        {items.map((item) => (
          <li
            key={item.key}
            data-criterion={item.key}
            data-state={item.state}
            className={cn(
              'inline-flex items-center gap-1 rounded-[var(--radius-full)] border px-2 py-0.5 text-[length:var(--fs-xs)] font-medium leading-tight transition-colors duration-150',
              pillStateClassName(item.state),
            )}
          >
            <CriterionIcon state={item.state} />
            <span>{item.label}</span>
            <span className="sr-only">{`, ${stateAnnouncement(item.state, labels)}`}</span>
          </li>
        ))}
      </ul>
    </div>
  );
}
