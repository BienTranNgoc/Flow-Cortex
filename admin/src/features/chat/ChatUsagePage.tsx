import {
  ApiError,
  authHeaders,
  getAdminChatUsage,
  getExportAdminChatUsageUrl,
  listAdminChatUsageMembers,
  type ChatUsageTally,
  type ExportAdminChatUsageBy,
} from '@flow-cortex/api-client';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { useId, useState, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { Pager } from '../../app/AdminList';
import { ExportCsvButton } from '../../app/ExportCsvButton';
import { MetricCard } from '../../app/MetricCard';
import { PageHeading } from '../../app/PageHeading';
import { TableRegion } from '../../app/TableRegion';
import { usePageTitle } from '../../app/usePageTitle';
import { formatNumber } from '../../lib/format';
import { activeLocale } from '../../lib/i18n';
import { isRangeReversed } from '../runs/dayRange';
import { unwrapSupport } from '../support/unwrapSupport';
import './chat.css';

const MEMBER_PAGE_SIZE = 20;

/** The dates the API takes; an empty date is left out and the server then uses its last 30 days. */
function rangeParams(from: string, to: string) {
  return { ...(from ? { from } : {}), ...(to ? { to } : {}) };
}

function count(value: number): string {
  return formatNumber(value, activeLocale(), { maximumFractionDigits: 2 });
}

/** A sum with the turns it misses: no value at all reads "no data", a value with gaps "at least". */
function useBounded() {
  const { t } = useTranslation();
  return (value: number | null, missingTurns: number) => {
    if (value === null) return t('chat.usage.none');
    return missingTurns > 0 ? t('chat.usage.atLeast', { value: count(value) }) : count(value);
  };
}

function uncounted(usage: ChatUsageTally): number {
  return usage.partialTurns + usage.unknownTurns;
}

interface UsageRow {
  readonly key: string;
  readonly name: ReactNode;
  readonly usage: ChatUsageTally;
}

function UsageTable({
  label,
  nameColumn,
  rows,
  busy,
}: Readonly<{ label: string; nameColumn: string; rows: UsageRow[]; busy?: boolean }>) {
  const { t } = useTranslation();
  const bounded = useBounded();
  const columns = {
    turns: t('chat.usage.columns.turns'),
    partial: t('chat.usage.columns.partial'),
    unknown: t('chat.usage.columns.unknown'),
    unpriced: t('chat.usage.columns.unpriced'),
    input: t('chat.usage.columns.input'),
    output: t('chat.usage.columns.output'),
    cost: t('chat.usage.columns.cost'),
  };
  return (
    <TableRegion label={label} busy={busy ?? false}>
      <table className="cortex-admin-table chat-usage-table">
        <thead>
          <tr>
            <th scope="col">{nameColumn}</th>
            {Object.entries(columns).map(([key, title]) => (
              <th key={key} scope="col">
                {title}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {rows.map(({ key, name, usage }) => (
            <tr key={key}>
              <td data-label={nameColumn}>{name}</td>
              <td data-label={columns.turns}>{count(usage.turns)}</td>
              <td data-label={columns.partial}>{count(usage.partialTurns)}</td>
              <td data-label={columns.unknown}>{count(usage.unknownTurns)}</td>
              <td data-label={columns.unpriced}>{count(usage.unpricedTurns)}</td>
              <td data-label={columns.input}>{bounded(usage.inputTokens, uncounted(usage))}</td>
              <td data-label={columns.output}>{bounded(usage.outputTokens, uncounted(usage))}</td>
              <td data-label={columns.cost}>
                {bounded(usage.costCredits, uncounted(usage) + usage.unpricedTurns)}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </TableRegion>
  );
}

function UsageSection({
  title,
  by,
  range,
  nounKey,
  children,
}: Readonly<{
  title: string;
  by: ExportAdminChatUsageBy;
  range: ReturnType<typeof rangeParams>;
  nounKey: string;
  children: ReactNode;
}>) {
  const headingId = useId();
  return (
    <section className="chat-usage-section" aria-labelledby={headingId}>
      <div className="cortex-admin-section-heading">
        <h2 id={headingId}>{title}</h2>
        <div>
          <ExportCsvButton
            url={getExportAdminChatUsageUrl({ by, ...range })}
            nounKey={nounKey}
            cappedKey="chat.usage.capped"
          />
        </div>
      </div>
      {children}
    </section>
  );
}

/** The server's own sentence for a range it refuses, such as one that is too long. */
function refusedRange(error: unknown): string | undefined {
  if (!(error instanceof ApiError)) return undefined;
  const errors = error.problem?.errors as Record<string, unknown> | undefined;
  return typeof errors?.from === 'string' ? errors.from : undefined;
}

function LoadError({ error, onRetry }: Readonly<{ error: unknown; onRetry: () => void }>) {
  const { t } = useTranslation();
  return (
    <div className="cortex-admin-error">
      <p role="alert">{refusedRange(error) ?? t('chat.common.loadFailed')}</p>
      <button type="button" className="cortex-admin-btn" onClick={onRetry}>
        {t('chat.common.retry')}
      </button>
    </div>
  );
}

function Summary({ total }: Readonly<{ total: ChatUsageTally }>) {
  const { t } = useTranslation();
  const bounded = useBounded();
  const gaps = uncounted(total);
  return (
    <>
      <section className="cortex-admin-metric-grid" aria-label={t('chat.usage.summary')}>
        <MetricCard label={t('chat.usage.cards.turns')} value={count(total.turns)} />
        <MetricCard
          label={t('chat.usage.cards.tokens')}
          value={`${bounded(total.inputTokens, gaps)} / ${bounded(total.outputTokens, gaps)}`}
        />
        <MetricCard
          label={t('chat.usage.cards.cost')}
          value={bounded(total.costCredits, gaps + total.unpricedTurns)}
        />
        <MetricCard
          label={t('chat.usage.cards.uncounted')}
          value={`${count(total.unknownTurns)} / ${count(total.unpricedTurns)}`}
          hint={t('chat.usage.cards.uncountedHint', { partial: count(total.partialTurns) })}
        />
      </section>
      {gaps + total.unpricedTurns > 0 && (
        <p className="chat-usage-note">{t('chat.usage.incomplete')}</p>
      )}
    </>
  );
}

function MembersSection({
  range,
  page,
  onPageChange,
}: Readonly<{
  range: ReturnType<typeof rangeParams>;
  page: number;
  onPageChange: (page: number) => void;
}>) {
  const { t } = useTranslation();
  const query = useQuery({
    queryKey: ['admin', 'chat', 'usage', 'members', range, page],
    queryFn: () =>
      unwrapSupport(
        listAdminChatUsageMembers({ ...range, page, size: MEMBER_PAGE_SIZE }, authHeaders()),
      ),
    placeholderData: keepPreviousData,
  });
  const { data } = query;
  return (
    <UsageSection
      title={t('chat.usage.byMember')}
      by="member"
      range={range}
      nounKey="chat.usage.memberNoun"
    >
      {query.isPending && (
        <output className="cortex-admin-loading">{t('chat.common.loading')}</output>
      )}
      {query.isError && <LoadError error={query.error} onRetry={() => void query.refetch()} />}
      {data && (
        <>
          <UsageTable
            label={t('chat.usage.byMember')}
            nameColumn={t('chat.usage.columns.member')}
            busy={query.isPlaceholderData}
            rows={data.items.map((member) => ({
              key: member.memberId,
              name: member.email ?? (
                <>
                  {t('chat.usage.deletedMember')} <code>{member.memberId}</code>
                </>
              ),
              usage: member.usage,
            }))}
          />
          <Pager
            page={data.page}
            size={data.size}
            total={data.total}
            nounKey="chat.usage.memberNoun"
            onPageChange={onPageChange}
          />
        </>
      )}
    </UsageSection>
  );
}

export function ChatUsagePage() {
  const { t } = useTranslation();
  usePageTitle(t('chat.usage.title'));
  const fromId = useId();
  const toId = useId();
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const [memberPage, setMemberPage] = useState(0);
  const reversed = isRangeReversed(from, to);
  const range = rangeParams(from, to);
  const query = useQuery({
    queryKey: ['admin', 'chat', 'usage', range],
    queryFn: () => unwrapSupport(getAdminChatUsage(range, authHeaders())),
    enabled: !reversed,
  });
  const usage = reversed ? undefined : query.data;

  const change = (nextFrom: string, nextTo: string) => {
    setFrom(nextFrom);
    setTo(nextTo);
    setMemberPage(0);
  };

  return (
    <main>
      <PageHeading
        eyebrow={t('chat.usage.eyebrow')}
        title={t('chat.usage.title')}
        description={t('chat.usage.description')}
      />
      <div className="cortex-admin-toolbar">
        <div className="cortex-admin-field">
          <label htmlFor={fromId}>{t('chat.usage.from')}</label>
          <input
            id={fromId}
            type="date"
            value={from || (usage?.from ?? '')}
            onChange={(event) => change(event.target.value, to)}
          />
        </div>
        <div className="cortex-admin-field">
          <label htmlFor={toId}>{t('chat.usage.to')}</label>
          <input
            id={toId}
            type="date"
            value={to || (usage?.to ?? '')}
            onChange={(event) => change(from, event.target.value)}
          />
        </div>
        {(from || to) && (
          <button
            type="button"
            className="cortex-admin-btn cortex-admin-btn--ghost"
            onClick={() => change('', '')}
          >
            {t('chat.usage.last30')}
          </button>
        )}
      </div>

      {reversed && (
        <p className="cortex-admin-form-error" role="alert">
          {t('chat.usage.rangeReversed')}
        </p>
      )}
      {!reversed && query.isPending && (
        <output className="cortex-admin-loading">{t('chat.common.loading')}</output>
      )}
      {!reversed && query.isError && (
        <LoadError error={query.error} onRetry={() => void query.refetch()} />
      )}
      {usage && usage.total.turns === 0 && (
        <div className="cortex-admin-empty">
          <p>{t('chat.usage.empty')}</p>
        </div>
      )}
      {usage && usage.total.turns > 0 && (
        <>
          <Summary total={usage.total} />
          <UsageSection
            title={t('chat.usage.byDay')}
            by="day"
            range={range}
            nounKey="chat.usage.dayNoun"
          >
            <UsageTable
              label={t('chat.usage.byDay')}
              nameColumn={t('chat.usage.columns.day')}
              rows={usage.days.map((row) => ({ key: row.day, name: row.day, usage: row.usage }))}
            />
          </UsageSection>
          <UsageSection
            title={t('chat.usage.byModel')}
            by="model"
            range={range}
            nounKey="chat.usage.modelNoun"
          >
            <UsageTable
              label={t('chat.usage.byModel')}
              nameColumn={t('chat.usage.columns.model')}
              rows={usage.models.map((row) => ({
                key: row.modelKey ?? '',
                name: row.modelKey ?? t('chat.usage.unknownModel'),
                usage: row.usage,
              }))}
            />
          </UsageSection>
          <MembersSection range={range} page={memberPage} onPageChange={setMemberPage} />
        </>
      )}
    </main>
  );
}
