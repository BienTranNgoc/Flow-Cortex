import { PasswordPolicyChecklist, shouldShowPasswordChecklist, toast } from '@flow-cortex/ui-kit';
import { zodResolver } from '@hookform/resolvers/zod';
import { useEffect, useRef, useState } from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { useLocation, useNavigate } from 'react-router-dom';
import { AuthFormField } from './AuthFormField';
import { AuthLink } from './AuthLink';
import { notifyAuthValidationError, passwordChecklistLabels } from './authToast';
import { useAuthPose } from './authPose';
import { nodiPeekState } from './nodiPeekState';
import { PasswordResetGate, RequestResetForm } from './RequestResetForm';
import { resetPasswordSchema, type ResetPasswordFormValues } from './registerSchema';
import {
  RESET_LINK_INVALID,
  failureMessage,
  fieldErrorsFrom,
  problemCodeFrom,
  resetWaitMessage,
  useResetPasswordMutation,
} from './useAuth';

const FIELDS: readonly {
  name: keyof ResetPasswordFormValues;
  labelKey: string;
  placeholderKey: string;
}[] = [
  {
    name: 'password',
    labelKey: 'auth.reset.password.passwordLabel',
    placeholderKey: 'auth.reset.password.passwordPlaceholder',
  },
  {
    name: 'confirmPassword',
    labelKey: 'auth.reset.password.confirmPasswordLabel',
    placeholderKey: 'auth.reset.password.confirmPasswordPlaceholder',
  },
];

