import { ApiError } from '@flow-cortex/api-client';
import { useEffect, useId, useRef, useState } from 'react';
import { Trans, useTranslation } from 'react-i18next';
import { ConfirmDialog } from '../../app/ConfirmDialog';
import { useRetry } from '../../lib/useRetry';
import { isLocalLink } from './isLocalLink';
import './PassportCard.css';
import type { OwnerPassport, PassportSettings } from './passportApi';
import {
  useChangePassportMutation,
  useCreatePassportMutation,
  useOwnerPassportQuery,
} from './usePassport';

const STRONG = { strong: <strong /> };

/** Creating again returns the existing passport with its own settings, which may not be the asked ones. */
function createdMessageKey(passport: OwnerPassport, askedToShowLines: boolean): string {
  if (!passport.enabled) return 'passport.existsOff';
  if (passport.showLines !== askedToShowLines) {
    return passport.showLines ? 'passport.existsShown' : 'passport.existsHidden';
  }
  return 'passport.ready';
}

/** A refusal keeps the server's own sentence; a broken request or a server fault has none. */
function refusal(error: unknown): string | undefined {
  return error instanceof ApiError && error.status === 409 ? error.problem?.detail : undefined;
}

interface ShareProps {
  passport: OwnerPassport;
  onSay: (messageKey: string) => void;
}

function Share({ passport: { url, qr }, onSay }: Readonly<ShareProps>) {
  const { t } = useTranslation();
  if (!url) {
    return <p className="passport-warning">{t('passport.share.noLink')}</p>;
  }
  const onCopy = async () => {
    try {
      await navigator.clipboard.writeText(url);
      onSay('passport.share.copied');
    } catch {
      onSay('passport.share.copyFailed');
    }
  };
  return (
    <>
      {qr && <img className="passport-qr" src={qr} alt={t('passport.share.qr')} />}
      <p className="passport-url">{url}</p>
      {isLocalLink(url) && <p className="passport-warning">{t('passport.share.localLink')}</p>}
      <div className="passport-actions">
        <button
          type="button"
          className="cortex-btn cortex-btn--secondary"
          onClick={() => void onCopy()}
        >
          {t('passport.share.copy')}
        </button>
        <a className="cortex-btn cortex-btn--secondary" href={url} target="_blank" rel="noreferrer">
          {t('passport.share.open')}
          <span className="visually-hidden">{` ${t('passport.share.newTab')}`}</span>
        </a>
      </div>
    </>
  );
}

