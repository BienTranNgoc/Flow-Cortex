import { ApiError, type AdminSetting } from '@flow-cortex/api-client';
import type { TFunction } from 'i18next';
import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { formatVietnamTime } from '../support/vietnamTime';
import { LowerValueDialog } from './LowerValueDialog';
import { SettingHistory } from './SettingHistory';
import { loweringToConfirm, type Lowering } from './settingConfirmation';
import { parseSettingInput } from './settingInput';
import { useResetSetting, useUpdateSetting } from './useSettings';

/** The server sends the largest integer for a value without an upper limit. */
const NO_UPPER_LIMIT = 2_147_483_647;

interface SettingRowProps {
  readonly setting: AdminSetting;
  readonly canUpdate: boolean;
}

/** The refused-value text the server wrote in the caller's language, else the generic save failure. */
function refusal(error: unknown): string | undefined {
  return error instanceof ApiError && error.status === 422 ? error.problem?.errors?.value : undefined;
}

/** Who last changed the stored value and when, or null when it was never changed. */
function changeNote(t: TFunction, setting: AdminSetting): string | null {
  if (!setting.updatedAt) return null;
  const key = setting.updatedBy ? 'settings.changedBy' : 'settings.changedAt';
  return t(key, { email: setting.updatedBy, at: formatVietnamTime(setting.updatedAt) });
}

/** A lowering the admin has not confirmed yet: the change it releases and the button that asked. */
interface HeldChange {
  readonly lowering: Lowering;
  readonly run: () => void;
  readonly opener: HTMLButtonElement | null;
}

export function SettingRow({ setting, canUpdate }: Readonly<SettingRowProps>) {
  const { t } = useTranslation();
  const controlId = useId();
  const messageId = useId();
  const update = useUpdateSetting(setting.key);
  const reset = useResetSetting(setting.key);
  const decided = setting.decidedValue;
  const [draft, setDraft] = useState(String(decided));
  const [bounds, setBounds] = useState<string | null>(null);
  const [held, setHeld] = useState<HeldChange | null>(null);
  const saveButton = useRef<HTMLButtonElement>(null);
  const resetButton = useRef<HTMLButtonElement>(null);
  const focusAfterDialog = useRef<HTMLButtonElement | null>(null);
  const busy = update.isPending || reset.isPending;
  const isSwitch = setting.type === 'SWITCH';

  useEffect(() => {
    setDraft(String(decided));
    setBounds(null);
  }, [decided]);

  useEffect(() => {
    if (held === null) {
      focusAfterDialog.current?.focus();
      focusAfterDialog.current = null;
    }
  }, [held]);

  const label = t(`settings.keys.${setting.key}.label`, { defaultValue: setting.key });
  const help = t(`settings.keys.${setting.key}.help`, { defaultValue: '' });
  const min = setting.min ?? 1;
  const max = setting.max ?? Number.MAX_SAFE_INTEGER;
  const failure = update.error ?? reset.error;
  const message =
    bounds ??
    (failure ? (refusal(failure) ?? t('settings.saveFailed')) : null);

  const save = (value: number | boolean) => {
    reset.reset();
    update.mutate(value);
  };

  /** Runs `send` now, or holds it behind the confirmation when `next` would lower the value. */
  const release = (next: unknown, opener: HTMLButtonElement | null, send: () => void) => {
    const lowering = loweringToConfirm(setting.key, setting.value, next);
    if (lowering) setHeld({ lowering, run: send, opener });
    else send();
  };

  const submitNumber = (event: FormEvent) => {
    event.preventDefault();
    if (busy) return;
    const parsed = parseSettingInput(draft, min, max);
    if (!parsed.ok) {
      setBounds(t('settings.integerRange', { min: parsed.min, max: parsed.max }));
      return;
    }
    setBounds(null);
    const value = parsed.value;
    release(value, saveButton.current, () => save(value));
  };

  const resetToConfigured = () => {
    if (busy) return;
    release(setting.configuredValue, resetButton.current, () => {
      update.reset();
      setBounds(null);
      reset.mutate();
    });
  };

  const closeDialog = (change: HeldChange) => {
    focusAfterDialog.current = change.opener;
    setHeld(null);
  };

  const toggle = (value: boolean) => {
    if (busy) return;
    save(value);
  };

  const change = changeNote(t, setting);
  const describedBy = message ? messageId : undefined;
  const range =
    !isSwitch && setting.min != null && setting.max != null && setting.max < NO_UPPER_LIMIT
      ? t('settings.bounds', { min: setting.min, max: setting.max })
      : null;

  const renderControl = () => {
    if (isSwitch) {
      return (
        <input
          id={controlId}
          type="checkbox"
          role="switch"
          checked={decided === true}
          disabled={!canUpdate}
          aria-disabled={busy}
          aria-describedby={describedBy}
          onChange={(event) => toggle(event.target.checked)}
        />
      );
    }
    if (setting.type === 'ENUM') {
      return <output id={controlId}>{String(decided)}</output>;
    }
    return (
      <form className="settings-number" onSubmit={submitNumber} noValidate>
        <input
          id={controlId}
          type="text"
          inputMode="numeric"
          value={draft}
          readOnly={!canUpdate}
          aria-invalid={message !== null}
          aria-describedby={describedBy}
          onChange={(event) => {
            setDraft(event.target.value);
            setBounds(null);
          }}
        />
        {canUpdate && (
          <button
            ref={saveButton}
            type="submit"
            className="cortex-admin-btn cortex-admin-btn--primary cortex-admin-btn--sm"
            aria-disabled={busy || draft.trim() === String(decided)}
          >
            {t(update.isPending ? 'settings.saving' : 'settings.save')}
          </button>
        )}
      </form>
    );
  };

  return (
    <li className="settings-item" data-setting={setting.key}>
      <div className="settings-item-head">
        <div>
          <label htmlFor={controlId} className="settings-item-label">
            {label}
          </label>
          {(help || range) && (
            <p className="settings-muted">
              {help}
              {help && range && ' '}
              {range && <span>{range}</span>}
            </p>
          )}
        </div>
        {renderControl()}
      </div>

      {setting.source !== 'CONFIGURED' && setting.source !== 'DEFAULT' && (
        <p className="settings-meta">
          <span
            className={`cortex-admin-pill ${setting.source === 'STORED' ? '' : 'cortex-admin-pill--muted'}`}
          >
            {t(`settings.source.${setting.source}`)}
          </span>
        </p>
      )}
      {setting.source === 'VETOED' && (
        <p className="cortex-admin-pill cortex-admin-pill--warning settings-notice">
          {t('settings.vetoedNote')}
        </p>
      )}
      {setting.source === 'DEGRADED' && (
        <p className="cortex-admin-pill cortex-admin-pill--warning settings-notice">
          {t('settings.degradedNote')}
        </p>
      )}
      {change && <p className="settings-muted">{change}</p>}
      {message && (
        <p id={messageId} role="alert" className="cortex-admin-form-error">
          {message}
        </p>
      )}
      {canUpdate && setting.storedValue != null && (
        <button
          ref={resetButton}
          type="button"
          className="cortex-admin-btn cortex-admin-btn--ghost cortex-admin-btn--sm"
          aria-disabled={busy}
          onClick={resetToConfigured}
        >
          {t('settings.reset')}
        </button>
      )}
      <SettingHistory setting={setting} />
      {held && (
        <LowerValueDialog
          lowering={held.lowering}
          pending={busy}
          onConfirm={() => {
            held.run();
            closeDialog(held);
          }}
          onCancel={() => closeDialog(held)}
        />
      )}
    </li>
  );
}
