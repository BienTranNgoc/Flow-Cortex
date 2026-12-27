import { ApiError } from '@flow-cortex/api-client';
import { toast } from '@flow-cortex/ui-kit';
import { zodResolver } from '@hookform/resolvers/zod';
import type { TFunction } from 'i18next';
import { useEffect, useState } from 'react';
import { useForm } from 'react-hook-form';
import { Trans, useTranslation } from 'react-i18next';
import { Link, Navigate, useLocation, useNavigate, useSearchParams } from 'react-router-dom';
import { oauthEnabled } from '../../app/featureFlags';
import { OAuthButton } from '../../app/OAuthButton';
import { useFeatures } from '../../app/useFeatures';
import { activeLocale } from '../../lib/i18n';
import { AuthLink } from './AuthLink';
import { notifyAuthValidationError } from './authToast';
import { useAuthPose } from './authPose';
import { ResendConfirmation } from './ConfirmEmailPage';
import { loginSchema, type LoginFormValues } from './loginSchema';
import { nodiPeekState } from './nodiPeekState';
import { googleAuthorizeUrl, oauthErrorKey } from './oauth';
import { PasswordRevealButton } from './PasswordRevealButton';
import {
  accountLockedMessage,
  clearRememberedEmail,
  EMAIL_NOT_CONFIRMED,
  failureMessage,
  getRememberedEmail,
  lockedUntilFrom,
  problemCodeFrom,
  setRememberedEmail,
  submitState,
  useAuthToken,
  useLoginMutation,
} from './useAuth';

/** Router state other pages hand to sign-in: where to return, or a notice and the email to fill in. */
interface LoginState {
  from?: string;
  notice?: string;
  email?: string;
}

/** Only the inactive-account sentence links to help; the link carries no query value from the address bar. */
const HELP_FROM_INACTIVE_ACCOUNT = '?oauth_error=account_inactive&help=home';

