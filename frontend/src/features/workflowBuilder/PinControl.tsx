import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import type { StepModelOption, StepType } from '@flow-cortex/api-client';
import type { StepConfig } from './builderApi';
import './WorkflowBuilderPage.css';

type Choice = 'default' | 'tier' | 'model';

interface PinControlProps {
  /** The step type's published entry: its pin options. */
  readonly entry: StepType;
  /** The step's settings as last typed; the pin is read from and written back into it. */
  readonly config: StepConfig;
  readonly readOnly: boolean;
  /** The settings with the pin changed: at most one of `model` and `tier`, every other key kept. */
  readonly onChange: (next: StepConfig) => void;
}

const text = (value: unknown): string | undefined =>
  typeof value === 'string' && value !== '' ? value : undefined;

/** The config with the pin set to `model` or `tier`, or with neither when `pin` is `null`. */
function withPin(config: StepConfig, pin: { model: string } | { tier: string } | null): StepConfig {
  const { model: _model, tier: _tier, ...rest } = config;
  return pin ? { ...rest, ...pin } : rest;
}

function modelLabel(option: StepModelOption): string {
  const maker = option.vendorLabel ?? option.makerLabel;
  return maker ? `${option.modelKey} · ${maker}` : option.modelKey;
}

/**
 * The model pin of a step. A type that routes by pin offers Default (no pin), By tier and Specific model;
 * one whose pin is required offers the model list alone. A stored pin the catalog no longer offers stays,
 * marked as switched off. A stored pin on a type with no pin options is explained and can be removed.
 * Every change writes one config with at most one of `model` and `tier`.
 */
export function PinControl({ entry, config, readOnly, onChange }: Readonly<PinControlProps>) {
  const { t } = useTranslation();
  const groupId = useId();
  const tierId = useId();
  const modelId = useId();
  const [picked, setPicked] = useState<{ value: Choice; key: string } | null>(null);
  const { models, tiers, required } = entry.pin;
  const storedModel = text(config['model']);
  const storedTier = text(config['tier']);

  if (models.length === 0) {
    if (!storedModel && !storedTier) return null;
    return (
      <div className="wb-pin wb-pin--unused" role="note">
        <p>{t('workflowBuilder.pin.unused')}</p>
        <button type="button" disabled={readOnly} onClick={() => onChange(withPin(config, null))}>
          {t('workflowBuilder.pin.remove')}
        </button>
      </div>
    );
  }

  let stored: Choice = 'default';
  if (required || storedModel) stored = 'model';
  else if (storedTier) stored = 'tier';
  // A pick holds only while the stored pin is the one it was made over (Advanced or a conflict may rewrite it).
  const pinKey = `${storedModel ?? ''}|${storedTier ?? ''}`;
  const choice = picked?.key === pinKey ? picked.value : stored;
  // Default writes at once. By tier / Specific model only open their list: nothing is written until a
  // value is chosen, so a half-made choice is never saved (the panel saves on blur) as a pin nobody picked.
  const choose = (next: Choice) => {
    if (next === 'default') {
      setPicked(null);
      onChange(withPin(config, null));
    } else {
      setPicked({ value: next, key: pinKey });
    }
  };

  const modelSelect = (
    <div className="field">
      <label htmlFor={modelId}>
        {t('workflowBuilder.pin.model')}
        {required && <span aria-hidden="true"> *</span>}
      </label>
      <select
        id={modelId}
        value={storedModel ?? ''}
        required={required}
        disabled={readOnly}
        onChange={(event) => {
          const value = event.target.value;
          onChange(withPin(config, value === '' ? null : { model: value }));
        }}
      >
        {!storedModel && <option value="">{t('workflowBuilder.pin.choose')}</option>}
        {models.map((option) => (
          <option key={option.modelKey} value={option.modelKey}>
            {modelLabel(option)}
          </option>
        ))}
        {storedModel && !models.some((option) => option.modelKey === storedModel) && (
          <option value={storedModel}>
            {t('workflowBuilder.pin.switchedOff', { value: storedModel })}
          </option>
        )}
      </select>
    </div>
  );

  if (required) return <div className="wb-pin">{modelSelect}</div>;

  const tierName = (tier: string) => t(`workflowBuilder.pin.tierName.${tier}`, { defaultValue: tier });
  const choices: { value: Choice; label: string }[] = [
    { value: 'default', label: t('workflowBuilder.pin.default') },
    ...(tiers.length > 0 ? [{ value: 'tier' as const, label: t('workflowBuilder.pin.byTier') }] : []),
    { value: 'model', label: t('workflowBuilder.pin.byModel') },
  ];
  return (
    <div className="wb-pin">
      <div role="radiogroup" aria-labelledby={groupId} className="wb-pin__choices">
        <span id={groupId} className="wb-pin__legend">
          {t('workflowBuilder.pin.group')}
        </span>
        {choices.map((item) => (
          <label key={item.value} className="wb-pin__choice">
            <input
              type="radio"
              name={groupId}
              checked={choice === item.value}
              disabled={readOnly}
              onChange={() => choose(item.value)}
            />
            {item.label}
          </label>
        ))}
      </div>
      {choice === 'tier' && (
        <div className="field">
          <label htmlFor={tierId}>{t('workflowBuilder.pin.tier')}</label>
          <select
            id={tierId}
            value={storedTier ?? ''}
            disabled={readOnly}
            onChange={(event) => {
              const value = event.target.value;
              onChange(withPin(config, value === '' ? null : { tier: value }));
            }}
          >
            {!storedTier && <option value="">{t('workflowBuilder.pin.chooseTier')}</option>}
            {tiers.map((tier) => (
              <option key={tier} value={tier}>
                {tierName(tier)}
              </option>
            ))}
            {storedTier && !tiers.includes(storedTier) && (
              <option value={storedTier}>
                {t('workflowBuilder.pin.switchedOff', { value: storedTier })}
              </option>
            )}
          </select>
        </div>
      )}
      {choice === 'model' && modelSelect}
    </div>
  );
}
