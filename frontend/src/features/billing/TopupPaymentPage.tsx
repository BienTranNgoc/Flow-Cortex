import type { OrderPlan, TopupOrderResponse } from '@flow-cortex/api-client';
import type { TFunction } from 'i18next';
import { useCallback, useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { PageHeading } from '../../app/PageHeading';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { useFeaturesQuery } from '../../app/useFeatures';
import { formatNumber } from '../../lib/format';
import { activeLocale, type Locale } from '../../lib/i18n';
import { useBalance } from '../credits/useBalance';
import {
  inRenewalWindow,
  isNextPeriodOrder,
  localized,
  planUpgradePath,
  PLANS_PATH,
  RENEW_PATH,
} from './plans';
import { paidOutcome, type CreditArrival } from './paidOutcome';
import { StatusChip } from './StatusChip';
import { TopupOpenDialog } from './TopupOpenDialog';
import { TopupTestPanel } from './TopupTestPanel';
import { TOPUPS_PATH, formatClock, remainingMs, safeReturnPath, withReturn } from './topups';
import { useOpenTopup } from './useOpenTopup';
import { useRunningPlan } from './useRunningPlan';
import {
  NOTICE_WATCH_MS,
  useBookedRefresh,
  useTick,
  useTopupCredit,
  useTopupOrder,
  useTopupsAvailable,
} from './useTopups';
import './billing.css';
import './topups.css';

const COPIED_MS = 2_000;

/** One order: its code and countdown, the test panel, and the paid result. */
export function TopupPaymentPage() {
  const { orderId = '' } = useParams();
  return <Payment key={orderId} orderId={orderId} />;
}

/** Text for assistive technology; cleared first so the same sentence is read again. */
function useAnnouncer() {
  const [message, setMessage] = useState('');
  const timer = useRef<number>();
  const say = useCallback((next: string) => {
    window.clearTimeout(timer.current);
    setMessage('');
    timer.current = window.setTimeout(() => setMessage(next), 60);
  }, []);
  useEffect(() => () => window.clearTimeout(timer.current), []);
  return { message, say };
}

type Say = (next: string) => void;
type ShownStatus = TopupOrderResponse['status'] | undefined;

/** Says when the order can no longer be read, and when it can again. */
function useConnectionAnnouncement(lost: boolean, say: Say) {
  const { t } = useTranslation();
  const wasLost = useRef(false);
  useEffect(() => {
    if (lost !== wasLost.current)
      say(t(lost ? 'billing.topup.pay.lost' : 'billing.topup.pay.back'));
    wasLost.current = lost;
  }, [lost, say, t]);
}

/** Says the last minutes and the expiry, and reads the order again once it expires. */
function useCountdownAnnouncements(
  status: ShownStatus,
  left: number,
  refetch: () => unknown,
  say: Say,
) {
  const { t } = useTranslation();
  const told = useRef(Number.POSITIVE_INFINITY);
  useEffect(() => {
    if (status !== 'pending') return;
    const minutes = Math.ceil(left / 60_000);
    const threshold = [1, 5].find((mark) => minutes <= mark);
    if (threshold === undefined || told.current <= threshold) return;
    told.current = threshold;
    say(
      minutes === 1
        ? t('billing.topup.pay.lastMinute')
        : t('billing.topup.pay.minutesLeft', { minutes }),
    );
  }, [status, left, say, t]);

  const previous = useRef(status);
  useEffect(() => {
    if (status === 'expired' && previous.current === 'pending') {
      say(`${t('billing.topup.pay.expired')} ${t('billing.topup.pay.expiredMore')}`);
      void refetch();
    }
    previous.current = status;
  }, [status, refetch, say, t]);
}

function usePaidAnnouncement(
  status: ShownStatus,
  order: TopupOrderResponse | undefined,
  credit: CreditArrival | undefined,
  say: Say,
) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const paid = status === 'succeeded' && order ? paidOutcome(order, credit, t, locale) : undefined;
  let paidMessage = '';
  if (order && paid) {
    paidMessage = paid.done
      ? [
          t('billing.topup.paid.title', { amount: formatNumber(order.amount, locale) }),
          ...paid.lines,
          ...(paid.balance ? [paid.balance] : []),
        ].join(' ')
      : paid.lines.join(' ');
  }
  useEffect(() => {
    if (paidMessage) say(paidMessage);
  }, [paidMessage, say]);
}

