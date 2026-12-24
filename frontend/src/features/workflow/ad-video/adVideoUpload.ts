import type { UploadRequest, UploadResponse } from '@flow-cortex/api-client';
import { imageUploadName } from '../imageUploadName';
import { extensionOf, IMAGE, sizeProblem, type FileProblem } from '../startRunSchema';

export interface MultiUploadDeps {
  requestUpload: (body: UploadRequest) => Promise<UploadResponse>;
  uploadFile: (
    url: string,
    file: File,
    headers: Record<string, string>,
    onProgress: (percent: number) => void,
  ) => Promise<void>;
}

export type MultiUploadPhase =
  | { kind: 'requesting' }
  | { kind: 'uploading'; percent: number; index: number; total: number }
  | { kind: 'done' };

const MIN_IMAGES = 1;
export const MAX_IMAGES = 3;
const IMAGE_MAX_MB = IMAGE.maxBytes / (1024 * 1024);

export type ImageProblem = FileProblem;

export type ImageRejectionReason =
  | 'invalid_type'
  | 'empty_file'
  | 'too_large'
  | 'duplicate'
  | 'limit_exceeded';

export interface ImageRejection {
  fileName: string;
  reason: ImageRejectionReason;
  maxMb?: number;
}

export interface PickImagesResult {
  accepted: File[];
  addedCount: number;
  rejected: ImageRejection[];
  maxImages: number;
}

function fileIdentityKey(file: File): string {
  return `${file.name}:${file.size}:${file.lastModified}`;
}

/**
 * Classifies incoming image files against current selection: keeps up to `maxImages` valid
 * unique images and records every skipped file with its specific reason.
 */
export function classifyPickedImages(
  current: readonly File[],
  incoming: readonly File[],
  maxImages = MAX_IMAGES,
): PickImagesResult {
  const accepted = [...current];
  const seen = new Set(current.map(fileIdentityKey));
  const rejected: ImageRejection[] = [];
  let addedCount = 0;

  for (const file of incoming) {
    if (!IMAGE.extensions.includes(extensionOf(file.name))) {
      rejected.push({ fileName: file.name, reason: 'invalid_type' });
      continue;
    }
    if (file.size < 1) {
      rejected.push({ fileName: file.name, reason: 'empty_file' });
      continue;
    }
    if (file.size > IMAGE.maxBytes) {
      rejected.push({ fileName: file.name, reason: 'too_large', maxMb: IMAGE_MAX_MB });
      continue;
    }
    const key = fileIdentityKey(file);
    if (seen.has(key)) {
      rejected.push({ fileName: file.name, reason: 'duplicate' });
      continue;
    }
    if (accepted.length >= maxImages) {
      rejected.push({ fileName: file.name, reason: 'limit_exceeded' });
      continue;
    }
    seen.add(key);
    accepted.push(file);
    addedCount += 1;
  }

  return { accepted, addedCount, rejected, maxImages };
}

/** Why a picked image cannot be checked, or `null` when it may be uploaded. */
export function imageFileProblem(file: File): ImageProblem | null {
  if (!IMAGE.extensions.includes(extensionOf(file.name))) {
    return { messageKey: 'workflow.validation.imageType' };
  }
  return sizeProblem(file, IMAGE);
}

export const EMPTY_IMAGE_LIST: ImageProblem = { messageKey: 'workflow.validation.noImage' };

export const TOO_MANY_IMAGES: ImageProblem = {
  messageKey: 'workflow.validation.tooManyImages',
};

/** Walks `files`; returns the first ImageProblem found or null. */
export function firstImageProblem(files: File[]): ImageProblem | null {
  if (files.length < MIN_IMAGES) {
    return EMPTY_IMAGE_LIST;
  }
  if (files.length > MAX_IMAGES) {
    return TOO_MANY_IMAGES;
  }
  for (const file of files) {
    const problem = imageFileProblem(file);
    if (problem) {
      return problem;
    }
  }
  return null;
}

/** Why a multi-image upload failed; `stage` is the boundary that refused, `cause` its error. */
export type MultiUploadStage = 'request' | 'upload';

export class MultiUploadError extends Error {
  readonly stage: MultiUploadStage;
  readonly index: number;
  override readonly cause: unknown;

  constructor(stage: MultiUploadStage, index: number, cause: unknown) {
    super(`Multi-upload failed at stage ${stage} (image ${index + 1})`);
    this.name = 'MultiUploadError';
    this.stage = stage;
    this.index = index;
    this.cause = cause;
  }
}

/**
 * Uploads every file sequentially (XHR has no per-file cancellation, so serial keeps the progress
 * bar honest and the request rate well-behaved). Stops on the first failure: no upload id is
 * returned, so the form cannot start a run referencing an object that never landed.
 */
export function createMultiUpload(deps: MultiUploadDeps) {
  let inFlight = false;

  return async function uploadAll(
    files: File[],
    onPhase: (phase: MultiUploadPhase) => void,
    uploaded?: WeakMap<File, string>,
  ): Promise<string[] | null> {
    if (inFlight) {
      return null;
    }
    inFlight = true;
    try {
      const uploadIds: string[] = [];
      for (let index = 0; index < files.length; index += 1) {
        const file = files[index]!;
        const prior = uploaded?.get(file);
        if (prior) {
          uploadIds.push(prior);
          continue;
        }
        let grant: UploadResponse;
        try {
          onPhase({ kind: 'requesting' });
          grant = await deps.requestUpload({
            fileName: await imageUploadName(file),
            size: file.size,
          });
        } catch (cause) {
          throw new MultiUploadError('request', index, cause);
        }
        try {
          await deps.uploadFile(grant.url, file, grant.headers, (percent) =>
            onPhase({ kind: 'uploading', percent, index, total: files.length }),
          );
        } catch (cause) {
          throw new MultiUploadError('upload', index, cause);
        }
        uploadIds.push(grant.uploadId);
        uploaded?.set(file, grant.uploadId);
      }
      onPhase({ kind: 'done' });
      return uploadIds;
    } finally {
      inFlight = false;
    }
  };
}
