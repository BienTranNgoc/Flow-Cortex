import { useEffect } from 'react';
import { useTranslation } from 'react-i18next';
import { ConnectorDialog } from './ConnectorDialog';
import { DisconnectConfirm } from './DisconnectConfirm';
import type { ConnectorCard } from './integrationsView';
import { UsageSwitch } from './UsageSwitch';

interface GoogleConnectionDialogProps {
  readonly open: boolean;
  readonly card: ConnectorCard | undefined;
  readonly usagePending: boolean;
  readonly onUsage: (next: boolean) => void;
  readonly onClose: () => void;
}

/** The connected Google account, its usage switch and Disconnect; it closes itself once the grant is gone. */
export function GoogleConnectionDialog({
  open,
  card,
  usagePending,
  onUsage,
  onClose,
}: Readonly<GoogleConnectionDialogProps>) {
  const { t } = useTranslation();
  const held = card?.hasConnection === true;

  useEffect(() => {
    if (open && !held) onClose();
  }, [open, held, onClose]);

  return (
    <ConnectorDialog open={open && held} title={t('integrations.google.title')} onClose={onClose}>
      {card && (
        <>
          <dl className="integrations-facts">
            <dt>{t('integrations.google.account')}</dt>
            <dd>{card.account}</dd>
          </dl>
          {card.state === 'connected' && (
            <>
              <UsageSwitch
                provider="google"
                label={card.label}
                checked={card.usageEnabled}
                pending={usagePending}
                onChange={onUsage}
              />
              <p className="integrations-hint">{t('integrations.usage.hint')}</p>
            </>
          )}
          <DisconnectConfirm
            provider="google"
            label={card.label}
            account={card.account}
            onDone={onClose}
          />
        </>
      )}
    </ConnectorDialog>
  );
}
