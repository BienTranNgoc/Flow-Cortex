import { useEffect, useId, useMemo, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { BusyRegion } from '../../app/BusyRegion';
import { Skeleton } from '../../app/Skeleton';
import { useModalDialog } from '../../lib/useModalDialog';
import { useCapabilitiesQuery } from '../workflow/useCapabilities';
import type { Refusal } from './builderErrors';
import { RefusalLine } from './RefusalLine';
import { STEP_CATALOG, stepTypeLabel, type StepGroup } from './stepCatalog';
import './WorkflowBuilderPage.css';

const GROUP_ORDER: readonly StepGroup[] = ['basic', 'media', 'ai', 'review'];

interface StepPaletteProps {
  readonly open: boolean;
  readonly busy: boolean;
  /** The server's refusal of the last add, shown above the list. */
  readonly refusal: Refusal | null;
  /** Types this server cannot run right now: listed, but not chosen. Empty until the readiness read answers. */
  readonly unavailable?: readonly string[] | undefined;
  readonly onClose: () => void;
  readonly onChoose: (type: string, name: string | undefined) => void;
  /** Repeats the refused add after a network failure. */
  readonly onRetry: () => void;
  readonly onReload: () => void;
}

/** The step types the owner can add, grouped and searchable, in a native modal. */
export function StepPalette({
  open,
  busy,
  refusal,
  unavailable = [],
  onClose,
  onChoose,
  onRetry,
  onReload,
}: Readonly<StepPaletteProps>) {
  const { t } = useTranslation();
  const capabilities = useCapabilitiesQuery();
  const [search, setSearch] = useState('');
  const [name, setName] = useState('');
  const searchRef = useRef<HTMLInputElement>(null);
  const dialogRef = useModalDialog(open, searchRef);
  const titleId = useId();

  // Media off refuses every run of a remote step at start, so those types are not offered at all.
  // An unknown answer (error) offers everything: the server still refuses at start.
  const mediaOff = capabilities.data?.mediaEnabled === false;
  const needle = search.trim().toLowerCase();
  const visible = useMemo(
    () =>
      STEP_CATALOG.filter((entry) => {
        if (mediaOff && entry.remote) return false;
        if (!needle) return true;
        return (
          entry.type.toLowerCase().includes(needle) ||
          stepTypeLabel(t, entry.type).toLowerCase().includes(needle)
        );
      }),
    [mediaOff, needle, t],
  );

  // Each opening starts from an empty search and no typed name.
  useEffect(() => {
    if (open) return;
    setSearch('');
    setName('');
  }, [open]);

  const close = () => {
    if (!busy) onClose();
  };

  return (
    <dialog
      ref={dialogRef}
      className="wb-dialog wb-dialog--wide"
      aria-labelledby={titleId}
      onCancel={(event) => {
        event.preventDefault();
        close();
      }}
      onClose={() => {
        if (open) close();
      }}
    >
      <h2 id={titleId} className="wb-dialog__title">
        {t('workflowBuilder.palette.title')}
      </h2>
      <RefusalLine refusal={refusal} onRetry={onRetry} onReload={onReload} />
      <div className="wb-palette__fields">
        <div className="field">
          <label htmlFor={`${titleId}-search`}>{t('workflowBuilder.palette.search')}</label>
          <input
            id={`${titleId}-search`}
            ref={searchRef}
            type="search"
            value={search}
            onChange={(event) => setSearch(event.target.value)}
            autoComplete="off"
          />
        </div>
        <div className="field">
          <label htmlFor={`${titleId}-name`}>{t('workflowBuilder.palette.nameLabel')}</label>
          <input
            id={`${titleId}-name`}
            value={name}
            onChange={(event) => setName(event.target.value)}
            autoComplete="off"
          />
        </div>
      </div>
      {capabilities.isPending ? (
        <BusyRegion label={t('workflowBuilder.page.loading')}>
          <Skeleton shape="row" count={3} />
        </BusyRegion>
      ) : (
        <>
          <p role="status" className="wb-palette__count">
            {visible.length > 0
              ? t('workflowBuilder.palette.count', { count: visible.length })
              : t('workflowBuilder.palette.none')}
          </p>
          {GROUP_ORDER.map((group) => {
            const entries = visible.filter((entry) => entry.group === group);
            if (entries.length === 0) return null;
            return (
              <section key={group} aria-label={t(`workflowBuilder.palette.groups.${group}`)}>
                <h3 className="wb-palette__group">
                  {t(`workflowBuilder.palette.groups.${group}`)}
                </h3>
                <ul className="wb-palette__list">
                  {entries.map((entry) => {
                    const off = unavailable.includes(entry.type);
                    return (
                      <li key={entry.type}>
                        <button
                          type="button"
                          className="wb-palette__type"
                          aria-disabled={busy || off || undefined}
                          onClick={() => {
                            if (busy || off) return;
                            onChoose(entry.type, name.trim() || undefined);
                          }}
                        >
                          {stepTypeLabel(t, entry.type)}
                          {off && (
                            <span className="wb-palette__off">
                              {t('workflowBuilder.palette.unavailable')}
                            </span>
                          )}
                        </button>
                      </li>
                    );
                  })}
                </ul>
              </section>
            );
          })}
        </>
      )}
      <div className="wb-dialog__actions">
        <button type="button" disabled={busy} onClick={close}>
          {t('workflowBuilder.palette.close')}
        </button>
      </div>
    </dialog>
  );
}
