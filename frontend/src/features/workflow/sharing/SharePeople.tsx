import type { Grant } from '@flow-cortex/api-client';
import { useId, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { StatusBlock } from '../../../app/StatusBlock';
import { formatDateTime } from '../../../lib/format';
import { activeLocale } from '../../../lib/i18n';
import { problemDetailOf } from '../../../lib/problemMessage';
import { ConfirmDialog } from '../../drive/shared/ConfirmDialog';
import { useLinkGrants, useRevokeGrant } from './useSharing';

/** Whom the owner is about to remove: one person, or everyone. */
type Removal = { readonly kind: 'one'; readonly grant: Grant } | { readonly kind: 'all' };

/** The members who got in through the link, newest first, each removable. */
export function SharePeople({ workflowId }: Readonly<{ workflowId: string }>) {
  const { t } = useTranslation();
  const headingId = useId();
  const headingRef = useRef<HTMLHeadingElement>(null);
  const grants = useLinkGrants(workflowId);
  const revoke = useRevokeGrant(workflowId);
  const [removal, setRemoval] = useState<Removal | null>(null);
  const [removed, setRemoved] = useState(false);
  const people = grants.data?.pages.flatMap((page) => page.data ?? []) ?? [];
  const nameOf = (grant: Grant) => grant.name ?? t('sharing.people.unknown');

  const ask = (next: Removal) => {
    revoke.reset();
    setRemoved(false);
    setRemoval(next);
  };
  const confirm = () => {
    if (!removal) return;
    revoke.mutate(removal.kind === 'all' ? null : (removal.grant.userId ?? ''), {
      onSuccess: () => {
        setRemoval(null);
        setRemoved(true);
        // The row that held the button is gone, so focus goes to the section it was in.
        headingRef.current?.focus();
      },
    });
  };

  return (
    <section className="share-section" aria-labelledby={headingId}>
      <h3 id={headingId} ref={headingRef} tabIndex={-1}>
        {t('sharing.people.heading')}
      </h3>
      {grants.isPending && <p role="status">{t('sharing.people.loading')}</p>}
      {grants.isError && (
        <StatusBlock
          kind="error"
          message={problemDetailOf(grants.error) ?? t('sharing.people.loadError')}
          action={{ label: t('common.state.retry'), onClick: () => void grants.refetch() }}
        />
      )}
      {grants.isSuccess && people.length === 0 && (
        <p className="share-hint">{t('sharing.people.empty')}</p>
      )}
      {people.length > 0 && (
        <>
          <p className="share-hint">{t('sharing.people.note')}</p>
          <ul className="share-list">
            {people.map((grant) => (
              <li key={grant.userId}>
                <span className="share-list__name">{nameOf(grant)}</span>
                {grant.grantedAt && (
                  <span className="share-hint">
                    {t('sharing.people.since', {
                      time: formatDateTime(grant.grantedAt, activeLocale(), {
                        dateStyle: 'medium',
                      }),
                    })}
                  </span>
                )}
                <button
                  type="button"
                  aria-label={t('sharing.people.removeNamed', { name: nameOf(grant) })}
                  onClick={() => ask({ kind: 'one', grant })}
                >
                  {t('sharing.people.remove')}
                </button>
              </li>
            ))}
          </ul>
          {grants.hasNextPage && (
            <button
              type="button"
              disabled={grants.isFetchingNextPage}
              onClick={() => void grants.fetchNextPage()}
            >
              {t('sharing.more')}
            </button>
          )}
          <button type="button" onClick={() => ask({ kind: 'all' })}>
            {t('sharing.people.removeAll')}
          </button>
        </>
      )}
      <output className="share-status">{removed && t('sharing.people.removed')}</output>
      <ConfirmDialog
        open={removal !== null}
        title={t(
          removal?.kind === 'all' ? 'sharing.people.removeAllTitle' : 'sharing.people.removeTitle',
        )}
        message={
          removal?.kind === 'one'
            ? t('sharing.people.removeMessage', { name: nameOf(removal.grant) })
            : t('sharing.people.removeAllMessage')
        }
        confirmLabel={t('sharing.people.removeConfirm')}
        busyLabel={t('sharing.people.removing')}
        error={
          revoke.isError
            ? (problemDetailOf(revoke.error) ?? t('sharing.people.removeFailed'))
            : null
        }
        busy={revoke.isPending}
        onCancel={() => setRemoval(null)}
        onConfirm={confirm}
      />
    </section>
  );
}