function Payment({ orderId }: Readonly<{ orderId: string }>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const [params] = useSearchParams();
  const returnTo = safeReturnPath(params.get('returnTo'));
  const packagesPath = withReturn(TOPUPS_PATH, returnTo);
  const [watchUntil, setWatchUntil] = useState(0);
  const lookup = useTopupOrder(orderId, watchUntil);
  const features = useFeaturesQuery();
  const available = useTopupsAvailable();
  const opener = useOpenTopup(returnTo);
  const now = useTick();
  const { message, say } = useAnnouncer();
  const grid = useRef<HTMLDivElement>(null);

  const found = lookup.data?.kind === 'found' ? lookup.data : undefined;
  const order = found?.order;
  const left = found ? remainingMs(found.order, found.receivedAt, now) : 0;
  let status = order?.status;
  if (status === 'pending' && left <= 0) status = 'expired';
  const plan: OrderPlan | null = order?.plan ?? null;
  const booked = status === 'succeeded' && plan?.outcome === 'scheduled';
  // A held or a booked plan adds no credits now, so none are waited for.
  const credit = useTopupCredit(
    orderId,
    status === 'succeeded' && plan?.outcome !== 'held' && !booked,
  );
  useBookedRefresh(orderId, booked);
  const running = useRunningPlan(plan !== null);
  const nextOrder = plan !== null && isNextPeriodOrder(order?.description ?? '');
  const navigate = useNavigate();
  // A plan order goes back to the plans, a top-up to the packages.
  const planPath = nextOrder && status !== 'succeeded' ? RENEW_PATH : PLANS_PATH;
  const backPath = withReturn(plan ? planPath : TOPUPS_PATH, returnTo);
  const lost = lookup.isError && order !== undefined;
  const off =
    (!features.isPending && !available) ||
    lookup.data?.kind === 'off' ||
    opener.failure?.kind === 'off';

  const refetch = lookup.refetch;
  useConnectionAnnouncement(lost, say);
  useCountdownAnnouncements(status, left, refetch, say);
  usePaidAnnouncement(status, order, credit, say);

  const heading = order && (
    <PageHeading
      title={t('billing.topup.pay.title')}
      lede={orderLede(order, t, locale)}
      actions={
        <>
          <StatusChip status={status ?? order.status} late={order.late} />
          <span className="status-pill status-pill--draft">{t('billing.topup.test')}</span>
        </>
      }
    />
  );

  return (
    <div className="billing-page billing-detail">
      <p className="visually-hidden" aria-live="polite">
        {message}
      </p>
      {order && !off && (
        <Link to={backPath} className="action-link billing-detail__back">
          {t('billing.topup.pay.backToPackages')}
        </Link>
      )}
      {heading || <PageHeading title={t('billing.topup.pay.title')} />}

      {lookup.isPending && !off && (
        <div aria-busy="true">
          <Skeleton shape="card" />
        </div>
      )}
      {lookup.isError && !order && !off && (
        <StatusBlock
          kind="error"
          message={t('billing.topup.pay.loadError')}
          action={{ label: t('billing.history.retry'), onClick: () => void refetch() }}
        />
      )}
      {lookup.data?.kind === 'notFound' && !off && (
        <StatusBlock
          kind="empty"
          message={t('billing.detail.notFound')}
          action={{ label: t('billing.topup.pay.backToPackages'), to: packagesPath }}
        />
      )}
      {off && (
        <StatusBlock
          kind="empty"
          message={t('billing.topup.off')}
          action={{ label: t('billing.topup.pay.backToPackages'), to: packagesPath }}
        />
      )}

      {order && !off && (
        <>
          <p className="topup-test">{t('billing.topup.testBanner')}</p>
          <div className="billing-detail__grid" ref={grid}>
            {status === 'succeeded' && (
              <PaidResult order={order} credit={credit} returnTo={returnTo} />
            )}

            {status === 'pending' && (
              <section className="page-card">
                {lost && (
                  <div className="status-block status-block--error topup-block">
                    <p className="status-block__message">{t('billing.topup.pay.lost')}</p>
                    <button type="button" onClick={() => void refetch()}>
                      {t('billing.history.retry')}
                    </button>
                  </div>
                )}
                <Mismatch order={order} />
                <p className="topup-clock">
                  <span>{t('billing.topup.pay.waiting')}</span>
                  <span>
                    {t('billing.topup.pay.timeLeft')}{' '}
                    <strong role="timer" aria-live="off">
                      {formatClock(left)}
                    </strong>
                  </span>
                </p>
                <div className="topup-pay">
                  <QrCode order={order} onReload={() => void refetch()} say={say} />
                  <TransferDetails order={order} say={say} />
                </div>
                <p className="topup-note topup-note--after">{t('billing.topup.pay.leave')}</p>
              </section>
            )}
            {status !== 'succeeded' && status !== 'pending' && (
              <section className="page-card">
                <Mismatch order={order} />
                <div className="topup-paid">
                  <h2>{t('billing.topup.pay.expired')}</h2>
                  <p>{t('billing.topup.pay.expiredMore')}</p>
                </div>
                {opener.failure?.kind === 'error' && (
                  <p role="alert" className="form-error">
                    {opener.failure.detail ?? t('billing.topup.openError')}
                  </p>
                )}
                <div className="topup-actions">
                  <button
                    type="button"
                    className="cortex-btn cortex-btn--primary"
                    aria-busy={opener.busyId !== undefined}
                    onClick={() => {
                      if (!plan) {
                        if (order.packageId) opener.open(order.packageId);
                        return;
                      }
                      if (!running.data) navigate(withReturn(PLANS_PATH, returnTo));
                      else if (!running.data.plan) opener.openPlan(plan.planId);
                      else if (!nextOrder) {
                        // A member on a plan upgrades only through its confirmation.
                        navigate(withReturn(planUpgradePath(plan.planId), returnTo));
                      } else if (
                        !running.data.next &&
                        inRenewalWindow(running.data.plan, Date.now())
                      ) {
                        opener.openPlan(plan.planId, true);
                      } else navigate(withReturn(RENEW_PATH, returnTo));
                    }}
                  >
                    {opener.busyId === undefined
                      ? t('billing.topup.newOrder')
                      : t('billing.topup.creating')}
                  </button>
                </div>
              </section>
            )}
            <TopupTestPanel
              order={order}
              onResult={(text, moved, unsettled) => {
                say(text);
                setWatchUntil(unsettled ? performance.now() + NOTICE_WATCH_MS : 0);
                if (moved) grid.current?.scrollIntoView?.({ block: 'start' });
              }}
            />
          </div>
        </>
      )}
      <TopupOpenDialog opener={opener} />
    </div>
  );
}

