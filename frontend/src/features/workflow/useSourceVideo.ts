import type { RunInputResponse } from '@flow-cortex/api-client';
import { useRef, useState } from 'react';
import { mediaErrorAction } from '../../lib/signedLinks';
import { useRunInputsQuery } from './useWorkflows';

const isVideo = (input: RunInputResponse) => input.kind === 'video';

/** The video the member uploaded for a run, with a fresh link when its own has expired. */
export function useSourceVideo(runId: string) {
  const inputs = useRunInputsQuery(runId);
  const videoRef = useRef<HTMLVideoElement>(null);
  const [source, setSource] = useState<RunInputResponse | null>(null);
  const [gone, setGone] = useState(false);
  const renewalAsked = useRef(false);
  const resume = useRef<{ at: number; playing: boolean } | null>(null);

  // The query renews its links by itself; a playing video keeps the one it started with.
  const found = inputs.data?.find(isVideo);
  if (!source && found) setSource(found);

  const onError = async () => {
    if (!source || mediaErrorAction(renewalAsked.current, source.expiresAt) === 'unavailable') {
      setGone(true);
      return;
    }
    renewalAsked.current = true;
    const failed = videoRef.current;
    resume.current = failed && { at: failed.currentTime, playing: !failed.paused };
    const next = (await inputs.refetch()).data?.find(isVideo);
    if (next && next.url !== source.url) setSource(next);
    else setGone(true);
  };

  const onLoadedMetadata = () => {
    renewalAsked.current = false;
    const video = videoRef.current;
    if (resume.current && video) {
      video.currentTime = resume.current.at;
      // A new source starts paused. The browser may refuse to play without a press.
      if (resume.current.playing) video.play().catch(() => {});
    }
    resume.current = null;
  };

  return {
    videoRef,
    url: gone ? undefined : source?.url,
    loading: inputs.isPending,
    onError: () => void onError(),
    onLoadedMetadata,
  };
}

export type SourceVideo = ReturnType<typeof useSourceVideo>;
