import { ApiError, type AdminAuthLook, type AuthLookPeriod } from '@flow-cortex/api-client';
import { useEffect, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { PageHeading } from '../../app/PageHeading';
import { can } from '../../app/permissions';
import { StatusPill, type StatusTone } from '../../app/StatusPill';
import { TableRegion } from '../../app/TableRegion';
import { usePageTitle } from '../../app/usePageTitle';
import { useMeQuery } from '../auth/useAuth';
import { AuthLookHistory } from './AuthLookHistory';
import { ConfirmDialog } from './ConfirmDialog';
import { clearDraft, readDraft, type FormDraft } from './draft';
import { PeriodDialog } from './PeriodDialog';
import { PreviewDialog } from './PreviewDialog';
import { previewImage, type PreviewLook } from './previews';
import { formatAt, prefill, SEASONS, toVnInput, type LookId } from './schedule';
import { useSchedule } from './useAuthLookSchedule';
import './authLook.css';

const LOOKS: readonly PreviewLook[] = ['default', ...SEASONS];

const STATE_TONE: Record<AuthLookPeriod['state'], StatusTone> = {
  LIVE: 'success',
  UPCOMING: 'info',
  ENDED: 'muted',
};

type Open =
  | { kind: 'form'; draft: FormDraft; restored: boolean }
  | { kind: 'off' | 'delete'; period: AuthLookPeriod }
  | { kind: 'preview'; look: PreviewLook };

export function AuthLookPage() {
  const { t } = useTranslation();
  usePageTitle(t('authLook.title'));
  const canUpdate = can(useMeQuery().data, 'platform.setting.update');
  const query = useSchedule();
  const data = query.data;
  // A draft is left behind only by a save that the end of the session cut off.
  const [draft] = useState(readDraft);
  const [open, setOpen] = useState<Open | null>(() =>
    draft && draft.mode !== 'confirm' ? { kind: 'form', draft, restored: true } : null,
  );
  const [saved, setSaved] = useState('');
  const [unsaved, setUnsaved] = useState(draft?.mode === 'confirm');

  useEffect(() => clearDraft(), []);

  const offset = data ? Date.parse(data.serverTime) - query.dataUpdatedAt : 0;
  const now = () => Date.now() + offset;

  const show = (next: Open) => {
    setSaved('');
    setUnsaved(false);
    setOpen(next);
  };
  const close = () => setOpen(null);

  const openForm = (mode: 'now' | 'plan', look: LookId) => {
    const filled = prefill(look, now());
    show({
      kind: 'form',
      restored: false,
      draft: { mode, look, start: mode === 'plan' ? filled.start : '', end: filled.end },
    });
  };

  const changeEnd = (period: AuthLookPeriod) =>
    show({
      kind: 'form',
      restored: false,
      draft: {
        mode: 'end',
        look: period.look,
        start: '',
        end: toVnInput(Date.parse(period.endsAt)),
        period: { id: period.id, version: period.version, startsAt: period.startsAt },
      },
    });

  return (
    <div>
      <PageHeading
        eyebrow={t('authLook.eyebrow')}
        title={t('authLook.title')}
        description={t('authLook.description')}
      />
      {!canUpdate && <p className="auth-look-muted">{t('authLook.readOnly')}</p>}
      {saved && <output className="cortex-admin-form-success auth-look-saved">{saved}</output>}
      {unsaved && (
        <p className="cortex-admin-error" role="alert">
          <strong>{t('authLook.failure.session.title')}</strong>{' '}
          {t('authLook.failure.session.confirmBody')}
        </p>
      )}

      {query.isPending && (
        <output className="cortex-admin-loading">{t('authLook.load.loading')}</output>
      )}
      {query.isError && (
        <LoadFailure
          forbidden={query.error instanceof ApiError && query.error.status === 403}
          onRetry={() => void query.refetch()}
        />
      )}
      {data && !query.isError && (
        <>
          <NowPanel
            data={data}
            canUpdate={canUpdate}
            onOff={(period) => show({ kind: 'off', period })}
          />

          <section className="auth-look-section" aria-labelledby="auth-look-looks">
            <h2 id="auth-look-looks">{t('authLook.looks.title')}</h2>
            <ul className="auth-look-cards">
              {LOOKS.map((look) => {
                const live = (data.live?.look ?? 'default') === look;
                const name = t(`authLook.looks.${look}.name`);
                return (
                  <li
                    key={look}
                    className="cortex-admin-panel auth-look-card"
                    data-live={live || undefined}
                  >
                    <img src={previewImage(look, 'desktop')} width={1366} height={768} alt="" />
                    <div className="auth-look-card__head">
                      <h3>{name}</h3>
                      {live && <StatusPill tone="success" label={t('authLook.state.LIVE')} />}
                    </div>
                    <p>{t(`authLook.looks.${look}.text`)}</p>
                    <div className="auth-look-actions">
                      <button
                        type="button"
                        className="cortex-admin-btn"
                        aria-label={t('authLook.looks.previewLabel', { look: name })}
                        onClick={() => show({ kind: 'preview', look })}
                      >
                        {t('authLook.looks.preview')}
                      </button>
                      {canUpdate && look !== 'default' && (
                        <>
                          <button
                            type="button"
                            className="cortex-admin-btn cortex-admin-btn--primary"
                            aria-label={t('authLook.looks.turnOnLabel', { look: name })}
                            disabled={live}
                            onClick={() => openForm('now', look)}
                          >
                            {t('authLook.looks.turnOn')}
                          </button>
                          <button
                            type="button"
                            className="cortex-admin-btn"
                            aria-label={t('authLook.looks.scheduleLabel', { look: name })}
                            onClick={() => openForm('plan', look)}
                          >
                            {t('authLook.looks.schedule')}
                          </button>
                        </>
                      )}
                    </div>
                  </li>
                );
              })}
            </ul>
          </section>

          <Periods
            periods={data.periods}
            canUpdate={canUpdate}
            onChangeEnd={changeEnd}
            onDelete={(period) => show({ kind: 'delete', period })}
          />
          <AuthLookHistory />
        </>
      )}

      {open?.kind === 'preview' && <PreviewDialog look={open.look} onClose={close} />}
      {canUpdate && data && open?.kind === 'form' && (
        <PeriodDialog
          draft={open.draft}
          restored={open.restored}
          live={data.live}
          now={now}
          onSaved={setSaved}
          onClose={close}
        />
      )}
      {canUpdate && (open?.kind === 'off' || open?.kind === 'delete') && (
        <ConfirmDialog action={open.kind} period={open.period} onSaved={setSaved} onClose={close} />
      )}
    </div>
  );
}

function LoadFailure({
  forbidden,
  onRetry,
}: Readonly<{ forbidden: boolean; onRetry: () => void }>) {
  const { t } = useTranslation();
  const key = forbidden ? 'forbidden' : 'failed';
  return (
    <div className="cortex-admin-error" role="alert">
      <p>
        <strong>{t(`authLook.load.${key}Title`)}</strong>
      </p>
      <p>{t(`authLook.load.${key}Body`)}</p>
      {!forbidden && (
        <button type="button" className="cortex-admin-btn" onClick={onRetry}>
          {t('authLook.retry')}
        </button>
      )}
    </div>
  );
}

function NowPanel({
  data,
  canUpdate,
  onOff,
}: Readonly<{
  data: AdminAuthLook;
  canUpdate: boolean;
  onOff: (period: AuthLookPeriod) => void;
}>) {
  const { t } = useTranslation();
  const { live, next, loginUrl } = data;
  const name = (look: PreviewLook) => t(`authLook.looks.${look}.name`);

  const showing = live
    ? t('authLook.now.until', { look: name(live.look), time: formatAt(live.endsAt) })
    : name('default');
  // The default look comes next when the live period ends before another one starts.
  const gap = live && (!next || Date.parse(next.startsAt) > Date.parse(live.endsAt));
  let following = t('authLook.now.none');
  if (live && gap) {
    following = t('authLook.now.from', { look: name('default'), time: formatAt(live.endsAt) });
  } else if (next) {
    following = t('authLook.now.from', { look: name(next.look), time: formatAt(next.startsAt) });
  }

  return (
    <>
      <section className="cortex-admin-panel auth-look-now" aria-label={t('authLook.now.label')}>
        <dl>
          <div>
            <dt>{t('authLook.now.showing')}</dt>
            <dd>{showing}</dd>
          </div>
          <div>
            <dt>{t('authLook.now.next')}</dt>
            <dd>{following}</dd>
          </div>
        </dl>
        <div className="auth-look-actions">
          {loginUrl && (
            <a
              className="cortex-admin-btn"
              href={loginUrl}
              target="_blank"
              rel="noopener noreferrer"
            >
              {t('authLook.now.guest')}
            </a>
          )}
          {canUpdate && live && (
            <button
              type="button"
              className="cortex-admin-btn cortex-admin-btn--danger"
              onClick={() => onOff(live)}
            >
              {t('authLook.now.off')}
            </button>
          )}
        </div>
      </section>
      <p className="auth-look-muted">{t('authLook.now.hint')}</p>
    </>
  );
}

function Periods({
  periods,
  canUpdate,
  onChangeEnd,
  onDelete,
}: Readonly<{
  periods: readonly AuthLookPeriod[];
  canUpdate: boolean;
  onChangeEnd: (period: AuthLookPeriod) => void;
  onDelete: (period: AuthLookPeriod) => void;
}>) {
  const { t } = useTranslation();
  return (
    <section className="auth-look-section">
      <h2>{t('authLook.periods.title')}</h2>
      {periods.length === 0 ? (
        <p className="auth-look-muted">
          {t(canUpdate ? 'authLook.periods.empty' : 'authLook.periods.emptyReadOnly')}
        </p>
      ) : (
        <TableRegion label={t('authLook.periods.title')}>
          <table className="cortex-admin-table">
            <thead>
              <tr>
                <th scope="col">{t('authLook.periods.columns.look')}</th>
                <th scope="col">{t('authLook.periods.columns.start')}</th>
                <th scope="col">{t('authLook.periods.columns.end')}</th>
                <th scope="col">{t('authLook.periods.columns.state')}</th>
                {canUpdate && <th scope="col">{t('authLook.periods.columns.actions')}</th>}
              </tr>
            </thead>
            <tbody>
              {periods.map((period) => {
                const look = t(`authLook.looks.${period.look}.name`);
                return (
                  <tr key={period.id}>
                    <td data-label={t('authLook.periods.columns.look')}>
                      <strong>{look}</strong>
                    </td>
                    <td data-label={t('authLook.periods.columns.start')}>
                      {formatAt(period.startsAt)}
                    </td>
                    <td data-label={t('authLook.periods.columns.end')}>
                      {formatAt(period.endsAt)}
                    </td>
                    <td data-label={t('authLook.periods.columns.state')}>
                      <StatusPill
                        tone={STATE_TONE[period.state]}
                        label={t(`authLook.state.${period.state}`, {
                          time: formatAt(period.endsAt),
                        })}
                      />
                    </td>
                    {canUpdate && (
                      <td>
                        <div className="auth-look-actions">
                          {period.state !== 'ENDED' && (
                            <button
                              type="button"
                              className="cortex-admin-btn"
                              aria-label={t('authLook.periods.changeEndLabel', { look })}
                              onClick={() => onChangeEnd(period)}
                            >
                              {t('authLook.periods.changeEnd')}
                            </button>
                          )}
                          {period.state === 'UPCOMING' && (
                            <button
                              type="button"
                              className="cortex-admin-btn cortex-admin-btn--danger"
                              aria-label={t('authLook.periods.deleteLabel', { look })}
                              onClick={() => onDelete(period)}
                            >
                              {t('authLook.periods.delete')}
                            </button>
                          )}
                        </div>
                      </td>
                    )}
                  </tr>
                );
              })}
            </tbody>
          </table>
        </TableRegion>
      )}
      <p className="auth-look-muted">{t('authLook.periods.zone')}</p>
    </section>
  );
}
