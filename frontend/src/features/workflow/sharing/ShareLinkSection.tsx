import type { ShareSettingsResponse } from '@flow-cortex/api-client';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { formatDateTime } from '../../../lib/format';
import { activeLocale } from '../../../lib/i18n';
import { problemDetailOf } from '../../../lib/problemMessage';
import { ConfirmDialog } from '../../drive/shared/ConfirmDialog';
import { shareUrl, useReplaceLink } from './useSharing';

interface ShareLinkSectionProps {
  readonly workflowId: string;
  readonly settings: ShareSettingsResponse;
  /** A draft has a key already, but its link answers "not found" until the workflow is published. */
  readonly published: boolean;
}

const isExpired = (expiresAt: string | null | undefined) =>
  Boolean(expiresAt) && new Date(expiresAt as string).getTime() <= Date.now();

/** The link of an unlisted workflow: copy it, or replace it so the old one stops working. */
export function ShareLinkSection({
  workflowId,
  settings,
  published,
}: Readonly<ShareLinkSectionProps>) {
  const { t } = useTranslation();
  const replace = useReplaceLink(workflowId);
  const [confirming, setConfirming] = useState(false);
  const [status, setStatus] = useState<'copied' | 'copyFailed' | 'replaced' | null>(null);
  const linkId = useId();
  const key = settings.shareKey;

  if (settings.visibility !== 'unlisted' || !key) {
    return <p className="share-hint">{t(`sharing.link.none.${settings.visibility}`)}</p>;
  }
  if (isExpired(settings.keyExpiresAt)) {
    return <p role="alert">{t('sharing.link.expired')}</p>;
  }

  const url = shareUrl(key);
  const copy = async () => {
    try {
      await navigator.clipboard.writeText(url);
      setStatus('copied');
    } catch {
      // No clipboard permission or an insecure origin: the field stays selectable.
      setStatus('copyFailed');
    }
  };

  return (
    <div className="share-link">
      {!published && <p className="share-hint">{t('sharing.link.draft')}</p>}
      <label htmlFor={linkId}>{t('sharing.link.label')}</label>
      <div className="share-link__row">
        <input
          id={linkId}
          type="text"
          readOnly
          value={url}
          onFocus={(event) => event.currentTarget.select()}
        />
        <button type="button" onClick={() => void copy()}>
          {t('sharing.link.copy')}
        </button>
      </div>
      <p className="share-hint">
        {settings.keyExpiresAt
          ? t('sharing.link.expiresAt', {
              time: formatDateTime(settings.keyExpiresAt, activeLocale(), {
                dateStyle: 'medium',
                timeStyle: 'short',
              }),
            })
          : t('sharing.link.noExpiry')}
      </p>
      <button
        type="button"
        onClick={() => {
          replace.reset();
          setStatus(null);
          setConfirming(true);
        }}
      >
        {t('sharing.link.replace')}
      </button>
      <output className="share-status">{status && t(`sharing.link.${status}`)}</output>
      <ConfirmDialog
        open={confirming}
        title={t('sharing.link.replaceTitle')}
        message={t('sharing.link.replaceMessage')}
        confirmLabel={t('sharing.link.replaceConfirm')}
        busyLabel={t('sharing.link.replacing')}
        error={
          replace.isError
            ? (problemDetailOf(replace.error) ?? t('sharing.link.replaceFailed'))
            : null
        }
        busy={replace.isPending}
        onCancel={() => setConfirming(false)}
        onConfirm={() =>
          replace.mutate(undefined, {
            onSuccess: () => {
              setConfirming(false);
              setStatus('replaced');
            },
          })
        }
      />
    </div>
  );
}
