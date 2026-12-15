import { useTranslation } from 'react-i18next';

interface UsageSwitchProps {
  readonly provider: string;
  /** Shown in the switch's name, so a screen reader hears which connection it changes. */
  readonly label: string;
  readonly checked: boolean;
  readonly pending: boolean;
  readonly onChange: (next: boolean) => void;
}

/** Whether runs may use the connection; it holds still while its own request is in flight. */
export function UsageSwitch({ provider, label, checked, pending, onChange }: Readonly<UsageSwitchProps>) {
  const { t } = useTranslation();
  const name = t('integrations.usage.label', { provider: label });
  return (
    <button
      type="button"
      role="switch"
      aria-checked={checked}
      aria-label={name}
      data-provider={provider}
      disabled={pending}
      className="integrations-switch"
      onClick={() => onChange(!checked)}
    >
      <span className="integrations-switch__track" aria-hidden="true">
        <span className="integrations-switch__thumb" />
      </span>
      <span className="integrations-switch__text" aria-hidden="true">
        {name}
      </span>
    </button>
  );
}
