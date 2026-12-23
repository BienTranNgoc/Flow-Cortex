import {
  ApiError,
  authHeaders,
  simulateTopupNotice,
  unwrap,
  SimulateNoticeRequestKind as Kind,
  type SimulatedNoticeResponse,
} from '@flow-cortex/api-client';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { foundOrder, topupKey } from './useTopups';

const SHORT_BY = 5_000;
const OVER_BY = 10_000;

interface Result {
  readonly text: string;
  readonly failed?: boolean;
}

/** Stands in for the bank's notice on the member's own order. */
export function TopupTestPanel({
  order,
  onResult,
}: Readonly<{
  order: Omit<SimulatedNoticeResponse, 'outcome'>;
  onResult: (text: string, moved: boolean, unsettled: boolean) => void;
}>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const queryClient = useQueryClient();
  const [chosen, setChosen] = useState<Kind>(Kind.exact);
  const [result, setResult] = useState<Result | null>(null);
  const paid = order.status === 'succeeded';
  let kind: Kind = chosen;
  if (paid) kind = Kind.resend_last;
  else if (chosen === Kind.resend_last && !order.hasNotice) kind = Kind.exact;

  const money = (value: number) => t('billing.amount', { amount: formatNumber(value, locale) });
  const report = (next: Result, moved = false, unsettled = false) => {
    setResult(next);
    onResult(next.text, moved, unsettled);
  };

  const describe = (answer: SimulatedNoticeResponse): Result => {
    switch (answer.outcome) {
      case 'paid':
        return { text: t('billing.topup.panel.paid') };
      case 'amount_mismatch':
        return {
          text: answer.mismatch
            ? t('billing.topup.panel.mismatch', { amount: money(answer.mismatch.receivedVnd) })
            : t('billing.topup.panel.pending'),
        };
      case 'not_matched':
        return {
          text: t(
            answer.status === 'expired'
              ? 'billing.topup.panel.notMatchedExpired'
              : 'billing.topup.panel.notMatched',
          ),
        };
      case 'already_processed':
        return { text: t('billing.topup.panel.alreadyProcessed') };
      case 'already_paid':
        return { text: t('billing.topup.panel.alreadyPaid') };
      default:
        return { text: t('billing.topup.panel.pending') };
    }
  };

  const simulate = useMutation({
    mutationFn: (sent: Kind) =>
      unwrap(simulateTopupNotice(order.id, { kind: sent }, authHeaders())),
    onMutate: () => setResult(null),
    onSuccess: async (answer) => {
      // A poll still in flight would put the older answer back over this one.
      await queryClient.cancelQueries({ queryKey: topupKey(order.id) });
      queryClient.setQueryData(topupKey(order.id), foundOrder(answer));
      void queryClient.invalidateQueries({ queryKey: ['billing', 'transactions'] });
      report(
        describe(answer),
        answer.outcome === 'paid' || answer.outcome === 'amount_mismatch',
        answer.outcome === 'pending',
      );
    },
    onError: (error) => {
      const code = error instanceof ApiError ? error.problem?.code : undefined;
      report({
        text: t(
          code === 'no_notice_to_resend'
            ? 'billing.topup.panel.nothingToResend'
            : 'billing.topup.panel.failed',
        ),
        failed: true,
      });
    },
  });

  const line = (amount: number) =>
    t('billing.topup.panel.line', { amount: money(amount), content: order.transferCode });
  const options = [
    { value: Kind.exact, key: 'exact', hint: line(order.amount) },
    { value: Kind.short, key: 'short', hint: line(order.amount - SHORT_BY) },
    { value: Kind.over, key: 'over', hint: line(order.amount + OVER_BY) },
    {
      value: Kind.wrong_content,
      key: 'wrongContent',
      hint: t('billing.topup.panel.wrongContentHint', { amount: money(order.amount) }),
    },
    {
      value: Kind.resend_last,
      key: 'resend',
      hint: order.hasNotice ? '' : t('billing.topup.panel.nothingToResend'),
    },
  ].filter((option) => !paid || option.value === Kind.resend_last);

  return (
    <section className="page-card topup-panel" aria-labelledby="topup-panel-title">
      <div className="topup-panel__head">
        <h2 className="page-section__title" id="topup-panel-title">
          {t('billing.topup.panel.title')}
        </h2>
        <span className="status-pill status-pill--draft">{t('billing.topup.test')}</span>
      </div>
      <p className="topup-note">{t('billing.topup.panel.text')}</p>
      <fieldset>
        <legend>{t('billing.topup.panel.legend')}</legend>
        {options.map((option) => (
          <label key={option.value} className="billing-check">
            <input
              type="radio"
              name="topup-notice"
              checked={kind === option.value}
              disabled={option.value === Kind.resend_last && !order.hasNotice}
              onChange={() => setChosen(option.value)}
            />
            <span>
              {t(`billing.topup.panel.option.${option.key}`)}
              <small>{option.hint}</small>
            </span>
          </label>
        ))}
      </fieldset>
      <button
        type="button"
        className="cortex-btn cortex-btn--primary"
        aria-busy={simulate.isPending}
        onClick={() => !simulate.isPending && simulate.mutate(kind)}
      >
        {t(simulate.isPending ? 'billing.topup.panel.sending' : 'billing.topup.panel.send')}
      </button>
      {result && (
        <p
          className={`topup-panel__result${result.failed ? ' topup-panel__result--error' : ''}`}
        >
          {result.text}
        </p>
      )}
    </section>
  );
}
