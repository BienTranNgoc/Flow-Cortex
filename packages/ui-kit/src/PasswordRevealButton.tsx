export interface PasswordRevealButtonProps {
  readonly revealed: boolean;
  readonly onToggle: () => void;
  readonly showLabel: string;
  readonly hideLabel: string;
  readonly className?: string;
}

/** Accessible eye/eye-off toggle placed inside a password input wrapper. */
export function PasswordRevealButton({
  revealed,
  onToggle,
  showLabel,
  hideLabel,
  className,
}: Readonly<PasswordRevealButtonProps>) {
  const label = revealed ? hideLabel : showLabel;
  return (
    <button
      type="button"
      className={className ? `cortex-password-reveal ${className}` : 'cortex-password-reveal'}
      onClick={onToggle}
      aria-label={label}
      aria-pressed={revealed}
      title={label}
    >
      <svg
        xmlns="http://www.w3.org/2000/svg"
        viewBox="0 0 24 24"
        width="18"
        height="18"
        fill="none"
        stroke="currentColor"
        strokeWidth="1.75"
        strokeLinecap="round"
        strokeLinejoin="round"
        aria-hidden="true"
      >
        {revealed ? (
          <>
            <path d="M17.94 17.94A10.07 10.07 0 0 1 12 20c-7 0-11-8-11-8a18.45 18.45 0 0 1 5.06-5.94" />
            <path d="M9.9 4.24A9.12 9.12 0 0 1 12 4c7 0 11 8 11 8a18.5 18.5 0 0 1-2.16 3.19" />
            <path d="M14.12 14.12a3 3 0 1 1-4.24-4.24" />
            <line x1="1" y1="1" x2="23" y2="23" />
          </>
        ) : (
          <>
            <path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z" />
            <circle cx="12" cy="12" r="3" />
          </>
        )}
      </svg>
    </button>
  );
}