/** The owner's side of a finished dub's passport. Whatever fails here, the video stays usable. */
export function PassportCard({ runId }: Readonly<{ runId: string }>) {
  const { t } = useTranslation();
  const titleId = useId();
  const headingRef = useRef<HTMLHeadingElement>(null);
  const passportQuery = useOwnerPassportQuery(runId);
  const create = useCreatePassportMutation(runId);
  const change = useChangePassportMutation(runId);
  const [dialog, setDialog] = useState<'create' | 'switch-off'>();
  const [showLines, setShowLines] = useState(false);
  /** The i18n key of what the last action did. */
  const [said, setSaid] = useState('');
  // `isPending` lands a render later than a second press of a double click.
  const sending = useRef(false);
  // The button that was pressed leaves with the state it was offered under, so focus moves on.
  const [replaced, setReplaced] = useState(0);
  useEffect(() => {
    if (replaced > 0) headingRef.current?.focus();
  }, [replaced]);

  const onRetry = useRetry(passportQuery, headingRef);

  const run = async (
    action: () => Promise<OwnerPassport>,
    messageKey: (passport: OwnerPassport) => string,
    buttonLeaves: boolean,
  ) => {
    if (sending.current) return;
    sending.current = true;
    setSaid('');
    try {
      setSaid(messageKey(await action()));
      if (buttonLeaves) setReplaced((count) => count + 1);
    } catch {
      // The mutation holds the error, which the alerts below read.
    } finally {
      sending.current = false;
      setDialog(undefined);
    }
  };
  const onChange = (settings: PassportSettings, messageKey: string) =>
    void run(
      () => change.mutateAsync(settings),
      () => messageKey,
      settings.enabled !== undefined,
    );

  const passport = passportQuery.data;
  return (
    <section className="passport-card" aria-labelledby={titleId}>
      <h2 id={titleId} ref={headingRef} tabIndex={-1}>
        {t('passport.title')}
      </h2>
      {passportQuery.isPending && <output>{t('passport.loading')}</output>}
      {passport === undefined && passportQuery.isError && (
        <>
          <p role="alert">{t('passport.loadFailed')}</p>
          <button type="button" className="cortex-btn cortex-btn--secondary" onClick={onRetry}>
            {t('passport.tryAgain')}
          </button>
        </>
      )}
      {passport === null && (
        <>
          <p>{t('passport.intro')}</p>
          <button
            type="button"
            className="cortex-btn cortex-btn--primary"
            aria-haspopup="dialog"
            onClick={() => {
              create.reset();
              setShowLines(false);
              setDialog('create');
            }}
          >
            {t('passport.create')}
          </button>
          {create.isError && (
            <p role="alert">{refusal(create.error) ?? t('passport.createFailed')}</p>
          )}
        </>
      )}
      {passport?.enabled && (
        <>
          <Share passport={passport} onSay={setSaid} />
          <p className="passport-state">
            <Trans
              i18nKey={passport.showLines ? 'passport.on.shown' : 'passport.on.hidden'}
              components={STRONG}
            />
          </p>
          <div className="passport-actions">
            <button
              type="button"
              className="cortex-btn cortex-btn--secondary"
              aria-disabled={change.isPending}
              onClick={() =>
                onChange(
                  { showLines: !passport.showLines },
                  passport.showLines ? 'passport.on.saidHidden' : 'passport.on.saidShown',
                )
              }
            >
              {passport.showLines ? t('passport.on.hideLines') : t('passport.on.showLines')}
            </button>
            <button
              type="button"
              className="cortex-btn cortex-btn--secondary"
              aria-haspopup="dialog"
              aria-disabled={change.isPending}
              onClick={() => {
                if (sending.current) return;
                change.reset();
                setDialog('switch-off');
              }}
            >
              {t('passport.on.switchOff')}
            </button>
          </div>
        </>
      )}
      {passport && !passport.enabled && (
        <>
          <p>
            <Trans i18nKey="passport.off.text" components={STRONG} />
          </p>
          <button
            type="button"
            className="cortex-btn cortex-btn--secondary"
            aria-disabled={change.isPending}
            onClick={() => onChange({ enabled: true }, 'passport.off.saidOn')}
          >
            {t('passport.off.switchOn')}
          </button>
        </>
      )}
      {passport && change.isError && <p role="alert">{t('passport.changeFailed')}</p>}
      <p role="status" className="passport-said">
        {said && t(said)}
      </p>
      <ConfirmDialog
        open={dialog === 'create'}
        title={t('passport.createDialog.title')}
        cancelLabel={t('passport.createDialog.cancel')}
        confirmLabel={t('passport.createDialog.confirm')}
        busyLabel={t('passport.createDialog.busy')}
        busy={create.isPending}
        onCancel={() => setDialog(undefined)}
        onConfirm={() =>
          void run(
            () => create.mutateAsync(showLines),
            (created) => createdMessageKey(created, showLines),
            true,
          )
        }
      >
        <p>{t('passport.createDialog.text')}</p>
        <label className="passport-choice">
          <input
            type="checkbox"
            checked={showLines}
            disabled={create.isPending}
            onChange={(event) => setShowLines(event.currentTarget.checked)}
          />
          <span>{t('passport.createDialog.showLines')}</span>
        </label>
      </ConfirmDialog>
      <ConfirmDialog
        open={dialog === 'switch-off'}
        title={t('passport.offDialog.title')}
        cancelLabel={t('passport.offDialog.cancel')}
        confirmLabel={t('passport.offDialog.confirm')}
        busyLabel={t('passport.offDialog.busy')}
        busy={change.isPending}
        danger
        onCancel={() => setDialog(undefined)}
        onConfirm={() => onChange({ enabled: false }, 'passport.offDialog.said')}
      >
        <p>{t('passport.offDialog.text')}</p>
      </ConfirmDialog>
    </section>
  );
}
