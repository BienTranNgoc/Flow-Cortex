import { useTranslation } from 'react-i18next';
import type { Delivery } from './deliveryModel';

/** Where the message went, and anything the member should know about it. */
export function DeliveryResult({ delivery }: Readonly<{ delivery: Delivery }>) {
  const { t } = useTranslation();
  return (
    <div className="result-delivery">
      <p>
        {delivery.alreadySent
          ? t('workflow.delivery.alreadySent')
          : t(`workflow.delivery.sent.${delivery.channel}`)}
      </p>
      {delivery.file && (
        <p>
          {t('workflow.delivery.file', {
            file: delivery.file,
            interpolation: { escapeValue: false },
          })}
        </p>
      )}
      {delivery.shortened && <p className="result-note">{t('workflow.delivery.shortened')}</p>}
      {delivery.mayRepeat && <p className="result-note">{t('workflow.delivery.mayRepeat')}</p>}
      {delivery.repeat && <p className="result-note">{t('workflow.delivery.repeat')}</p>}
    </div>
  );
}