function tokenFrom(hash: string): string {
  return new URLSearchParams(hash.replace(/^#/, '')).get('token') ?? '';
}

/**
 * Opened from the emailed `/reset-password#token=…` link. The token rides in the fragment so no
 * server or access log sees it, and the page drops it from the address bar once read.
 */
export function ResetPasswordPage() {
  const { t } = useTranslation();
  const location = useLocation();
  const navigate = useNavigate();
  const [token, setToken] = useState(() => tokenFrom(location.hash));
  const [linkInvalid, setLinkInvalid] = useState(token === '');
  const linkInvalidMessage = useRef<HTMLParagraphElement>(null);
  const focusLinkInvalid = useRef(false);

  // A newer link opened in this tab changes only the fragment, so the page stays mounted.
  useEffect(() => {
    if (location.hash) {
      const next = tokenFrom(location.hash);
      if (next) {
        setToken(next);
        setLinkInvalid(false);
      }
      navigate('/reset-password', { replace: true });
    }
  }, [location.hash, navigate]);

  // Unmounting the form on a refused link would otherwise drop focus to <body>.
  useEffect(() => {
    if (linkInvalid && focusLinkInvalid.current) {
      focusLinkInvalid.current = false;
      linkInvalidMessage.current?.focus();
    }
  }, [linkInvalid]);

  const onLinkInvalid = () => {
    focusLinkInvalid.current = true;
    setLinkInvalid(true);
  };

  return (
    <>
      <p className="auth-eyebrow">{t('auth.reset.eyebrow')}</p>
      <h1 className="auth-title" tabIndex={-1}>
        {t('auth.reset.password.title')}
      </h1>

      <PasswordResetGate>
        {linkInvalid ? (
          <>
            <p ref={linkInvalidMessage} tabIndex={-1} role="alert" className="auth-alert">
              {t('auth.reset.password.linkInvalid')}
            </p>
            <p className="auth-subtitle">{t('auth.reset.password.newLinkIntro')}</p>
            <RequestResetForm action={t('auth.reset.password.newLinkSubmit')} />
          </>
        ) : (
          <ResetPasswordForm key={token} token={token} onLinkInvalid={onLinkInvalid} />
        )}
      </PasswordResetGate>

      <p className="auth-footnote">
        <AuthLink to="/login">{t('auth.reset.backToSignIn')}</AuthLink>
      </p>
    </>
  );
}

interface ResetPasswordFormProps {
  token: string;
  onLinkInvalid: () => void;
}

function ResetPasswordForm({ token, onLinkInvalid }: Readonly<ResetPasswordFormProps>) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const reset = useResetPasswordMutation();
  const [focused, setFocused] = useState<'password' | null>(null);
  const [passwordFocused, setPasswordFocused] = useState(false);
  const [editedSinceSubmit, setEditedSinceSubmit] = useState(false);
  const passwordEditVersion = useRef(0);
  const {
    register,
    handleSubmit,
    watch,
    setError,
    formState: { errors },
  } = useForm<ResetPasswordFormValues>({
    resolver: zodResolver(resetPasswordSchema),
    defaultValues: { password: '', confirmPassword: '' },
  });

  useAuthPose(
    nodiPeekState({
      focused,
      pending: reset.isPending,
      failed: Object.keys(errors).length > 0 || (reset.isError && !editedSinceSubmit),
      succeeded: reset.isSuccess,
    }),
  );

  const onSubmit = handleSubmit(
    ({ password }) => {
      setEditedSinceSubmit(false);
      const submittedVersion = passwordEditVersion.current;
      reset.mutate(
        { token, password },
        {
          onSuccess: (email) =>
            navigate('/login', {
              replace: true,
              state: { notice: t('auth.reset.password.changedNotice'), email },
            }),
          onError: (error) => {
            const refused = fieldErrorsFrom(error);
            if (problemCodeFrom(error) === RESET_LINK_INVALID || refused.token) {
              toast.err(t('auth.reset.password.linkInvalid'));
              onLinkInvalid();
              return;
            }
            if (refused.password) {
              if (passwordEditVersion.current === submittedVersion) {
                setError(
                  'password',
                  { type: 'server', message: refused.password },
                  { shouldFocus: true },
                );
                toast.err(refused.password);
              }
              return;
            }
            const message =
              resetWaitMessage(error, t) ??
              failureMessage({ error }, t, 'auth.reset.password.failed') ??
              t('auth.reset.password.failed');
            toast.err(message);
          },
        },
      );
    },
    (fieldErrors) => notifyAuthValidationError(fieldErrors, t),
  );

  const passwordValue = watch('password');
  const showPasswordChecklist = shouldShowPasswordChecklist({
    focused: passwordFocused,
    password: passwordValue,
    showErrors: Boolean(errors.password),
  });

  const serverError =
    reset.isError && !fieldErrorsFrom(reset.error).password
      ? (resetWaitMessage(reset.error, t) ?? failureMessage(reset, t, 'auth.reset.password.failed'))
      : null;

  return (
    <>
      <p className="auth-subtitle">{t('auth.reset.password.intro')}</p>

      <form onSubmit={onSubmit} noValidate aria-label={t('auth.reset.password.formLabel')}>
        {FIELDS.map(({ name, labelKey, placeholderKey }) => {
          const error = errors[name];
          const field = register(name, {
            onChange: () => {
              if (name === 'password') passwordEditVersion.current += 1;
              setEditedSinceSubmit(true);
            },
          });
          // Schema messages are locale keys; a server refusal arrives already worded and is shown as is.
          const message =
            error?.message && (error.type === 'server' ? error.message : t(error.message));
          const isPrimaryPassword = name === 'password';
          return (
            <AuthFormField
              key={name}
              id={`reset-password-${name}`}
              label={t(labelKey)}
              type="password"
              autoComplete="new-password"
              placeholder={t(placeholderKey)}
              errorMessage={message}
              describedById={
                isPrimaryPassword && showPasswordChecklist ? 'reset-password-checklist' : undefined
              }
              field={field}
              onInputFocus={() => setFocused('password')}
              onInputBlur={() => setFocused(null)}
              onFocusWithinChange={isPrimaryPassword ? setPasswordFocused : undefined}
            >
              {isPrimaryPassword && (
                <PasswordPolicyChecklist
                  id="reset-password-checklist"
                  password={passwordValue}
                  showErrors={Boolean(errors.password)}
                  visible={showPasswordChecklist}
                  labels={passwordChecklistLabels(t)}
                />
              )}
            </AuthFormField>
          );
        })}
        {serverError && (
          <p role="alert" className="auth-alert">
            {serverError}
          </p>
        )}
        <button
          className="auth-btn auth-btn--primary"
          type="submit"
          disabled={reset.isPending}
          aria-busy={reset.isPending}
        >
          {reset.isPending && <span className="auth-spinner" aria-hidden="true" />}
          {reset.isPending ? t('auth.reset.password.saving') : t('auth.reset.password.submit')}
        </button>
      </form>
    </>
  );
}
