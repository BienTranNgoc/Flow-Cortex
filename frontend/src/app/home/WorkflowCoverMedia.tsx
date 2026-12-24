import type { WorkflowResponse } from '@flow-cortex/api-client';
import { WorkflowIcon } from '../../features/dashboard/WorkflowIcon';
import { iconForWorkflow } from '../../features/dashboard/workflowIconKey';
import { coverForWorkflow, type CoverKind } from './workflowCover';
import './WorkflowCoverMedia.css';

interface WorkflowCoverMediaProps {
  readonly workflow?: WorkflowResponse;
  readonly coverSrc?: string | null;
  readonly coverKind?: CoverKind | null;
  readonly title?: string;
}

function VideoProbeIllustration() {
  return (
    <svg className="wf-cover-svg" viewBox="0 0 280 132" aria-hidden="true" focusable="false">
      <rect x="28" y="18" width="224" height="96" rx="10" className="wf-cover-svg__panel" />
      <rect x="42" y="32" width="84" height="54" rx="6" className="wf-cover-svg__screen" />
      <polygon points="78,49 78,69 96,59" className="wf-cover-svg__accent" />
      <rect x="138" y="34" width="96" height="10" rx="4" className="wf-cover-svg__bar-strong" />
      <rect x="138" y="52" width="72" height="8" rx="4" className="wf-cover-svg__bar" />
      <rect x="138" y="68" width="84" height="8" rx="4" className="wf-cover-svg__bar" />
      <rect x="42" y="96" width="46" height="8" rx="4" className="wf-cover-svg__chip" />
      <rect x="94" y="96" width="40" height="8" rx="4" className="wf-cover-svg__chip" />
      <rect x="140" y="96" width="36" height="8" rx="4" className="wf-cover-svg__chip" />
    </svg>
  );
}

function DemoPipelineIllustration({ variant }: Readonly<{ variant: 'ok' | 'fail' | 'pending' }>) {
  const midClass =
    variant === 'fail'
      ? 'wf-cover-svg__node--fail'
      : variant === 'pending'
        ? 'wf-cover-svg__node--pending'
        : 'wf-cover-svg__node--ok';
  const lastClass =
    variant === 'ok' ? 'wf-cover-svg__node--ok' : 'wf-cover-svg__node--pending';

  return (
    <svg className="wf-cover-svg" viewBox="0 0 280 132" aria-hidden="true" focusable="false">
      <line x1="78" y1="66" x2="112" y2="66" className="wf-cover-svg__edge" />
      <line
        x1="168"
        y1="66"
        x2="202"
        y2="66"
        className={variant === 'ok' ? 'wf-cover-svg__edge' : 'wf-cover-svg__edge--dashed'}
      />
      <rect x="26" y="44" width="54" height="44" rx="9" className="wf-cover-svg__node wf-cover-svg__node--ok" />
      <rect x="113" y="44" width="54" height="44" rx="9" className={`wf-cover-svg__node ${midClass}`} />
      <rect x="200" y="44" width="54" height="44" rx="9" className={`wf-cover-svg__node ${lastClass}`} />
      <circle cx="53" cy="66" r="6" className="wf-cover-svg__dot--ok" />
      <circle
        cx="140"
        cy="66"
        r="6"
        className={
          variant === 'fail'
            ? 'wf-cover-svg__dot--fail'
            : variant === 'pending'
              ? 'wf-cover-svg__dot--pending'
              : 'wf-cover-svg__dot--ok'
        }
      />
      <circle
        cx="227"
        cy="66"
        r="6"
        className={variant === 'ok' ? 'wf-cover-svg__dot--ok' : 'wf-cover-svg__dot--pending'}
      />
    </svg>
  );
}

/** Renders a non-cropped cover image or a token-driven vector illustration matching the workflow. */
export function WorkflowCoverMedia({
  workflow,
  coverSrc,
  coverKind,
  title,
}: Readonly<WorkflowCoverMediaProps>) {
  const matched = workflow ? coverForWorkflow(workflow) : null;
  const kind = coverKind ?? matched?.kind ?? null;
  const src = coverSrc !== undefined ? coverSrc : (matched?.src ?? null);

  if (src) {
    const contain = kind === 'dub-video';
    return (
      <img
        src={src}
        alt=""
        className={contain ? 'wf-cover-img wf-cover-img--contain' : 'wf-cover-img'}
        loading="lazy"
      />
    );
  }

  if (kind === 'video-probe') return <VideoProbeIllustration />;
  if (kind === 'demo-ok') return <DemoPipelineIllustration variant="ok" />;
  if (kind === 'demo-fail') return <DemoPipelineIllustration variant="fail" />;
  if (kind === 'demo-pending') return <DemoPipelineIllustration variant="pending" />;

  const iconKey = iconForWorkflow(workflow?.name ?? title);
  return (
    <div className="wf-cover-fallback" aria-hidden="true">
      <div className="wf-cover-fallback__tile">
        <WorkflowIcon icon={iconKey} size={28} />
      </div>
    </div>
  );
}
