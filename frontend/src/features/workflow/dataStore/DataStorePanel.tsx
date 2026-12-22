import type { DataEntrySummary, WorkflowResponse } from '@flow-cortex/api-client';
import { useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { BusyRegion } from '../../../app/BusyRegion';
import { LazyDialog } from '../../../app/LazyDialog';
import { Skeleton } from '../../../app/Skeleton';
import { StatusBlock } from '../../../app/StatusBlock';
import { formatDateTime } from '../../../lib/format';
import { activeLocale } from '../../../lib/i18n';
import { problemDetailOf } from '../../../lib/problemMessage';
import { formatBytes } from '../../drive/model/formatBytes';
import { ConfirmDialog } from '../../drive/shared/ConfirmDialog';
import { useDataStore, useDeleteEntry } from './useDataStore';
import './dataStore.css';

const loadDialog = () =>
  import('./DataEntryDialog').then((module) => ({ default: module.DataEntryDialog }));

/** The workflow's data store on the detail page, for its owner only. */
export function DataStorePanel({
  workflow,
  adVideo,
}: Readonly<{ workflow: WorkflowResponse; adVideo: boolean }>) {
  // The built-in Ad Video workflow has no owner and keeps no entries.
  if (!workflow.id || !workflow.owned || adVideo) return null;
  return <DataStore workflowId={workflow.id} />;
}

/** The entry being edited, or a new one. */
type Editing = { readonly key: string | null };

function DataStore({ workflowId }: Readonly<{ workflowId: string }>) {
  const { t } = useTranslation();
  const titleId = useId();
  const titleRef = useRef<HTMLHeadingElement>(null);
  const store = useDataStore(workflowId);
  const [editing, setEditing] = useState<Editing | null>(null);
  // Kept while the dialog closes, so it does not change its content on the way out.
  const [opened, setOpened] = useState<Editing>({ key: null });
  const [status, setStatus] = useState<string | null>(null);
  const data = store.data;

  const open = (key: string | null) => {
    setStatus(null);
    setOpened({ key });
    setEditing({ key });
  };

  return (
    <section className="data-store" aria-labelledby={titleId}>
      <h2 id={titleId} ref={titleRef} tabIndex={-1}>
        {t('dataStore.title')}
      </h2>
      <p className="data-store__hint">{t('dataStore.intro')}</p>
      <p className="data-store__hint">{t('dataStore.rule')}</p>
      {store.isPending && (
        <BusyRegion label={t('dataStore.loading')}>
          <Skeleton shape="row" count={2} />
        </BusyRegion>
      )}
      {store.isError && !data && (
        <StatusBlock
          kind="error"
          message={problemDetailOf(store.error) ?? t('dataStore.loadError')}
          action={{ label: t('common.state.retry'), onClick: () => void store.refetch() }}
        />
      )}
      {data && (
        <Entries
          workflowId={workflowId}
          entries={data.entries ?? []}
          maxKeys={data.maxKeys ?? 0}
          maxValueBytes={data.maxValueBytes ?? 0}
          onOpen={open}
          onDeleted={() => {
            setStatus(t('dataStore.deleted'));
            // The row that held the button is gone.
            titleRef.current?.focus();
          }}
          onAsk={() => setStatus(null)}
        />
      )}
      <output>{status}</output>
      <LazyDialog open={editing !== null} load={loadDialog} onClose={() => setEditing(null)}>
        {(DataEntryDialog) => (
          <DataEntryDialog
            open={editing !== null}
            workflowId={workflowId}
            entryKey={opened.key}
            maxValueBytes={data?.maxValueBytes ?? 0}
            onSaved={() => {
              setEditing(null);
              setStatus(t('dataStore.saved'));
            }}
            onClose={() => setEditing(null)}
          />
        )}
      </LazyDialog>
    </section>
  );
}

interface EntriesProps {
  readonly workflowId: string;
  readonly entries: readonly DataEntrySummary[];
  readonly maxKeys: number;
  readonly maxValueBytes: number;
  /** Opens the editor on a key, or on a new entry for null. */
  readonly onOpen: (key: string | null) => void;
  readonly onAsk: () => void;
  readonly onDeleted: () => void;
}

function Entries({
  workflowId,
  entries,
  maxKeys,
  maxValueBytes,
  onOpen,
  onAsk,
  onDeleted,
}: Readonly<EntriesProps>) {
  const { t } = useTranslation();
  const searchId = useId();
  const [query, setQuery] = useState('');
  const remove = useDeleteEntry(workflowId);
  const [deleting, setDeleting] = useState<DataEntrySummary | null>(null);
  const needle = query.trim().toLowerCase();
  const shown = entries.filter((entry) => (entry.key ?? '').toLowerCase().includes(needle));
  const full = entries.length >= maxKeys;

  return (
    <>
      <p className="data-store__hint">
        {t('dataStore.usage', {
          count: entries.length,
          max: maxKeys,
          size: formatBytes(maxValueBytes, activeLocale()),
        })}
      </p>
      <div className="data-store__bar">
        {entries.length > 0 && (
          <div className="data-store__search">
            <label htmlFor={searchId}>{t('dataStore.search')}</label>
            <input
              id={searchId}
              type="search"
              value={query}
              autoComplete="off"
              onChange={(event) => setQuery(event.target.value)}
            />
          </div>
        )}
        <button type="button" disabled={full} onClick={() => onOpen(null)}>
          {t('dataStore.add')}
        </button>
      </div>
      {full && <p className="data-store__hint">{t('dataStore.full')}</p>}
      {entries.length === 0 && <StatusBlock kind="empty" message={t('dataStore.empty')} />}
      {entries.length > 0 && shown.length === 0 && (
        <StatusBlock
          kind="empty"
          message={t('dataStore.noMatch')}
          action={{ label: t('dataStore.clearSearch'), onClick: () => setQuery('') }}
        />
      )}
      {shown.length > 0 && (
        <ul className="data-store__list">
          {shown.map((entry) => (
            <EntryRow
              key={entry.key}
              entry={entry}
              onEdit={() => onOpen(entry.key ?? '')}
              onDelete={() => {
                remove.reset();
                onAsk();
                setDeleting(entry);
              }}
            />
          ))}
        </ul>
      )}
      <ConfirmDialog
        open={deleting !== null}
        title={t('dataStore.remove.title', { key: deleting?.key ?? '' })}
        message={t('dataStore.remove.message')}
        confirmLabel={t('dataStore.remove.confirm')}
        busyLabel={t('dataStore.remove.busy')}
        error={
          remove.isError ? (problemDetailOf(remove.error) ?? t('dataStore.remove.failed')) : null
        }
        busy={remove.isPending}
        onCancel={() => setDeleting(null)}
        onConfirm={() => {
          if (!deleting) return;
          remove.mutate(
            { key: deleting.key ?? '', updatedAt: deleting.updatedAt },
            {
              onSuccess: () => {
                setDeleting(null);
                onDeleted();
              },
            },
          );
        }}
      />
    </>
  );
}

function EntryRow({
  entry,
  onEdit,
  onDelete,
}: Readonly<{ entry: DataEntrySummary; onEdit: () => void; onDelete: () => void }>) {
  const { t } = useTranslation();
  const key = entry.key ?? '';
  const type = entry.dataType ?? '';
  return (
    <li>
      <div className="data-store__entry">
        <span className="data-store__key">{key}</span>
        <span className="data-store__hint">
          {t('dataStore.row', {
            type: t(`dataStore.types.${type}`, { defaultValue: type }),
            size: formatBytes(entry.sizeBytes ?? 0, activeLocale()),
            time: entry.updatedAt
              ? formatDateTime(entry.updatedAt, activeLocale(), {
                  dateStyle: 'medium',
                  timeStyle: 'short',
                })
              : '',
          })}
        </span>
        <span className="data-store__hint">
          {t(entry.readableByRunners ? 'dataStore.shared' : 'dataStore.private')}
        </span>
      </div>
      <button type="button" aria-label={t('dataStore.editNamed', { key })} onClick={onEdit}>
        {t('dataStore.edit')}
      </button>
      <button type="button" aria-label={t('dataStore.deleteNamed', { key })} onClick={onDelete}>
        {t('dataStore.delete')}
      </button>
    </li>
  );
}
