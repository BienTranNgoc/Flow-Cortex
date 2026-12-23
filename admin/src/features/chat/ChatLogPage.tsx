import {
  ApiError,
  authHeaders,
  readAdminChatConversation,
  searchAdminChatConversations,
} from '@flow-cortex/api-client';
import { keepPreviousData, useMutation, useQuery } from '@tanstack/react-query';
import { useId, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { Pager, Timestamp } from '../../app/AdminList';
import { PageHeading } from '../../app/PageHeading';
import { TableRegion } from '../../app/TableRegion';
import { usePageTitle } from '../../app/usePageTitle';
import { supportProblemCode, unwrapSupport } from '../support/unwrapSupport';
import { ChatLogThread } from './ChatLogThread';
import { ReadReasonDialog } from './ReadReasonDialog';
import './chat.css';

const PAGE_SIZE = 20;
const SEARCH_MAX = 255;

function readErrorKey(error: unknown): string {
  if (error instanceof ApiError && error.status === 503) return 'chat.log.dialog.unavailable';
  if (error instanceof ApiError && error.status === 404) return 'chat.log.dialog.missing';
  return 'chat.log.dialog.failed';
}

/**
 * Finds a member's conversations and opens one after a reason. The read is a mutation, not a query: each one
 * writes an audit row, so it must never be repeated by a refetch, and its content stays out of the query cache.
 */
export function ChatLogPage() {
  const { t } = useTranslation();
  usePageTitle(t('chat.log.title'));
  const searchId = useId();
  const hintId = useId();
  const [text, setText] = useState('');
  const [q, setQ] = useState('');
  const [page, setPage] = useState(0);
  const [target, setTarget] = useState<string>();

  const query = useQuery({
    queryKey: ['admin', 'chat', 'conversations', q, page],
    queryFn: () =>
      unwrapSupport(searchAdminChatConversations({ q, page, size: PAGE_SIZE }, authHeaders())),
    enabled: q !== '',
    placeholderData: keepPreviousData,
  });
  const read = useMutation({
    mutationFn: ({ id, reason }: { id: string; reason: string }) =>
      unwrapSupport(readAdminChatConversation(id, { reason }, authHeaders())),
    onSuccess: () => setTarget(undefined),
    gcTime: 0,
  });

  const search = (event: FormEvent) => {
    event.preventDefault();
    const next = text.trim();
    if (next !== '' && next === q) void query.refetch();
    setQ(next);
    setPage(0);
  };

  const columns = {
    member: t('chat.log.columns.member'),
    id: t('chat.log.columns.id'),
    messages: t('chat.log.columns.messages'),
    created: t('chat.log.columns.created'),
    lastActivity: t('chat.log.columns.lastActivity'),
    action: t('chat.log.columns.action'),
  };
  const switchedOff = supportProblemCode(query.error) === 'chat-log-disabled';
  const { data } = query;

  return (
    <main>
      <PageHeading
        eyebrow={t('chat.log.eyebrow')}
        title={t('chat.log.title')}
        description={t('chat.log.description')}
      />
      {read.data ? (
        <ChatLogThread
          log={read.data}
          onBack={() => read.reset()}
          onReadAgain={() => {
            setTarget(read.data.conversation.id);
            read.reset();
          }}
        />
      ) : (
        <>
          <form className="cortex-admin-toolbar" role="search" onSubmit={search}>
            <div className="cortex-admin-field chat-log-search">
              <label htmlFor={searchId}>{t('chat.log.searchLabel')}</label>
              <input
                id={searchId}
                type="search"
                value={text}
                maxLength={SEARCH_MAX}
                autoComplete="off"
                aria-describedby={hintId}
                onChange={(event) => setText(event.target.value)}
              />
              <small id={hintId}>{t('chat.log.searchHint')}</small>
            </div>
            <button type="submit" className="cortex-admin-btn" disabled={text.trim() === ''}>
              {t('chat.log.search')}
            </button>
          </form>

          {q !== '' && query.isPending && (
            <output className="cortex-admin-loading">{t('chat.common.loading')}</output>
          )}
          {switchedOff && (
            <output className="cortex-admin-disabled-banner">{t('chat.log.switchedOff')}</output>
          )}
          {query.isError && !switchedOff && (
            <div className="cortex-admin-error">
              <p role="alert">{t('chat.common.loadFailed')}</p>
              <button
                type="button"
                className="cortex-admin-btn"
                onClick={() => void query.refetch()}
              >
                {t('chat.common.retry')}
              </button>
            </div>
          )}
          {data?.total === 0 && !query.isError && (
            <div className="cortex-admin-empty" role="status">
              <p>{t('chat.log.notFound')}</p>
            </div>
          )}
          {data && data.total > 0 && !query.isError && (
            <>
              <TableRegion label={t('chat.log.tableLabel')} busy={query.isPlaceholderData}>
                <table className="cortex-admin-table">
                  <thead>
                    <tr>
                      {Object.entries(columns).map(([key, title]) => (
                        <th key={key} scope="col">
                          {title}
                        </th>
                      ))}
                    </tr>
                  </thead>
                  <tbody>
                    {data.items.map((row) => (
                      <tr key={row.id}>
                        <td data-label={columns.member}>
                          {row.memberEmail ?? t('chat.log.deletedMember')}
                        </td>
                        <td data-label={columns.id}>
                          <code>{row.id}</code>
                        </td>
                        <td data-label={columns.messages}>{row.messages}</td>
                        <td data-label={columns.created}>
                          <Timestamp value={row.createdAt} />
                        </td>
                        <td data-label={columns.lastActivity}>
                          <Timestamp value={row.lastActivityAt} />
                        </td>
                        <td data-label={columns.action}>
                          <button
                            type="button"
                            className="cortex-admin-btn"
                            aria-label={t('chat.log.readTarget', { id: row.id })}
                            onClick={() => {
                              read.reset();
                              setTarget(row.id);
                            }}
                          >
                            {t('chat.log.read')}
                          </button>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </TableRegion>
              <Pager
                page={data.page}
                size={data.size}
                total={data.total}
                nounKey="chat.log.noun"
                onPageChange={setPage}
              />
            </>
          )}
        </>
      )}
      {target && (
        <ReadReasonDialog
          pending={read.isPending}
          error={read.isError ? t(readErrorKey(read.error)) : undefined}
          onConfirm={(reason) => read.mutate({ id: target, reason })}
          onClose={() => setTarget(undefined)}
        />
      )}
    </main>
  );
}
