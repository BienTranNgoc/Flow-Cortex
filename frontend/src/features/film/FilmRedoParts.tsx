import type { FilmItem } from '@flow-cortex/api-client';
import { useTranslation } from 'react-i18next';
import { activeLocale } from '../../lib/i18n';
import { formatCredits } from '../credits/formatCredits';
import { failureText } from './filmModel';

interface PaidButtonProps {
  readonly label: string;
  /** The scene, line or speaker acted on, for the accessible name. */
  readonly of: string;
  /** `null` when not known, `undefined` when there is none to show. */
  readonly price: number | null | undefined;
  /** It cannot be pressed now although it has a price. */
  readonly held: boolean;
  readonly sending: boolean;
  readonly onPay: (price: number) => void;
}

/** A paid press on one item: it waits, and keeps the focus, while it cannot be pressed. */
export function PaidButton({ label, of, price, held, sending, onPay }: PaidButtonProps) {
  const { t } = useTranslation();
  return (
    <>
      <button
        type="button"
        className="cortex-btn cortex-btn--secondary film-btn"
        aria-disabled={price == null || held}
        aria-busy={sending}
        onClick={() => {
          if (price != null && !held) onPay(price);
        }}
      >
        <span>
          {label}
          <span className="visually-hidden"> {of}</span>
        </span>
        {price != null && (
          <span className="film-btn__price">
            {t('film.action.points', { price: formatCredits(price, activeLocale()) })}
          </span>
        )}
      </button>
      {(price === null || sending) && (
        <p className="film-muted" role="status">
          {t(sending ? 'film.action.sending' : 'film.action.noPrice')}
        </p>
      )}
    </>
  );
}

/** Codes whose usual sentence says that the film stopped, which a failed redo does not do. */
const OWN_REASON = {
  price_changed: 'film.redo.priceChanged',
  picture_unfit: 'film.redo.pictureUnfit',
} as const;

/** A later try failed, so the item still shows the earlier one. */
export function RedoFailed({ item }: Readonly<{ item: FilmItem }>) {
  const { t } = useTranslation();
  if (item.state !== 'DONE' || !item.failureCode) return null;
  return (
    <p className="film-bad">
      {t('film.redo.kept')}{' '}
      {item.failureCode in OWN_REASON
        ? t(OWN_REASON[item.failureCode as keyof typeof OWN_REASON])
        : failureText(item.failureCode, t)}
    </p>
  );
}
