import { FilmStrip, User } from '@phosphor-icons/react';
import { useEffect, useRef, useState } from 'react';
import type { AdVideoTemplateId } from './adVideoPresets';

interface TemplateSampleVideoProps {
  templateId: AdVideoTemplateId;
  posterUrl?: string | undefined;
  alt: string;
}

/** Silent ambient looping 9:16 sample video with automatic poster fallback and zero controls. */
export function TemplateSampleVideo({
  templateId,
  posterUrl,
  alt,
}: Readonly<TemplateSampleVideoProps>) {
  const videoRef = useRef<HTMLVideoElement>(null);
  const [videoFailed, setVideoFailed] = useState(false);
  const [posterFailed, setPosterFailed] = useState(false);
  const sampleSrc = `/ad-video-samples/${templateId}.mp4`;

  useEffect(() => {
    const el = videoRef.current;
    if (!el || videoFailed) return;
    el.defaultMuted = true;
    el.muted = true;
    const playPromise = typeof el.play === 'function' ? el.play() : undefined;
    if (playPromise && typeof playPromise.catch === 'function') {
      void playPromise.catch(() => undefined);
    }
  }, [sampleSrc, videoFailed]);

  if (!videoFailed) {
    return (
      <video
        ref={videoRef}
        className="pv-choice-media"
        src={sampleSrc}
        autoPlay
        loop
        muted
        playsInline
        preload="auto"
        disablePictureInPicture
        aria-hidden="true"
        onCanPlay={(event) => {
          const el = event.currentTarget;
          el.muted = true;
          if (el.paused && typeof el.play === 'function') {
            void el.play().catch(() => undefined);
          }
        }}
        onError={() => setVideoFailed(true)}
      />
    );
  }

  if (posterUrl && !posterFailed) {
    return (
      <img
        className="pv-choice-media"
        src={posterUrl}
        alt={alt}
        onError={() => setPosterFailed(true)}
      />
    );
  }

  return (
    <div className="pv-choice-fallback" aria-hidden="true">
      {templateId === 'mc-v1' ? <User size={40} /> : <FilmStrip size={40} />}
    </div>
  );
}
