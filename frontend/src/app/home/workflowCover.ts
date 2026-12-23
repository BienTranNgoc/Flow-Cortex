import type { WorkflowResponse } from '@flow-cortex/api-client';
import adVideoCover from '../../assets/covers/ad-video.jpg';
import cvCheckCover from '../../assets/covers/cv-check.jpg';
import dubVideoCover from '../../assets/covers/dub-video.jpg';

export type CoverKind =
  | 'ad-video'
  | 'dub-video'
  | 'cv-check'
  | 'video-probe'
  | 'demo-ok'
  | 'demo-fail'
  | 'demo-pending';

export interface WorkflowCoverMatch {
  readonly kind: CoverKind;
  readonly src: string | null;
}

const COVER_BY_KIND: Partial<Record<CoverKind, string>> = {
  'ad-video': adVideoCover,
  'dub-video': dubVideoCover,
  'cv-check': cvCheckCover,
};

export function coverAsset(kind: CoverKind): string {
  return COVER_BY_KIND[kind] ?? '';
}

/** Matches a workflow to a tailored raster or vector cover illustration. */
export function coverForWorkflow(workflow: WorkflowResponse): WorkflowCoverMatch | null {
  const name = (workflow.name ?? '').toLowerCase();
  const stepTypes = (workflow.steps ?? []).map((s) => (s.type ?? '').toLowerCase());

  if (
    name.includes('ad video') ||
    name.includes('quảng cáo') ||
    stepTypes.some((t) => t.includes('ad_script') || t.includes('ad_video'))
  ) {
    return { kind: 'ad-video', src: adVideoCover };
  }

  if (
    name.includes('cv') ||
    stepTypes.some((t) => t.includes('evaluate_cv') || t.includes('recommend_jobs'))
  ) {
    return { kind: 'cv-check', src: cvCheckCover };
  }

  if (name.includes('check a video') || name.includes('probe') || stepTypes.some((t) => t === 'probe')) {
    return { kind: 'video-probe', src: null };
  }

  if (
    name.includes('douyin') ||
    name.includes('dub') ||
    name.includes('dịch') ||
    name.includes('repurpose') ||
    stepTypes.some((t) => t.includes('lipsync') || t.includes('extract_audio'))
  ) {
    return { kind: 'dub-video', src: dubVideoCover };
  }

  if (name.includes('failing')) {
    return { kind: 'demo-fail', src: null };
  }

  if (name.includes('incomplete')) {
    return { kind: 'demo-pending', src: null };
  }

  if (name.includes('echo') || name.includes('demo')) {
    return { kind: 'demo-ok', src: null };
  }

  return null;
}
