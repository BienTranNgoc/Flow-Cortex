import { CircleNotch } from '@phosphor-icons/react';
import type { ReactNode } from 'react';
import { AuthShell } from '../../features/auth/AuthShell';

/** Flat centred status shown before any signed-in page. */
export function SessionStatus({ children }: Readonly<{ children: ReactNode }>) {
  return (
    <AuthShell>
      <div role="status" className="auth-gate cortex-admin-session-status">
        <span className="auth-gate__icon auth-gate__icon--neutral" aria-hidden="true">
          <CircleNotch size={24} className="auth-form__spinner" />
        </span>
        <p>{children}</p>
      </div>
    </AuthShell>
  );
}
