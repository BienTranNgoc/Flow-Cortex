import { FilmStrip, User } from '@phosphor-icons/react';
import { useEffect, useRef, useState } from 'react';
import type { AdVideoTemplateId } from './adVideoPresets';

const SAMPLE_PLAYBACK_RATE = 0.75;
const REST_FRAME_SECONDS = 0.6;

interface TemplateSampleVideoProps {
  templateId: AdVideoTemplateId;
  posterUrl?: string | undefined;
  alt: string;
  active?: boolean;
}

/** Hover-to-play silent 9:16 sample video: rests on a clear frame until hovered/focused, zero controls. */
export function TemplateSampleVideo({
  templateId,
  posterUrl,
  alt,
  active = false,
}: Readonly<TemplateSampleVideoProps>) {
  const videoRef = useRef<HTMLVideoElement>(null);
  const [failedSrc, setFailedSrc] = useState<string | null>(null);
  const [failedPosterUrl, setFailedPosterUrl] = useState<string | null>(null);
  const sampleSrc = `/ad-video-samples/${templateId}.mp4`;
  const videoFailed = failedSrc === sampleSrc;
  const posterFailed = failedPosterUrl === (posterUrl ?? null);

  useEffect(() => {
    const el = videoRef.current;
    if (!el || videoFailed) return;
    el.defaultMuted = true;
    el.muted = true;
    el.playbackRate = SAMPLE_PLAYBACK_RATE;

    if (active) {
      const reducedMotion =
        typeof window !== 'undefined' &&
        typeof window.matchMedia === 'function' &&
        window.matchMedia('(prefers-reduced-motion: reduce)').matches;
      if (reducedMotion) return;
      const playPromise = typeof el.play === 'function' ? el.play() : undefined;
      if (playPromise && typeof playPromise.catch === 'function') {
        void playPromise.catch(() => undefined);
      }
      return;
    }

    if (typeof el.pause === 'function') {
      el.pause();
    }
    if (el.readyState >= 1) {
      el.currentTime = REST_FRAME_SECONDS;
    }
  }, [active, sampleSrc, videoFailed]);

  if (!videoFailed) {
    return (
      <video
        ref={videoRef}
        className="pv-choice-media"
        src={sampleSrc}
        loop
        muted
        playsInline
        preload="metadata"
        disablePictureInPicture
        aria-hidden="true"
        onLoadedMetadata={(event) => {
          const el = event.currentTarget;
          el.muted = true;
          el.playbackRate = SAMPLE_PLAYBACK_RATE;
          if (!active) {
            el.currentTime = REST_FRAME_SECONDS;
          }
        }}
        onError={() => setFailedSrc(sampleSrc)}
      >
        <track kind="captions" />
      </video>
    );
  }

  if (posterUrl && !posterFailed) {
    return (
      <img
        className="pv-choice-media"
        src={posterUrl}
        alt={alt}
        onError={() => setFailedPosterUrl(posterUrl)}
      />
    );
  }

  return (
    <div className="pv-choice-fallback" aria-hidden="true">
      {templateId === 'mc-v1' ? <User size={40} /> : <FilmStrip size={40} />}
    </div>
  );
}
