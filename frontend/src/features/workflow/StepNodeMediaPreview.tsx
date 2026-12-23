import {
  authHeaders,
  getOutputUrl,
  unwrap,
  type RunStepOutputResponse,
  type RunStepResponse,
} from '@flow-cortex/api-client';
import { useQuery } from '@tanstack/react-query';

const IMAGE_EXTENSIONS = ['.png', '.jpg', '.jpeg', '.webp'];

function isVideoOutput(output: RunStepOutputResponse): boolean {
  const name = output.name.toLowerCase();
  return Boolean(output.mime?.startsWith('video/') || name.endsWith('.mp4') || name.endsWith('.webm'));
}

function isImageOutput(output: RunStepOutputResponse): boolean {
  const name = output.name.toLowerCase();
  return Boolean(
    output.mime?.startsWith('image/') || IMAGE_EXTENSIONS.some((ext) => name.endsWith(ext)),
  );
}

function pickPreviewOutput(outputs: readonly RunStepOutputResponse[] | undefined): RunStepOutputResponse | undefined {
  if (!outputs || outputs.length === 0) return undefined;
  return outputs.find(isVideoOutput) ?? outputs.find(isImageOutput);
}

interface StepNodeMediaPreviewProps {
  readonly runId?: string | undefined;
  readonly step: RunStepResponse;
}

/**
 * Compact inline media preview (video or image) rendered directly inside a completed step node
 * so members can inspect generated frames/clips without clicking into each step first.
 */
export function StepNodeMediaPreview({ runId, step }: Readonly<StepNodeMediaPreviewProps>) {
  const media = step.status === 'completed' ? pickPreviewOutput(step.outputs) : undefined;
  if (!runId || !media || typeof step.stepOrder !== 'number') {
    return null;
  }
  return <StoredMediaPreview runId={runId} stepOrder={step.stepOrder} media={media} />;
}

interface StoredMediaPreviewProps {
  readonly runId: string;
  readonly stepOrder: number;
  readonly media: RunStepOutputResponse;
}

function StoredMediaPreview({ runId, stepOrder, media }: Readonly<StoredMediaPreviewProps>) {
  const query = useQuery({
    queryKey: ['run-step-node-preview', runId, stepOrder, media.name],
    queryFn: () => unwrap(getOutputUrl(runId, stepOrder, media.name, authHeaders())),
    staleTime: 60_000,
    retry: false,
  });

  if (!query.data?.url) {
    return null;
  }

  return (
    <span className="pipeline-media-preview">
      {isVideoOutput(media) ? (
        <video
          src={query.data.url}
          controls
          muted
          playsInline
          preload="metadata"
          className="pipeline-media-preview__video"
          aria-label={media.name}
          onClick={(event) => event.stopPropagation()}
        />
      ) : (
        <img
          src={query.data.url}
          alt={media.name}
          loading="lazy"
          className="pipeline-media-preview__img"
        />
      )}
    </span>
  );
}
