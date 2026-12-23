import { useTranslation } from 'react-i18next';
import { chatProblem } from '../chatProblem';
import type { Translate } from '../history/sessionTime';
import { formatFactTime } from './factTime';
import { useFactVersions, useRestoreVersion } from './useChatMemory';

/** What a fact said before, newest first, each with a way to bring it back. */
export function FactHistory({ factId, label }: Readonly<{ factId: string; label: string }>) {
  const { t } = useTranslation();
  const versions = useFactVersions(factId);
  const restore = useRestoreVersion();
  const tChat: Translate = (key, options) => t(`chat.${key}`, options ?? {});

  if (versions.isPending) return <output className="chat-memory__time">{t('chat.memory.history.loading')}</output>;
  if (!versions.data) {
    return (
      <div role="alert" className="chat-state">
        <p>{t('chat.memory.history.loadFailed')}</p>
        <button
          type="button"
          className="chat-button"
          disabled={versions.isFetching}
          onClick={() => void versions.refetch()}
        >
          {t('chat.memory.retry')}
        </button>
      </div>
    );
  }
  if (versions.data.length === 0) return <p className="chat-memory__empty">{t('chat.memory.history.empty')}</p>;
  const now = new Date();
  return (
    <>
      <ol className="chat-memory__versions" aria-label={t('chat.memory.history.listLabel', { label })}>
        {versions.data.map((version) => (
          <li key={version.version} className="chat-memory__version">
            <div className="chat-memory__text">
              <span className="chat-memory__value">
                {version.label}: {version.value}
              </span>
              <span className="chat-memory__time">
                {t(`chat.memory.topics.${version.topic ?? 'other'}`)}
                {' · '}
                {t(`chat.memory.source.${version.source ?? 'learned'}`)}
                {version.writtenAt && (
                  <>
                    {' · '}
                    <time dateTime={version.writtenAt}>{formatFactTime(version.writtenAt, now, tChat)}</time>
                  </>
                )}
              </span>
            </div>
            <button
              type="button"
              className="chat-button"
              aria-label={t('chat.memory.history.restoreLabel', { value: version.value ?? '' })}
              aria-disabled={restore.isPending || undefined}
              onClick={() => {
                if (!restore.isPending) restore.mutate({ id: factId, version: version.version ?? 0 });
              }}
            >
              {t('chat.memory.history.restore')}
            </button>
          </li>
        ))}
      </ol>
      {restore.isSuccess && <output className="chat-memory__time">{t('chat.memory.history.restored')}</output>}
      {restore.isError && (
        <p role="alert" className="form-error">
          {chatProblem(restore.error, t).message}
        </p>
      )}
    </>
  );
}
