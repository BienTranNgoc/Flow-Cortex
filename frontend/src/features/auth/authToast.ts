import { toast, type PasswordPolicyChecklistLabels } from '@flow-cortex/ui-kit';
import type { TFunction } from 'i18next';
import type { FieldErrors } from 'react-hook-form';

export function passwordChecklistLabels(t: TFunction): PasswordPolicyChecklistLabels {
  return {
    heading: t('auth.passwordChecklist.heading'),
    minLength: t('auth.passwordChecklist.minLength'),
    maxBytesExceeded: t('auth.passwordChecklist.maxBytesExceeded'),
    uppercase: t('auth.passwordChecklist.uppercase'),
    lowercase: t('auth.passwordChecklist.lowercase'),
    digit: t('auth.passwordChecklist.digit'),
    special: t('auth.passwordChecklist.special'),
    statusIdle: t('auth.passwordChecklist.statusIdle'),
    statusMet: t('auth.passwordChecklist.statusMet'),
    statusInvalid: t('auth.passwordChecklist.statusInvalid'),
  };
}

export function joinDescribedBy(...ids: (string | undefined)[]): string | undefined {
  const joined = ids.filter(Boolean).join(' ');
  return joined || undefined;
}

export function notifyAuthValidationError(errors: FieldErrors, t: TFunction): void {
  const messages: string[] = [];
  for (const fieldError of Object.values(errors)) {
    const raw = typeof fieldError?.message === 'string' ? fieldError.message : undefined;
    if (!raw) continue;
    const text = fieldError?.type === 'server' ? raw : t(raw);
    if (!messages.includes(text)) {
      messages.push(text);
    }
  }
  if (messages.length === 1) {
    toast.err(messages[0]);
  } else if (messages.length > 1) {
    toast.err(t('auth.validation.checkFormErrors'));
  }
}

export function notifyServerFieldOrFallback(
  fieldErrors: Record<string, string>,
  fields: readonly string[],
  fallbackMessage: string | undefined,
  t: TFunction,
): void {
  const matched = fields
    .map((field) => fieldErrors[field])
    .filter((message): message is string => Boolean(message));
  if (matched.length === 1) {
    toast.err(matched[0]);
  } else if (matched.length > 1) {
    toast.err(t('auth.validation.checkFormErrors'));
  } else if (fallbackMessage) {
    toast.err(fallbackMessage);
  }
}
