import type { TopupOrderResponse } from '@flow-cortex/api-client';
import { useCallback, useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useParams, useSearchParams } from 'react-router-dom';
import { PageHeading } from '../../app/PageHeading';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { useFeaturesQuery } from '../../app/useFeatures';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { StatusChip } from './StatusChip';
import { TopupOpenDialog } from './TopupOpenDialog';
import { TopupTestPanel } from './TopupTestPanel';
import { TOPUPS_PATH, formatClock, remainingMs, safeReturnPath, withReturn } from './topups';
import { useOpenTopup } from './useOpenTopup';
import {
  NOTICE_WATCH_MS,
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
  const told = useRef(Number.POSITIVE_INFINITY);

  const found = lookup.data?.kind === 'found' ? lookup.data : undefined;
  const order = found?.order;
  const left = found ? remainingMs(found.order, found.receivedAt, now) : 0;
  let status = order?.status;
  if (status === 'pending' && left <= 0) status = 'expired';
  const credit = useTopupCredit(orderId, status === 'succeeded');
  const lost = lookup.isError && order !== undefined;
  const off =
    (!features.isPending && !available) ||
    lookup.data?.kind === 'off' ||
    opener.failure?.kind === 'off';

  const wasLost = useRef(false);
  useEffect(() => {
    if (lost !== wasLost.current) say(t(lost ? 'billing.topup.pay.lost' : 'billing.topup.pay.back'));
    wasLost.current = lost;
  }, [lost, say, t]);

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
  const refetch = lookup.refetch;
  useEffect(() => {
    if (status === 'expired' && previous.current === 'pending') {
      say(`${t('billing.topup.pay.expired')} ${t('billing.topup.pay.expiredMore')}`);
      void refetch();
    }
    previous.current = status;
  }, [status, refetch, say, t]);

  const paidMessage =
    status === 'succeeded' && order
      ? credit
        ? [
            t('billing.topup.paid.title', { amount: formatNumber(order.amount, locale) }),
            t('billing.topup.paid.added', {
              credits: formatNumber(credit.amount ?? order.credits, locale),
            }),
            t('billing.topup.paid.balance', { balance: formatNumber(credit.balance ?? 0, locale) }),
          ].join(' ')
        : t('billing.topup.paid.adding')
      : '';
  useEffect(() => {
    if (paidMessage) say(paidMessage);
  }, [paidMessage, say]);

  const heading = order && (
    <PageHeading
      title={t('billing.topup.pay.title')}
      lede={
        locale === 'en'
          ? t('billing.topup.orderName', { credits: formatNumber(order.credits, locale) })
          : order.description
      }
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
        <Link to={packagesPath} className="action-link billing-detail__back">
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
                    aria-busy={opener.busyPackageId !== undefined}
                    onClick={() => opener.open(order.packageId)}
                  >
                    {opener.busyPackageId === undefined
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

function PaidResult({
  order,
  credit,
  returnTo,
}: Readonly<{
  order: TopupOrderResponse;
  credit: { amount?: number; balance?: number } | undefined;
  returnTo: string | null;
}>) {
  const { t } = useTranslation();
  const locale = activeLocale();
  const run = credit !== undefined && returnTo !== null;
  return (
    <section className="page-card topup-paid">
      <h2>{t('billing.topup.paid.title', { amount: formatNumber(order.amount, locale) })}</h2>
      {order.late && <p>{t('billing.topup.paid.late')}</p>}
      {credit ? (
        <>
          <p>
            {t('billing.topup.paid.added', {
              credits: formatNumber(credit.amount ?? order.credits, locale),
            })}
          </p>
          <p className="topup-paid__balance">
            {t('billing.topup.paid.balance', {
              balance: formatNumber(credit.balance ?? 0, locale),
            })}
          </p>
        </>
      ) : (
        <p>{t('billing.topup.paid.adding')}</p>
      )}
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
        {credit && returnTo === null && (
          <Link to={TOPUPS_PATH} className="cortex-btn cortex-btn--secondary">
            {t('billing.topup.paid.more')}
          </Link>
        )}
      </div>
    </section>
  );
}