function Mismatch({ order }: Readonly<{ order: TopupOrderResponse }>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  if (!order.mismatch) return null;
  const { receivedVnd, expectedVnd } = order.mismatch;
  const short = receivedVnd < expectedVnd;
  const money = (value: number) => t('billing.amount', { amount: formatNumber(value, locale) });
  return (
    <div className="refund-block__notice topup-diff">
      <p>{t(short ? 'billing.topup.diff.short' : 'billing.topup.diff.over')}</p>
      <dl>
        <dt>{t('billing.topup.diff.received')}</dt>
        <dd>{money(receivedVnd)}</dd>
        <dt>{t('billing.topup.diff.expected')}</dt>
        <dd>{money(expectedVnd)}</dd>
        <dt>{t(short ? 'billing.topup.diff.shortBy' : 'billing.topup.diff.overBy')}</dt>
        <dd>{money(Math.abs(receivedVnd - expectedVnd))}</dd>
      </dl>
      <p>{t('billing.topup.diff.next', { amount: formatNumber(expectedVnd, locale) })}</p>
    </div>
  );
}

function QrCode({
  order,
  onReload,
  say,
}: Readonly<{ order: TopupOrderResponse; onReload: () => void; say: (text: string) => void }>) {
  const { t } = useTranslation();
  const [broken, setBroken] = useState(false);
  if (broken) {
    return (
      <div className="topup-qr topup-qr__failed">
        <strong className="topup-qr__mark">{t('billing.topup.pay.qrMark')}</strong>
        <p>{t('billing.topup.pay.qrFailed')}</p>
        <button
          type="button"
          className="cortex-btn cortex-btn--secondary"
          onClick={() => {
            setBroken(false);
            onReload();
            say(t('billing.topup.pay.qrReloaded'));
          }}
        >
          {t('billing.topup.pay.qrReload')}
        </button>
      </div>
    );
  }
  return (
    <figure className="topup-qr">
      <img
        className="topup-qr__code"
        src={order.qrDataUrl}
        alt={t('billing.topup.pay.qrAlt', { code: order.transferCode })}
        onError={() => setBroken(true)}
      />
      <figcaption>
        <strong className="topup-qr__mark">{t('billing.topup.pay.qrMark')}</strong>
      </figcaption>
    </figure>
  );
}

