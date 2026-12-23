import type { RunStepResponse } from '@flow-cortex/api-client';
import { DownloadSimple } from '@phosphor-icons/react/dist/csr/DownloadSimple';
import { useEffect, useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { openInCurrentTab } from './browser';
import './DubResult.css';
import { useOutputUrlMutation } from './useWorkflows';

interface PlayerProps {
  runId: string;
  stepOrder: number;
  name: string;
}

/** The player is open from the start, without playing, and asks for its own link. */
function Player({ runId, stepOrder, name }: Readonly<PlayerProps>) {
  const { t } = useTranslation();
  const playerUrl = useOutputUrlMutation(runId, stepOrder, name);
  const downloadUrl = useOutputUrlMutation(runId, stepOrder, name);
  const [videoUrl, setVideoUrl] = useState<string | null>(null);
  const [retried, setRetried] = useState(false);
  const [failed, setFailed] = useState(false);

  const askForLink = playerUrl.mutate;
  useEffect(() => {
    askForLink(undefined, { onSuccess: ({ url }) => setVideoUrl(url) });
  }, [askForLink]);

  // Links expire: one fresh link recovers an open player, a second failure is another problem.
  const onPlayerError = () => {
    if (retried || playerUrl.isPending) {
      setFailed(true);
      return;
    }
    setRetried(true);
    askForLink(undefined, { onSuccess: ({ url }) => setVideoUrl(url) });
  };

  const onDownload = () => {
    if (downloadUrl.isPending) return;
    downloadUrl.mutate(undefined, { onSuccess: ({ url }) => openInCurrentTab(url) });
  };

  return (
    <div className="video-artifact-card">
      {videoUrl ? (
        <div className="video-player-frame">
          <video
            className="video-player-element"
            controls
            playsInline
            preload="metadata"
            src={videoUrl}
            onError={onPlayerError}
          >
            <track kind="captions" />
            {t('workflow.download.cannotPlay')}
          </video>
        </div>
      ) : (
        playerUrl.isPending && (
          <output className="dub-result-loading">{t('workflow.download.loadingVideo')}</output>
        )
      )}
      {(failed || playerUrl.isError) && (
        <p role="alert" className="run-step-download-error">
          {t('workflow.download.playFailed')}
        </p>
      )}
      <div className="video-artifact-actions run-step-downloads">
        <button
          type="button"
          className="video-download-btn action-cta"
          onClick={onDownload}
          aria-disabled={downloadUrl.isPending}
          aria-busy={downloadUrl.isPending}
        >
          <DownloadSimple size={16} weight="regular" aria-hidden="true" />
          <span>
            {downloadUrl.isPending
              ? t('workflow.download.gettingFile')
              : t('dub.run.downloadVideo')}
          </span>
        </button>
      </div>
      {downloadUrl.isError && (
        <p role="alert" className="run-step-download-error">
          {t('workflow.download.linkError')}
        </p>
      )}
    </div>
  );
}

interface DubResultVideoProps {
  runId: string;
  steps: readonly RunStepResponse[];
}

/** A finished dub's result: the first video its last step stored, when it stored one. */
export function DubResultVideo({ runId, steps }: Readonly<DubResultVideoProps>) {
  const { t } = useTranslation();
  const titleId = useId();
  const last = steps.at(-1);
  const video = last?.outputs?.find((output) => output.mime?.startsWith('video/'));
  if (!video || last?.stepOrder === undefined) {
    return null;
  }
  return (
    <section className="dub-result-video" aria-labelledby={titleId}>
      <h2 id={titleId}>{t('dub.run.yourVideo')}</h2>
      <Player runId={runId} stepOrder={last.stepOrder} name={video.name} />
    </section>
  );
}
