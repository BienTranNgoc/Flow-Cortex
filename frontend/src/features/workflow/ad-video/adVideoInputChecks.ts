import {
  authHeaders,
  checkAdVideoInputs as requestInputCheck,
  type AdVideoRunRequest,
} from '@flow-cortex/api-client';
import { z } from 'zod';

const Issue = z.object({
  target: z.enum(['product_1', 'product_2', 'product_3', 'mc', 'background', 'sceneNote']),
  code: z.enum([
    'invalid_image',
    'expired_image',
    'image_too_large',
    'duplicate_image',
    'product_mismatch',
    'product_unclear',
    'mc_face_unclear',
    'mc_multiple_faces',
    'mc_mouth_obscured',
    'background_conflict',
  ]),
  relatedTarget: z.string().nullish(),
});

const Result = z.object({
  status: z.enum(['clear', 'blocked', 'warning', 'unavailable', 'skipped']),
  issues: z.array(Issue),
});

export type AdVideoInputCheck = z.infer<typeof Result>;
export type AdVideoInputIssue = z.infer<typeof Issue>;

export function imageIssueTarget(target: string, productNames: readonly string[]): string {
  if (!target.startsWith('product_')) return '';
  return productNames[Number(target.slice(-1)) - 1] ?? '';
}

export async function checkAdVideoInputs(
  body: AdVideoRunRequest,
  signal: AbortSignal,
): Promise<AdVideoInputCheck> {
  const response = await requestInputCheck(body, { ...authHeaders(), signal });
  const status: number = response.status;
  if (status !== 200) {
    return { status: [400, 401, 403].includes(status) ? 'blocked' : 'unavailable', issues: [] };
  }
  return Result.parse(response.data);
}
