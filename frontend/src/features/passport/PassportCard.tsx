import { ApiError } from '@flow-cortex/api-client';
import { useEffect, useId, useRef, useState } from 'react';
import { ConfirmDialog } from './ConfirmDialog';
import { isLocalLink } from './isLocalLink';
import './PassportCard.css';
import type { OwnerPassport, PassportSettings } from './passportApi';
import {
  useChangePassportMutation,
  useCreatePassportMutation,
  useOwnerPassportQuery,
  useRetry,
} from './usePassport';

/** Creating again returns the existing passport with its own settings, which may not be the asked ones. */
function createdMessage(passport: OwnerPassport, askedToShowLines: boolean): string {
  if (!passport.enabled) return 'This video already has a passport, and it is off.';
  if (passport.showLines !== askedToShowLines) {
    const lines = passport.showLines ? 'shown to viewers' : 'hidden from viewers';
    return `This video already has a passport. Its lines are ${lines}.`;
  }
  return 'The passport is ready.';
}

/** A refusal keeps the server's own sentence; a broken request or a server fault gets ours. */
function createProblem(error: unknown): string {
  const refusal =
    error instanceof ApiError && error.status === 409 ? error.problem?.detail : undefined;
  return refusal ?? 'The passport could not be created. Your video is not affected.';
}

interface ShareProps {
  passport: OwnerPassport;
  onSay: (message: string) => void;
}

function Share({ passport: { url, qr }, onSay }: Readonly<ShareProps>) {
  if (!url) {
    return (
      <p className="passport-warning">
        There is no link yet, because this server has no public address set.
      </p>
    );
  }
  const onCopy = async () => {
    try {
      await navigator.clipboard.writeText(url);
      onSay('Link copied.');
    } catch {
      onSay("Couldn't copy the link. Select it above and copy it.");
    }
  };
  return (
    <>
      {qr && (
        <img className="passport-qr" src={qr} alt="QR code that opens this video's passport" />
      )}
      <p className="passport-url">{url}</p>
      {isLocalLink(url) && (
        <p className="passport-warning">
          This link opens only on this computer or this network. Other people can&apos;t open it.
        </p>
      )}
      <div className="passport-actions">
        <button type="button" onClick={() => void onCopy()}>
          Copy link
        </button>
        <a className="passport-open" href={url} target="_blank" rel="noreferrer">
          Open passport<span className="visually-hidden"> in a new tab</span>
        </a>
      </div>
    </>
  );
}

/** The owner's side of a finished dub's passport. Whatever fails here, the video stays usable. */
export function PassportCard({ runId }: Readonly<{ runId: string }>) {
  const titleId = useId();
  const headingRef = useRef<HTMLHeadingElement>(null);
  const passportQuery = useOwnerPassportQuery(runId);
  const create = useCreatePassportMutation(runId);
  const change = useChangePassportMutation(runId);
  const [dialog, setDialog] = useState<'create' | 'switch-off'>();
  const [showLines, setShowLines] = useState(false);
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
    message: (passport: OwnerPassport) => string,
    buttonLeaves: boolean,
  ) => {
    if (sending.current) return;
    sending.current = true;
    setSaid('');
    try {
      setSaid(message(await action()));
      if (buttonLeaves) setReplaced((count) => count + 1);
    } catch {
      // The mutation holds the error, which the alerts below read.
    } finally {
      sending.current = false;
      setDialog(undefined);
    }
  };
  const onChange = (settings: PassportSettings, message: string) =>
    void run(
      () => change.mutateAsync(settings),
      () => message,
      settings.enabled !== undefined,
    );

  const passport = passportQuery.data;
  return (
    <section className="passport-card" aria-labelledby={titleId}>
      <h2 id={titleId} ref={headingRef} tabIndex={-1}>
        Video passport
      </h2>
      {passportQuery.isPending && <output>Loading the passport…</output>}
      {passport === undefined && passportQuery.isError && (
        <>
          <p role="alert">Could not load the passport. Your video is not affected.</p>
          <button type="button" onClick={onRetry}>
            Try again
          </button>
        </>
      )}
      {passport === null && (
        <>
          <p>
            Give viewers a link that shows which lines kept the AI draft and which you changed. It
            costs no credits.
          </p>
          <button
            type="button"
            aria-haspopup="dialog"
            onClick={() => {
              create.reset();
              setShowLines(false);
              setDialog('create');
            }}
          >
            Create passport
          </button>
          {create.isError && <p role="alert">{createProblem(create.error)}</p>}
        </>
      )}
      {passport?.enabled && (
        <>
          <Share passport={passport} onSay={setSaid} />
          <p className="passport-state">
            <strong>On</strong> · Lines: {passport.showLines ? 'shown to viewers' : 'hidden'}
          </p>
          <div className="passport-actions">
            <button
              type="button"
              aria-disabled={change.isPending}
              onClick={() =>
                onChange(
                  { showLines: !passport.showLines },
                  passport.showLines
                    ? 'The lines are hidden from viewers.'
                    : 'Viewers can read every line now.',
                )
              }
            >
              {passport.showLines ? 'Hide lines' : 'Show lines'}
            </button>
            <button
              type="button"
              aria-haspopup="dialog"
              aria-disabled={change.isPending}
              onClick={() => {
                if (sending.current) return;
                change.reset();
                setDialog('switch-off');
              }}
            >
              Switch off
            </button>
          </div>
        </>
      )}
      {passport && !passport.enabled && (
        <>
          <p>
            <strong>Off.</strong> Nobody can open the passport. Switching it on brings back the same
            link and QR code.
          </p>
          <button
            type="button"
            aria-disabled={change.isPending}
            onClick={() => onChange({ enabled: true }, 'The passport is on again.')}
          >
            Switch on
          </button>
        </>
      )}
      {passport && change.isError && (
        <p role="alert">Could not change the passport. Try again. Your video is not affected.</p>
      )}
      <p role="status" className="passport-said">
        {said}
      </p>
      <ConfirmDialog
        open={dialog === 'create'}
        title="Create a passport?"
        cancelLabel="Cancel"
        confirmLabel="Create"
        busyLabel="Creating…"
        busy={create.isPending}
        onCancel={() => setDialog(undefined)}
        onConfirm={() =>
          void run(
            () => create.mutateAsync(showLines),
            (created) => createdMessage(created, showLines),
            true,
          )
        }
      >
        <p>
          Anyone with the link can see how many lines kept the AI draft and how many were changed,
          the voice, the length and the export time.
        </p>
        <label className="passport-choice">
          <input
            type="checkbox"
            checked={showLines}
            disabled={create.isPending}
            onChange={(event) => setShowLines(event.currentTarget.checked)}
          />
          <span>Also show every line: the Chinese, the AI draft and the text you approved</span>
        </label>
      </ConfirmDialog>
      <ConfirmDialog
        open={dialog === 'switch-off'}
        title="Switch off this passport?"
        cancelLabel="Keep it on"
        confirmLabel="Switch off"
        busyLabel="Switching off…"
        busy={change.isPending}
        onCancel={() => setDialog(undefined)}
        onConfirm={() => onChange({ enabled: false }, 'The passport is off.')}
      >
        <p>
          The link and the QR code will stop opening. People who already opened the page or took a
          screenshot keep what they saw.
        </p>
      </ConfirmDialog>
    </section>
  );
}
