import { X } from '@phosphor-icons/react';
import { useEffect, useRef, useState, type RefObject } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { activeLocale } from '../../../lib/i18n';
import { formatBytes } from '../assetFormat';
import { removeUpload, retryUpload, useUploads, type UploadEntry } from '../uploadQueue';
import './library.css';

function failureText(entry: UploadEntry, t: ReturnType<typeof useTranslation>['t']): string {
  if (entry.failure?.message) return entry.failure.message;
  if (entry.failure?.reason === 'save') return t('assets.upload.saveFailed');
  if (entry.failure?.reason === 'connection') {
    return t('assets.upload.stopped', { percent: entry.percent });
  }
  return t('assets.upload.failed');
}

/**
 * The files being sent: progress, saving, done or the reason it failed. Only a finished or failed
 * file is announced; percentages change too often to be read out.
 */
export function UploadPanel({ fallbackRef }: { readonly fallbackRef: RefObject<HTMLElement> }) {
  const { t } = useTranslation();
  const entries = useUploads();
  const listRef = useRef<HTMLUListElement>(null);
  const [message, setMessage] = useState('');
  const seen = useRef(new Map(entries.map((entry) => [entry.id, entry.status])));
  const locale = activeLocale();

  function statusText(entry: UploadEntry): string {
    if (entry.status === 'failed') return failureText(entry, t);
    if (entry.status === 'sending') {
      return t('assets.upload.sending', {
        percent: entry.percent,
        sent: formatBytes(Math.round((entry.size * entry.percent) / 100), locale),
        size: formatBytes(entry.size, locale),
      });
    }
    return t(`assets.upload.${entry.status}`);
  }

  useEffect(() => {
    const spoken: string[] = [];
    let retried = false;
    for (const entry of entries) {
      const before = seen.current.get(entry.id);
      if (before === entry.status) continue;
      if (entry.status === 'done') {
        spoken.push(t('assets.upload.savedAnnounce', { name: entry.name }));
      } else if (entry.status === 'failed') {
        spoken.push(`${entry.name}: ${failureText(entry, t)}`);
      } else if (before === 'failed') {
        retried = true;
      }
    }
    seen.current = new Map(entries.map((entry) => [entry.id, entry.status]));
    if (spoken.length > 0) setMessage(spoken.join(' '));
    else if (retried) setMessage('');
  }, [entries, t]);

  function remove(id: string) {
    removeUpload(id);
    // The pressed button leaves with its row, so focus moves to what is still there.
    if (entries.length > 1) listRef.current?.focus();
    else fallbackRef.current?.focus();
  }

  return (
    <div className="upload-queue">
      <output className="visually-hidden">{message}</output>
      {entries.length > 0 && (
        <ul
          ref={listRef}
          tabIndex={-1}
          className="upload-rows"
          aria-label={t('assets.upload.queueLabel')}
        >
          {entries.map((entry) => {
            const { id, name, status } = entry;
            const moving = status === 'waiting' || status === 'sending' || status === 'saving';
            return (
              <li
                key={id}
                className={status === 'failed' ? 'upload-row upload-row--failed' : 'upload-row'}
              >
                <div>
                  <strong className="upload-row__name">{name}</strong>
                  <p
                    className={
                      status === 'failed'
                        ? 'upload-row__reason assets-num'
                        : 'upload-row__status assets-num'
                    }
                  >
                    {statusText(entry)}
                  </p>
                  {status !== 'done' && (
                    <div
                      className="upload-bar"
                      role="progressbar"
                      aria-label={name}
                      aria-valuemin={0}
                      aria-valuemax={100}
                      aria-valuenow={entry.percent}
                    >
                      <span style={{ width: `${entry.percent}%` }} />
                    </div>
                  )}
                </div>
                <div className="upload-row__actions">
                  {status === 'failed' && (
                    <>
                      <button
                        type="button"
                        className="assets-button"
                        aria-label={t('assets.upload.retryNamed', { name })}
                        onClick={() => {
                          retryUpload(id);
                          listRef.current?.focus();
                        }}
                      >
                        {t('assets.upload.retry')}
                      </button>
                      <button
                        type="button"
                        className="assets-button"
                        aria-label={t('assets.upload.discardNamed', { name })}
                        onClick={() => remove(id)}
                      >
                        {t('assets.upload.discard')}
                      </button>
                    </>
                  )}
                  {moving && (
                    <button
                      type="button"
                      className="assets-button"
                      disabled={status === 'saving'}
                      aria-label={t('assets.upload.cancelNamed', { name })}
                      onClick={() => remove(id)}
                    >
                      {t('assets.dialog.cancel')}
                    </button>
                  )}
                  {status === 'done' && (
                    <>
                      <Link
                        className="action-link"
                        to={`/assets/${entry.assetId}`}
                        aria-label={t('assets.upload.openNamed', { name })}
                      >
                        {t('assets.upload.open')}
                      </Link>
                      <button
                        type="button"
                        className="assets-icon-button"
                        aria-label={t('assets.upload.hide', { name })}
                        onClick={() => remove(id)}
                      >
                        <X aria-hidden="true" />
                      </button>
                    </>
                  )}
                </div>
              </li>
            );
          })}
        </ul>
      )}
    </div>
  );
}