function localTime(date: Date): string {
  const pad = (value: number) => String(value).padStart(2, '0');
  return `${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

/** Only a 401 means the email or password is wrong; any other refusal is not the visitor's typo. */
function isWrongCredentials(error: unknown): boolean {
  return error instanceof ApiError && error.status === 401;
}

function loginServerErrorText(error: unknown, t: TFunction): string {
  if (problemCodeFrom(error) === EMAIL_NOT_CONFIRMED) {
    return t('auth.login.emailNotConfirmed');
  }
  if (isWrongCredentials(error)) {
    return (
      failureMessage({ error }, t, 'auth.login.failedFallback') ?? t('auth.login.failedFallback')
    );
  }
  const lockedText = accountLockedMessage(error, t, activeLocale());
  if (lockedText) return lockedText;
  const lockedUntil = lockedUntilFrom(error);
  if (lockedUntil) return t('auth.login.locked', { time: localTime(lockedUntil) });
  return failureMessage({ error }, t, 'auth.login.retryLater') ?? t('auth.login.retryLater');
}

function otherLoginFailure(
  mutation: ReturnType<typeof useLoginMutation>,
  t: TFunction,
  passwordReset: boolean,
) {
  const lockedUntil = lockedUntilFrom(mutation.error);
  const lockedText = accountLockedMessage(mutation.error, t, activeLocale());
  if (!lockedUntil) return lockedText ?? failureMessage(mutation, t, 'auth.login.retryLater');

  const resetLink = <AuthLink to="/forgot-password">{null}</AuthLink>;
  if (lockedText) {
    return (
      <>
        {lockedText}
        {passwordReset && (
          <>
            {' '}
            <Trans i18nKey="auth.login.lockedResetOffer" components={{ reset: resetLink }} />
          </>
        )}
      </>
    );
  }
  return passwordReset ? (
    <Trans
      i18nKey="auth.login.lockedWithReset"
      values={{ time: localTime(lockedUntil) }}
      components={{ reset: resetLink }}
    />
  ) : (
    t('auth.login.locked', { time: localTime(lockedUntil) })
  );
}

export function LoginPage() {
  const { t } = useTranslation();
  const token = useAuthToken();
  const location = useLocation();
  const navigate = useNavigate();
  const [searchParams] = useSearchParams();
  const { passwordReset, supportWidget } = useFeatures();
  const loginMutation = useLoginMutation();
  const [submitSucceeded, setSubmitSucceeded] = useState(false);
  const [editedSinceSubmit, setEditedSinceSubmit] = useState(false);
  const [submittedOnce, setSubmittedOnce] = useState(false);
  const [focused, setFocused] = useState<'email' | 'password' | null>(null);
  const [passwordShown, setPasswordShown] = useState(false);
  const [shake, setShake] = useState(false);
  const state = location.state as LoginState | null;
  const {
    register,
    handleSubmit,
    watch,
    setFocus,
    formState: { errors },
  } = useForm<LoginFormValues>({
    resolver: zodResolver(loginSchema),
    defaultValues: { email: state?.email ?? getRememberedEmail(), password: '', rememberMe: true },
  });
  const returnTo = state?.from ?? '/';
  const [notice, setNotice] = useState(state?.notice);

  // The browser restores history state on reload, so the notice leaves it once shown; the email stays.
  useEffect(() => {
    if (state?.notice === undefined) return;
    const { notice: _shown, ...kept } = state;
    navigate(
      { pathname: location.pathname, search: location.search },
      { replace: true, state: kept },
    );
  }, [state, location.pathname, location.search, navigate]);

  const { error: loginError } = loginMutation;
  useEffect(() => {
    if (isWrongCredentials(loginError)) {
      setFocus('password');
    }
  }, [loginError, setFocus]);

  const failed = loginMutation.isError && !editedSinceSubmit;
  const notConfirmed = failed && problemCodeFrom(loginMutation.error) === EMAIL_NOT_CONFIRMED;
  const wrongCredentials = failed && !notConfirmed && isWrongCredentials(loginMutation.error);
  const otherFailure = failed && !notConfirmed && !wrongCredentials;
  const isPending = loginMutation.isPending;
  useAuthPose(nodiPeekState({ focused, pending: isPending, failed, succeeded: submitSucceeded }));

  if (token) {
    return <Navigate to={returnTo} replace />;
  }

  const onSubmit = handleSubmit(
    (values) => {
      if (values.rememberMe) {
        setRememberedEmail(values.email);
      } else {
        clearRememberedEmail();
      }
      setEditedSinceSubmit(false);
      loginMutation.mutate(values, {
        onSuccess: (outcome) => {
          if (outcome.kind === 'totp') {
            navigate('/login/totp', { state: { from: returnTo, focusHeading: true } });
            return;
          }
          setSubmitSucceeded(true);
        },
        onError: (error) => {
          setNotice(undefined);
          setShake(isWrongCredentials(error));
          toast.err(loginServerErrorText(error, t));
        },
      });
    },
    (fieldErrors) => notifyAuthValidationError(fieldErrors, t),
  );

  // The Google message describes the redirect that opened the page, not any later attempt.
  const oauthError = submittedOnce ? null : searchParams.get('oauth_error');
  // A link to a panel that never opens would be a dead end, so the sentence stays plain text.
  const helpLink = supportWidget ? <Link to={{ search: HELP_FROM_INACTIVE_ACCOUNT }} /> : <></>;
  const alertBody = (() => {
    if (notConfirmed) return t('auth.login.emailNotConfirmed');
    if (wrongCredentials) return failureMessage(loginMutation, t, 'auth.login.failedFallback');
    if (otherFailure) return otherLoginFailure(loginMutation, t, passwordReset);
    if (oauthError === 'account_inactive') {
      return <Trans i18nKey="auth.oauthError.accountInactive" components={{ help: helpLink }} />;
    }
    return oauthError ? t(oauthErrorKey(oauthError)) : undefined;
  })();
  const dataState = submitState(submitSucceeded, isPending);

  const buttonLabel = (() => {
    if (submitSucceeded) return t('auth.login.succeeded');
    if (isPending) return t('auth.login.submitting');
    return t('auth.login.submit');
  })();

  const markEdited = () => {
    setEditedSinceSubmit(true);
    setShake(false);
  };
  const emailField = register('email', { onChange: markEdited });
  const passwordField = register('password', { onChange: markEdited });
  const credentialsDescribedBy = (() => {
    if (errors.password) return 'login-password-error';
    if (wrongCredentials) return 'login-alert';
    return undefined;
  })();

  return (
    <>
      <h1 className="auth-title" tabIndex={-1}>
        {t('auth.login.title')}{' '}
        <span className="auth-title__accent">{t('auth.login.titleAccent')}</span>
      </h1>
      <p className="auth-subtitle">{t('auth.login.subtitle')}</p>

      {notice && (
        <output className="auth-status">
          {notice}
        </output>
      )}

      {alertBody && (
        <div id="login-alert" role="alert" className="auth-alert">
          <p>{alertBody}</p>
          {wrongCredentials && (
            <p>
              {t('auth.login.newHere')}{' '}
              <AuthLink to="/register">{t('auth.login.createAccount')}</AuthLink>
            </p>
          )}
          {wrongCredentials && oauthEnabled() && <p>{t('auth.login.googleHint')}</p>}
        </div>
      )}
      {notConfirmed && loginMutation.variables && (
        <ResendConfirmation email={loginMutation.variables.email} autoFocus />
      )}

      <form
        onSubmit={(event) => {
          setSubmittedOnce(true);
          return onSubmit(event);
        }}
        noValidate
        aria-label={t('auth.login.formLabel')}
      >
        <div className="auth-field">
          <label htmlFor="login-email" className="auth-label">
            {t('auth.login.emailLabel')}
          </label>
          <div className="auth-control">
            <input
              id="login-email"
              type="email"
              className="auth-input"
              autoComplete="username"
              placeholder={t('auth.login.emailPlaceholder')}
              disabled={isPending}
              aria-invalid={errors.email ? 'true' : 'false'}
              aria-describedby={errors.email ? 'login-email-error' : undefined}
              {...emailField}
              onFocus={() => setFocused('email')}
              onBlur={(event) => {
                setFocused(null);
                return emailField.onBlur(event);
              }}
            />
          </div>
          {errors.email?.message && (
            <p id="login-email-error" role="alert" className="auth-error">
              {t(errors.email.message)}
            </p>
          )}
        </div>
        <div className="auth-field">
          <label htmlFor="login-password" className="auth-label">
            {t('auth.login.passwordLabel')}
          </label>
          <div className="auth-control">
            <input
              id="login-password"
              type={passwordShown ? 'text' : 'password'}
              className={shake ? 'auth-input auth-input--shake' : 'auth-input'}
              autoComplete="current-password"
              placeholder={t('auth.login.passwordPlaceholder')}
              disabled={isPending}
              aria-invalid={errors.password || wrongCredentials ? 'true' : 'false'}
              aria-describedby={credentialsDescribedBy}
              onAnimationEnd={() => setShake(false)}
              {...passwordField}
              onFocus={() => setFocused('password')}
              onBlur={(event) => {
                setFocused(null);
                return passwordField.onBlur(event);
              }}
            />
            <PasswordRevealButton
              shown={passwordShown}
              controlsId="login-password"
              onToggle={() => setPasswordShown((shown) => !shown)}
            />
          </div>
          {errors.password?.message && (
            <p id="login-password-error" role="alert" className="auth-error">
              {t(errors.password.message)}
            </p>
          )}
        </div>
        <div className="auth-row">
          <label className="auth-remember" htmlFor="login-remember">
            <input id="login-remember" type="checkbox" {...register('rememberMe')} />
            <span>{t('auth.login.rememberMe')}</span>
          </label>
          {passwordReset ? (
            <AuthLink to="/forgot-password" className="forgot-password-link">
              {t('auth.login.forgotPassword')}
            </AuthLink>
          ) : (
            <span
              className="auth-link forgot-password-link forgot-password-link--disabled"
              title={t('auth.login.forgotPasswordDisabled')}
            >
              {t('auth.login.forgotPassword')}
            </span>
          )}
        </div>
        <button
          className="auth-btn auth-btn--primary"
          type="submit"
          data-state={dataState}
          disabled={isPending}
          aria-busy={isPending}
        >
          {isPending && <span className="auth-spinner" aria-hidden="true" />}
          {buttonLabel}
        </button>
      </form>

      {oauthEnabled() && (
        <>
          <hr className="auth-divider" />
          <p className="auth-hint">{t('auth.login.googleHint')}</p>
          <OAuthButton
            provider="google"
            label={t('auth.login.google')}
            href={googleAuthorizeUrl(watch('rememberMe'), returnTo)}
            className="auth-btn auth-btn--google"
          />
        </>
      )}

      <p className="auth-footnote">
        {t('auth.login.newHere')}{' '}
        <AuthLink to="/register">{t('auth.login.createAccount')}</AuthLink>
      </p>
      <p className="auth-footnote">
        {t('auth.login.noPassword')}{' '}
        <AuthLink to="/set-password">{t('auth.login.emailMeLink')}</AuthLink>
      </p>
    </>
  );
}
