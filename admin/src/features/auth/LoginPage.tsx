import { ApiError } from '@flow-cortex/api-client';
import { PasswordRevealButton, toast } from '@flow-cortex/ui-kit';
import { zodResolver } from '@hookform/resolvers/zod';
import {
  ArrowRight,
  CheckCircle,
  CircleNotch,
  ClockCountdown,
  WarningCircle,
} from '@phosphor-icons/react';
import type { TFunction } from 'i18next';
import { useState } from 'react';
import { useForm, type FieldErrors } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { Navigate, useLocation } from 'react-router-dom';
import { usePageTitle } from '../../app/usePageTitle';
import { activeLocale } from '../../lib/i18n';
import { AuthShell } from './AuthShell';
import { loginSchema, type LoginFormValues } from './loginSchema';
import { TotpCodeStep } from './TotpCodeStep';
import { accountLockedMessage, isTotpChallenge, useAuthToken, useLoginMutation } from './useAuth';

interface LoginLocationState {
  readonly from?: string;
  readonly reason?: 'logged_out' | 'session_expired';
}

function loginFailureText(error: unknown, t: TFunction): string {
  const locked = accountLockedMessage(error, t, activeLocale());
  if (locked) return locked;
  const detail = error instanceof ApiError ? error.problem?.detail : undefined;
  return detail || t('common.errors.requestFailed');
}

function notifyLoginValidationError(errors: FieldErrors<LoginFormValues>, t: TFunction): void {
  const messages = [errors.email?.message, errors.password?.message]
    .filter((key): key is string => Boolean(key))
    .map((key) => t(key));
  if (messages.length === 1) {
    toast.err(messages[0]);
  } else if (messages.length > 1) {
    toast.err(t('auth.validation.checkFormErrors'));
  }
}

/** Email+password → token; once a token is stored, returns to the page that sent the visitor here. */
export function LoginPage() {
  const { t } = useTranslation();
  usePageTitle(t('auth.login.title'));
  const token = useAuthToken();
  const location = useLocation();
  const loginMutation = useLoginMutation();
  const [showPassword, setShowPassword] = useState(false);
  const {
    register,
    handleSubmit,
    formState: { errors },
  } = useForm<LoginFormValues>({ resolver: zodResolver(loginSchema) });

  const state = (location.state as LoginLocationState | null) ?? null;

  if (token) {
    const from = state?.from ?? '/runs';
    return <Navigate to={from} replace />;
  }

  const onSubmit = handleSubmit(
    (values) =>
      loginMutation.mutate(values, {
        onError: (error) => {
          toast.err(loginFailureText(error, t));
        },
      }),
    (fieldErrors) => notifyLoginValidationError(fieldErrors, t),
  );

  const serverError = loginMutation.error ? loginFailureText(loginMutation.error, t) : undefined;

  return (
    <AuthShell>
      {isTotpChallenge(loginMutation.data) ? (
        <TotpCodeStep onBack={() => loginMutation.reset()} />
      ) : (
        <div className="auth-shell__form-inner">
          {state?.reason === 'logged_out' && (
            <output className="auth-status-banner auth-status-banner--success">
              <CheckCircle aria-hidden="true" size={18} />
              <span>{t('auth.login.loggedOutBanner')}</span>
            </output>
          )}
          {state?.reason === 'session_expired' && (
            <output className="auth-status-banner auth-status-banner--warning">
              <ClockCountdown aria-hidden="true" size={18} />
              <span>{t('auth.login.sessionExpiredBanner')}</span>
            </output>
          )}

          <header className="auth-shell__form-header">
            <span className="auth-shell__eyebrow">{t('auth.login.eyebrow')}</span>
            <h1>{t('auth.login.title')}</h1>
            <p>{t('auth.login.subtitle')}</p>
          </header>

          <form
            onSubmit={onSubmit}
            noValidate
            aria-label={t('auth.login.title')}
            className="auth-form"
          >
            <div className="auth-form__field">
              <label htmlFor="login-email" className="auth-form__label">
                {t('auth.login.email')}
              </label>
              <input
                id="login-email"
                type="email"
                autoComplete="username"
                className={`auth-form__input${errors.email ? ' is-invalid' : ''}`}
                placeholder={t('auth.login.emailPlaceholder')}
                {...register('email')}
              />
              {errors.email?.message && (
                <p className="auth-form__error" role="alert">
                  <WarningCircle aria-hidden="true" size={14} />
                  {t(errors.email.message)}
                </p>
              )}
            </div>

            <div className="auth-form__field">
              <label htmlFor="login-password" className="auth-form__label">
                {t('auth.login.password')}
              </label>
              <div className="auth-form__password-wrap">
                <input
                  id="login-password"
                  type={showPassword ? 'text' : 'password'}
                  autoComplete="current-password"
                  className={`auth-form__input${errors.password ? ' is-invalid' : ''}`}
                  placeholder="••••••••"
                  {...register('password')}
                />
                <PasswordRevealButton
                  revealed={showPassword}
                  onToggle={() => setShowPassword((prev) => !prev)}
                  showLabel={t('auth.login.showPassword')}
                  hideLabel={t('auth.login.hidePassword')}
                />
              </div>
              {errors.password?.message && (
                <p className="auth-form__error" role="alert">
                  <WarningCircle aria-hidden="true" size={14} />
                  {t(errors.password.message)}
                </p>
              )}
            </div>

            {serverError && (
              <p className="auth-form__error auth-form__error--server" role="alert">
                <WarningCircle aria-hidden="true" size={14} />
                {serverError}
              </p>
            )}

            <button
              type="submit"
              className="auth-form__submit"
              disabled={loginMutation.isPending}
            >
              {loginMutation.isPending ? (
                <>
                  <CircleNotch aria-hidden="true" size={16} className="auth-form__spinner" />
                  {t('auth.login.submitting')}
                </>
              ) : (
                <>
                  {t('auth.login.submit')}
                  <ArrowRight aria-hidden="true" size={16} />
                </>
              )}
            </button>
          </form>

          <footer className="auth-shell__form-foot">
            <span>{t('auth.login.needAccess')}</span>
            <a href="mailto:ops@flow-cortex.app">{t('auth.login.contactOwner')}</a>
          </footer>
        </div>
      )}
    </AuthShell>
  );
}
