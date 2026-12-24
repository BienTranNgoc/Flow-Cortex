import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { BusyRegion } from '../../app/BusyRegion';
import { Skeleton } from '../../app/Skeleton';
import type { SourceVideo } from './useSourceVideo';

interface DubSourceVideoProps {
  video: SourceVideo;
  /** The Vietnamese line spoken at the current time, as it is in its box now. */
  caption: string | undefined;
  onTime: (ms: number) => void;
}

/** The uploaded video of a dub review, with the line being reviewed as its caption. */
export function DubSourceVideo({ video, caption, onTime }: Readonly<DubSourceVideoProps>) {
  const { t } = useTranslation();
  const [captioned, setCaptioned] = useState(true);

  if (video.loading) {
    return (
      <BusyRegion label={t('workflow.inputs.loading')}>
        <Skeleton shape="card" />
      </BusyRegion>
    );
  }
  if (!video.url) {
    return <p className="dub-source-missing">{t('dub.review.videoMissing')}</p>;
  }
  return (
    <div className="dub-source">
      <div className="dub-source-frame">
        <video // NOSONAR: the translated lines are shown over the video and beside it
          ref={video.videoRef}
          aria-label={t('dub.review.video')}
          controls
          playsInline
          preload="metadata"
          src={video.url}
          onError={video.onError}
          onLoadedMetadata={video.onLoadedMetadata}
          onTimeUpdate={(event) => onTime(event.currentTarget.currentTime * 1000)}
        />
        {captioned && caption && (
          // Hidden from screen readers: the same text is in the line's own box.
          <p className="dub-source-caption" lang="vi" aria-hidden="true">
            <span>{caption}</span>
          </p>
        )}
      </div>
      <label className="dub-source-toggle">
        <input
          type="checkbox"
          checked={captioned}
          onChange={(event) => setCaptioned(event.target.checked)}
        />
        {t('dub.review.caption')}
      </label>
    </div>
  );
}
