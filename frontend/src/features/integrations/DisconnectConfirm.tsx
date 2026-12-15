import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useDisconnect } from './useDisconnect';

interface DisconnectConfirmProps {
  readonly provider: string;
  readonly label: string;
  /** The Google email or bot name the member would lose; null when the connection has none. */
  readonly account: string | null;
  /** Called once the connection is gone. */
  readonly onDone: () => void;
}

/** Disconnect with an inline confirmation that names the integration and the account. */
export function DisconnectConfirm({
  provider,
  label,
  account,
  onDone,
}: Readonly<DisconnectConfirmProps>) {
  const { t } = useTranslation();
  const [asking, setAsking] = useState(false);
  const { busy, error, run, reset } = useDisconnect(provider);

  if (!asking) {
    return (
      <button type="button" className="integrations-danger" onClick={() => setAsking(true)}>
        {t('integrations.actions.disconnect')}
      </button>
    );
  }

  return (
    <div className="integrations-confirm" role="group" aria-label={label}>
      <p>
        {account
          ? t('integrations.disconnect.confirm', { provider: label, account })
          : t('integrations.disconnect.confirmNoAccount', { provider: label })}
      </p>
      {error && <p role="alert">{error}</p>}
      <div className="integrations-actions">
        <button
          type="button"
          disabled={busy}
          onClick={() => {
            reset();
            setAsking(false);
          }}
        >
          {t('integrations.disconnect.keep')}
        </button>
        <button
          type="button"
          className="integrations-danger"
          disabled={busy}
          aria-busy={busy}
          onClick={() => {
            void run().then((done) => {
              if (done) onDone();
            });
          }}
        >
          {busy ? t('integrations.disconnect.busy') : t('integrations.disconnect.yes')}
        </button>
      </div>
    </div>
  );
}
