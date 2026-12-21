import type { WorkflowResponse } from '@flow-cortex/api-client';
import adVideoCover from '../../assets/covers/ad-video.jpg';
import cvCheckCover from '../../assets/covers/cv-check.jpg';
import dubVideoCover from '../../assets/covers/dub-video.jpg';

export type CoverKind = 'ad-video' | 'dub-video' | 'cv-check';

const COVER_BY_KIND: Record<CoverKind, string> = {
  'ad-video': adVideoCover,
  'dub-video': dubVideoCover,
  'cv-check': cvCheckCover,
};

export function coverAsset(kind: CoverKind): string {
  return COVER_BY_KIND[kind];
}

/** Matches a workflow to one of the 3 editorial cover illustrations when applicable. */
export function coverForWorkflow(workflow: WorkflowResponse): { kind: CoverKind; src: string } | null {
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

  if (
    name.includes('douyin') ||
    name.includes('dub') ||
    name.includes('dịch') ||
    name.includes('video') ||
    stepTypes.some((t) => t.includes('lipsync') || t.includes('extract_audio') || t.includes('probe'))
  ) {
    return { kind: 'dub-video', src: dubVideoCover };
  }

  return null;
}
