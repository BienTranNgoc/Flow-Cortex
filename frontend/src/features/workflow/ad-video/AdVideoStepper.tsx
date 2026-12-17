import { Check } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';

export type AdVideoWizardStep = 'choose' | 'setup';

interface AdVideoStepperProps {
  step: AdVideoWizardStep;
  onBackToChoose?: () => void;
  disabled?: boolean;
}

export function AdVideoStepper({
  step,
  onBackToChoose,
  disabled = false,
}: Readonly<AdVideoStepperProps>) {
  const { t } = useTranslation();
  const step1Done = step === 'setup';

  return (
    <nav className="pv-stepper" aria-label={t('workflow.adVideo.wizard.stepperLabel')}>
      <ol className="pv-stepper-list">
        <li
          className={
            step1Done
              ? 'pv-stepper-item pv-stepper-item--done'
              : 'pv-stepper-item pv-stepper-item--active'
          }
          aria-current={step === 'choose' ? 'step' : undefined}
        >
          {step1Done && onBackToChoose ? (
            <button
              type="button"
              className="pv-stepper-btn"
              disabled={disabled}
              onClick={onBackToChoose}
            >
              <span className="pv-stepper-num" aria-hidden="true">
                <Check size={13} weight="bold" />
              </span>
              <span>{t('workflow.adVideo.wizard.step1')}</span>
            </button>
          ) : (
            <span className="pv-stepper-label">
              <span className="pv-stepper-num" aria-hidden="true">
                1
              </span>
              <span>{t('workflow.adVideo.wizard.step1')}</span>
            </span>
          )}
        </li>
        <li className="pv-stepper-sep" aria-hidden="true" />
        <li
          className={
            step === 'setup' ? 'pv-stepper-item pv-stepper-item--active' : 'pv-stepper-item'
          }
          aria-current={step === 'setup' ? 'step' : undefined}
        >
          <span className="pv-stepper-label">
            <span className="pv-stepper-num" aria-hidden="true">
              2
            </span>
            <span>{t('workflow.adVideo.wizard.step2')}</span>
          </span>
        </li>
        <li className="pv-stepper-sep" aria-hidden="true" />
        <li className="pv-stepper-item">
          <span className="pv-stepper-label">
            <span className="pv-stepper-num" aria-hidden="true">
              3
            </span>
            <span>{t('workflow.adVideo.wizard.step3')}</span>
          </span>
        </li>
      </ol>
    </nav>
  );
}
