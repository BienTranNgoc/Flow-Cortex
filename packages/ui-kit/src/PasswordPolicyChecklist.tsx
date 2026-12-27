import { cn } from './lib/cn';
import { evaluatePasswordPolicy } from './passwordPolicy';

export interface PasswordPolicyChecklistLabels {
  readonly heading: string;
  readonly minLength: string;
  readonly uppercase: string;
  readonly lowercase: string;
  readonly digit: string;
  readonly special: string;
  readonly statusIdle: string;
  readonly statusMet: string;
  readonly statusInvalid: string;
}

export interface PasswordPolicyChecklistProps {
  readonly id?: string | undefined;
  readonly password: string;
  readonly showErrors?: boolean | undefined;
  readonly labels: PasswordPolicyChecklistLabels;
  readonly className?: string | undefined;
}

type CriterionState = 'idle' | 'met' | 'invalid';

function stateOf(met: boolean, showErrors: boolean, forceInvalid = false): CriterionState {
  if (forceInvalid) return 'invalid';
  if (met) return 'met';
  return showErrors ? 'invalid' : 'idle';
}

function stateClassName(state: CriterionState): string {
  if (state === 'met') return 'text-green';
  if (state === 'invalid') return 'text-red';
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
        width="14"
        height="14"
        fill="none"
        stroke="currentColor"
        strokeWidth="2"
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
        width="14"
        height="14"
        fill="none"
        stroke="currentColor"
        strokeWidth="2"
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
      width="14"
      height="14"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.5"
      aria-hidden="true"
      className="shrink-0"
    >
      <circle cx="8" cy="8" r="4.5" />
    </svg>
  );
}

/** Live password-policy checklist shared by Member Auth and Admin user creation forms. */
export function PasswordPolicyChecklist({
  id,
  password,
  showErrors = false,
  labels,
  className,
}: Readonly<PasswordPolicyChecklistProps>) {
  const result = evaluatePasswordPolicy(password);
  const lengthExceeded = password.length > 0 && !result.maxBytes;
  const items: readonly { key: string; label: string; state: CriterionState }[] = [
    {
      key: 'length',
      label: labels.minLength,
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

  return (
    <ul
      id={id}
      aria-label={labels.heading}
      className={cn(
        'mt-1.5 grid list-none grid-cols-1 gap-x-3 gap-y-1 p-0 text-[length:var(--fs-xs)] leading-snug sm:grid-cols-2',
        className,
      )}
    >
      {items.map((item) => (
        <li
          key={item.key}
          data-criterion={item.key}
          data-state={item.state}
          className={cn('flex items-center gap-1.5', stateClassName(item.state))}
        >
          <CriterionIcon state={item.state} />
          <span>{item.label}</span>
          <span className="sr-only">{`, ${stateAnnouncement(item.state, labels)}`}</span>
        </li>
      ))}
    </ul>
  );
}
