import { zodResolver } from '@hookform/resolvers/zod';
import { useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { useForm } from 'react-hook-form';
import { useTranslation } from 'react-i18next';
import { setToken } from '@flow-cortex/api-client';
import { ArrowRight, CircleNotch, Copy, SignOut, WarningCircle } from '@phosphor-icons/react';
import { usePageTitle } from '../../app/usePageTitle';
import { activeLocale } from '../../lib/i18n';
import { AuthShell } from './AuthShell';
import { totpFailure, totpFailureMessage } from './totpFailure';
import {
  enrollCodeSchema,
  stepUpPasswordSchema,
  type CodeFormValues,
  type StepUpPasswordValues,
} from './totpSchemas';
import { logout } from './useAuth';
import { useIsLocked } from './useIsLocked';
import { useEnableTotpMutation, useStartTotpSetupMutation, type TotpEnabled } from './useTotp';
import './twoFactorSetup.css';

const CODES_FILE_NAME = 'flow-cortex-recovery-codes.txt';

/** The secret in groups of four, the way an authenticator app shows it for typing by hand. */
function groupedKey(secret: string): string {
  return secret.match(/.{1,4}/g)?.join(' ') ?? secret;
}

function downloadCodes(codes: readonly string[]) {
  const objectUrl = URL.createObjectURL(
    new Blob([`${codes.join('\n')}\n`], { type: 'text/plain' }),
  );
  try {
    const anchor = document.createElement('a');
    anchor.href = objectUrl;
    anchor.download = CODES_FILE_NAME;
    document.body.appendChild(anchor);
    anchor.click();
    anchor.remove();
  } finally {
    URL.revokeObjectURL(objectUrl);
  }
}

/**
 * The only screen a console account that must have a second factor and has none can reach: scan,
 * confirm with a code, read the recovery codes once, then continue into the console on the session
 * that passed TOTP. The new token is kept back until "continue" so the codes stay on screen.
 */
export function TwoFactorSetupPage({ email }: Readonly<{ email: string | undefined }>) {
  const { t } = useTranslation();
  usePageTitle(t('auth.setup.title'));
  const queryClient = useQueryClient();
  const setup = useStartTotpSetupMutation();
  const enable = useEnableTotpMutation();

  const enableFailure = enable.error ? totpFailure(enable.error) : undefined;
  useEffect(() => {
    if (enableFailure?.kind === 'alreadyEnabled') {
      void queryClient.invalidateQueries({ queryKey: ['me'] });
    }
  }, [enableFailure?.kind, queryClient]);

  // Back to the password check: the secret, its proof or the setup itself is gone.
  const restart = () => {
    enable.reset();
    setup.reset();
  };
  const finish = (enabled: TotpEnabled) => {
    setToken(enabled.accessToken, true);
    void queryClient.invalidateQueries({ queryKey: ['me'] });
  };

  let step: 1 | 2 | 3 = 1;
  if (enable.data) {
    step = 3;
  } else if (setup.isSuccess) {
    step = 2;
  }

  const stepClass = (target: 1 | 2 | 3) => {
    if (step === target) return 'auth-stepper__item auth-stepper__item--active';
    if (step > target) return 'auth-stepper__item auth-stepper__item--done';
    return 'auth-stepper__item';
  };

  return (
    <AuthShell
      wide={step > 1}
      footer={
        <footer className="auth-shell__form-foot">
          {email && <span>{t('auth.setup.signedInAs', { email })}</span>}
          <button type="button" className="cortex-admin-btn" onClick={() => void logout()}>
            <SignOut aria-hidden="true" size={14} />
            {t('auth.setup.signOut')}
          </button>
        </footer>
      }
    >
      <nav className="auth-stepper" aria-label={t('auth.setup.title')}>
        <span className={stepClass(1)} aria-current={step === 1 ? 'step' : undefined}>
          {t('auth.setup.stepPassword')}
        </span>
        <span className={stepClass(2)} aria-current={step === 2 ? 'step' : undefined}>
          {t('auth.setup.stepQr')}
        </span>
        <span className={stepClass(3)} aria-current={step === 3 ? 'step' : undefined}>
          {t('auth.setup.stepCodes')}
        </span>
      </nav>
      <div className="auth-shell__form-inner">
        {enable.data ? (
          <RecoveryCodes enabled={enable.data} onContinue={() => finish(enable.data)} />
        ) : (
          <>
            <header className="auth-shell__form-header">
              <span className="auth-shell__eyebrow">{t('auth.setup.eyebrow')}</span>
              <h1>{t('auth.setup.title')}</h1>
              <p>{t('auth.setup.subtitle')}</p>
            </header>
            {setup.isSuccess ? (
              <ConfirmForm
                qrDataUrl={setup.data.qrDataUrl}
                secret={setup.data.secret}
                pending={enable.isPending}
                failure={enableFailure}
                onConfirm={(code) => enable.mutate({ code, stepUpProof: setup.data.enableProof })}
                onRestart={restart}
              />
            ) : (
              <PasswordForm
                pending={setup.isPending}
                failure={setup.error ? totpFailure(setup.error) : undefined}
                onSubmit={(password) => setup.mutate(password)}
              />
            )}
          </>
        )}
      </div>
    </AuthShell>
  );
}

interface PasswordFormProps {
  readonly pending: boolean;
  readonly failure: ReturnType<typeof totpFailure> | undefined;
  readonly onSubmit: (password: string) => void;
}

/** The password check that opens a setup; the password goes to the server once and is not kept. */
function PasswordForm({ pending, failure, onSubmit }: Readonly<PasswordFormProps>) {
  const { t } = useTranslation();
  const {
    register,
    handleSubmit,
    resetField,
    formState: { errors },
  } = useForm<StepUpPasswordValues>({ resolver: zodResolver(stepUpPasswordSchema) });
  const message = failure ? totpFailureMessage(failure, t, activeLocale()) : undefined;

  return (
    <form
      onSubmit={handleSubmit((values) => {
        onSubmit(values.password);
        resetField('password');
      })}
      noValidate
      aria-label={t('auth.setup.title')}
      className="auth-form"
    >
      <p className="two-factor-setup__note">{t('auth.setup.confirmHint')}</p>
      <div className="auth-form__field">
        <label htmlFor="setup-password" className="auth-form__label">
          {t('auth.setup.confirmLabel')}
        </label>
        <input
          id="setup-password"
          type="password"
          autoComplete="current-password"
          className={`auth-form__input${errors.password ? ' is-invalid' : ''}`}
          aria-invalid={errors.password ? true : undefined}
          aria-describedby={errors.password ? 'setup-password-error' : undefined}
          {...register('password')}
        />
        {errors.password?.message && (
          <p id="setup-password-error" className="auth-form__error" role="alert">
            <WarningCircle aria-hidden="true" size={14} />
            {t(errors.password.message)}
          </p>
        )}
      </div>
      {message && (
        <p className="auth-form__error auth-form__error--server" role="alert">
          <WarningCircle aria-hidden="true" size={14} />
          {message}
        </p>
      )}
      <button type="submit" className="auth-form__submit" disabled={pending}>
        {pending ? (
          <>
            <CircleNotch aria-hidden="true" size={16} className="auth-form__spinner" />
            {t('auth.setup.preparing')}
          </>
        ) : (
          <>
            {t('auth.setup.confirmSubmit')}
            <ArrowRight aria-hidden="true" size={16} />
          </>
        )}
      </button>
    </form>
  );
}

interface ConfirmFormProps {
  readonly qrDataUrl: string;
  readonly secret: string;
  readonly pending: boolean;
  readonly failure: ReturnType<typeof totpFailure> | undefined;
  readonly onConfirm: (code: string) => void;
  readonly onRestart: () => void;
}

function ConfirmForm({
  qrDataUrl,
  secret,
  pending,
  failure,
  onConfirm,
  onRestart,
}: Readonly<ConfirmFormProps>) {
  const { t } = useTranslation();
  const {
    register,
    handleSubmit,
    resetField,
    setFocus,
    formState: { errors },
  } = useForm<CodeFormValues>({ resolver: zodResolver(enrollCodeSchema) });
  const locked = useIsLocked(failure?.kind === 'locked' ? failure.lockedUntil : undefined);
  const message = failure ? totpFailureMessage(failure, t, activeLocale()) : undefined;

  const failureKind = failure?.kind;
  useEffect(() => {
    if (failureKind === 'invalid') {
      resetField('code');
      setFocus('code');
    }
  }, [failureKind, resetField, setFocus]);

  return (
    <form
      onSubmit={handleSubmit((values) => onConfirm(values.code))}
      noValidate
      aria-label={t('auth.setup.title')}
      className="auth-form"
    >
      <p className="two-factor-setup__note">{t('auth.setup.scan')}</p>
      <img className="two-factor-setup__qr" src={qrDataUrl} alt={t('auth.setup.qrAlt')} />
      <p className="two-factor-setup__key">
        <span>{t('auth.setup.manualKey')}</span>
        <code>{groupedKey(secret)}</code>
        <button
          type="button"
          className="cortex-admin-btn"
          onClick={() => void navigator.clipboard?.writeText(secret)}
        >
          <Copy aria-hidden="true" size={14} />
          {t('auth.setup.copyKey')}
        </button>
      </p>

      <div className="auth-form__field">
        <label htmlFor="setup-code" className="auth-form__label">
          {t('auth.setup.code')}
        </label>
        <input
          id="setup-code"
          type="text"
          inputMode="numeric"
          autoComplete="one-time-code"
          className={`auth-form__input${errors.code ? ' is-invalid' : ''}`}
          aria-invalid={errors.code ? true : undefined}
          aria-describedby={errors.code ? 'setup-code-error' : undefined}
          {...register('code')}
        />
        {errors.code?.message && (
          <p id="setup-code-error" className="auth-form__error" role="alert">
            <WarningCircle aria-hidden="true" size={14} />
            {t(errors.code.message)}
          </p>
        )}
      </div>

      {message && (
        <p className="auth-form__error auth-form__error--server" role="alert">
          <WarningCircle aria-hidden="true" size={14} />
          {message}
        </p>
      )}

      <button type="submit" className="auth-form__submit" disabled={pending || locked}>
        {pending ? (
          <>
            <CircleNotch aria-hidden="true" size={16} className="auth-form__spinner" />
            {t('auth.setup.submitting')}
          </>
        ) : (
          <>
            {t('auth.setup.submit')}
            <ArrowRight aria-hidden="true" size={16} />
          </>
        )}
      </button>
      {(failure?.kind === 'restart' || failure?.kind === 'stepUpExpired') && (
        <button type="button" className="cortex-admin-btn" onClick={onRestart}>
          {t('auth.setup.restart')}
        </button>
      )}
    </form>
  );
}

function RecoveryCodes({
  enabled,
  onContinue,
}: Readonly<{ enabled: TotpEnabled; onContinue: () => void }>) {
  const { t } = useTranslation();
  const [copy, setCopy] = useState<'idle' | 'copied' | 'failed'>('idle');
  const codes = enabled.recoveryCodes;

  const copyCodes = async () => {
    try {
      await navigator.clipboard.writeText(codes.join('\n'));
      setCopy('copied');
    } catch {
      setCopy('failed');
    }
  };

  return (
    <>
      <header className="auth-shell__form-header">
        <span className="auth-shell__eyebrow">{t('auth.setup.eyebrow')}</span>
        <h1>{t('auth.setup.codesTitle')}</h1>
        <p>{t('auth.setup.codesHint')}</p>
      </header>
      <ol className="two-factor-setup__codes" aria-label={t('auth.setup.codesTitle')}>
        {codes.map((code) => (
          <li key={code}>
            <code>{code}</code>
          </li>
        ))}
      </ol>
      <div className="two-factor-setup__actions">
        <button type="button" className="cortex-admin-btn" onClick={() => void copyCodes()}>
          {t('auth.setup.copy')}
        </button>
        <button type="button" className="cortex-admin-btn" onClick={() => downloadCodes(codes)}>
          {t('auth.setup.download')}
        </button>
      </div>
      <output className="two-factor-setup__note">
        {copy === 'copied' && t('auth.setup.copied')}
        {copy === 'failed' && t('auth.setup.copyFailed')}
      </output>
      <button type="button" className="auth-form__submit" onClick={onContinue}>
        {t('auth.setup.continue')}
        <ArrowRight aria-hidden="true" size={16} />
      </button>
    </>
  );
}