function TransferDetails({
  order,
  say,
}: Readonly<{ order: TopupOrderResponse; say: (text: string) => void }>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const [copied, setCopied] = useState<string | null>(null);
  const timer = useRef<number>();
  useEffect(() => () => window.clearTimeout(timer.current), []);

  const amount = t('billing.amount', { amount: formatNumber(order.amount, locale) });
  const rows = [
    { key: 'bank', value: order.bankName },
    { key: 'accountName', value: order.accountName },
    { key: 'accountNumber', value: order.accountNumber },
    { key: 'amount', value: amount, raw: String(order.amount) },
    { key: 'content', value: order.transferCode },
  ];

  const copy = async (key: string, value: string) => {
    const what = t(`billing.topup.pay.field.${key}`).toLowerCase();
    try {
      await navigator.clipboard.writeText(value);
    } catch {
      say(t('billing.topup.pay.copyFailed'));
      return;
    }
    setCopied(key);
    say(t('billing.topup.pay.copiedWhat', { what }));
    window.clearTimeout(timer.current);
    timer.current = window.setTimeout(() => setCopied(null), COPIED_MS);
  };

  return (
    <div>
      <h2 className="page-section__title">{t('billing.topup.pay.details')}</h2>
      <dl className="billing-facts">
        {rows.map((row) => (
          <div key={row.key} className="topup-copy">
            <dt>{t(`billing.topup.pay.field.${row.key}`)}</dt>
            <dd>{row.value}</dd>
            <dd className="topup-copy__action">
              <button
                type="button"
                className="cortex-btn cortex-btn--ghost"
                aria-label={t('billing.topup.pay.copyWhat', {
                  what: t(`billing.topup.pay.field.${row.key}`).toLowerCase(),
                })}
                onClick={() => void copy(row.key, row.raw ?? row.value)}
              >
                {t(copied === row.key ? 'billing.topup.pay.copied' : 'billing.topup.pay.copy')}
              </button>
            </dd>
          </div>
        ))}
      </dl>
    </div>
  );
}

function orderLede(order: TopupOrderResponse, t: TFunction, locale: Locale): string {
  const plan: OrderPlan | null = order.plan ?? null;
  const credits = formatNumber(order.credits, locale);
  if (plan) {
    const name = localized(locale, plan.name, plan.nameEn);
    return isNextPeriodOrder(order.description)
      ? t('billing.plans.paid.ledeNext', { name, credits })
      : t('billing.plans.paid.lede', { name, credits });
  }
  return locale === 'en' ? t('billing.topup.orderName', { credits }) : order.description;
}

function PaidResult({
  order,
  credit,
  returnTo,
}: Readonly<{
  order: TopupOrderResponse;
  credit: CreditArrival | undefined;
  returnTo: string | null;
}>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const run = credit !== undefined && returnTo !== null;
  const wallet = useBalance();
  // A booked plan has no credit arrival; its balance is the wallet as it is.
  const arrival = order.plan?.outcome === 'scheduled' ? wallet : credit;
  const { lines, balance } = paidOutcome(order, arrival, t, locale);
  return (
    <section className="page-card topup-paid">
      <h2>{t('billing.topup.paid.title', { amount: formatNumber(order.amount, locale) })}</h2>
      {order.late && <p>{t('billing.topup.paid.late')}</p>}
      {lines.map((line) => (
        <p key={line}>{line}</p>
      ))}
      {balance && <p className="topup-paid__balance">{balance}</p>}
      <div className="topup-actions">
        {run && (
          <Link to={returnTo} className="cortex-btn cortex-btn--primary">
            {t('billing.topup.toWorkflow')}
          </Link>
        )}
        <Link
          to={`/billing/transactions/${order.id}`}
          className={`cortex-btn cortex-btn--${run ? 'secondary' : 'primary'}`}
        >
          {t('billing.topup.paid.view')}
        </Link>
        {order.plan && (
          <Link to={PLANS_PATH} className="cortex-btn cortex-btn--secondary">
            {t('billing.plans.paid.view')}
          </Link>
        )}
        {!order.plan && credit && returnTo === null && (
          <Link to={TOPUPS_PATH} className="cortex-btn cortex-btn--secondary">
            {t('billing.topup.paid.more')}
          </Link>
        )}
      </div>
    </section>
  );
}
