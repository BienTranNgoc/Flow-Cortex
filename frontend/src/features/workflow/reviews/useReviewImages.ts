import { useEffect, useRef, useState } from 'react';
import {
  authHeaders,
  createReviewImageUpload,
  unwrap,
  type ReviewImageResponse,
} from '@flow-cortex/api-client';
import { problemDetailOf } from '../../../lib/problemMessage';
import { extensionOf, IMAGE } from '../startRunSchema';
import { uploadFile } from '../uploadFile';

export const MAX_REVIEW_IMAGES = 5;
export const REVIEW_IMAGE_MAX_MB = 5;

/** `id` is what the review is saved with: the id of a kept image, or of a finished upload. */
export interface ReviewImage {
  readonly localId: number;
  readonly name: string;
  readonly url: string;
  readonly id: string | null;
}

/** A translated sentence, or the server's own words. */
export type ImageProblem =
  | { readonly key: 'type' | 'size' | 'tooMany' | 'failed'; readonly name: string }
  | { readonly text: string };

function fileProblem(file: File): ImageProblem | null {
  if (!IMAGE.extensions.includes(extensionOf(file.name))) return { key: 'type', name: file.name };
  if (file.size === 0 || file.size > REVIEW_IMAGE_MAX_MB * 1024 * 1024) {
    return { key: 'size', name: file.name };
  }
  return null;
}

/** The images of the review being written: those it already has, plus files uploaded as they are picked. */
export function useReviewImages(workflowId: string, saved: readonly ReviewImageResponse[]) {
  const nextId = useRef(saved.length);
  const [images, setImages] = useState<readonly ReviewImage[]>(() =>
    saved.map((image, index) => ({ localId: index, name: '', url: image.url, id: image.id })),
  );
  const [problem, setProblem] = useState<ImageProblem | null>(null);
  const previews = useRef<string[]>([]);
  const uploads = useRef(new AbortController());

  useEffect(() => {
    // A fresh controller per mount, because a development remount runs the cleanup once first.
    const controller = new AbortController();
    uploads.current = controller;
    const made = previews.current;
    return () => {
      controller.abort();
      made.forEach((url) => URL.revokeObjectURL(url));
    };
  }, []);

  const drop = (localId: number) =>
    setImages((current) => current.filter((image) => image.localId !== localId));

  const upload = async (localId: number, file: File) => {
    const { signal } = uploads.current;
    try {
      const grant = await unwrap(
        createReviewImageUpload(
          workflowId,
          { fileName: file.name, size: file.size },
          authHeaders(),
        ),
      );
      await uploadFile(grant.url, file, grant.headers, () => undefined, signal);
      setImages((current) =>
        current.map((image) =>
          image.localId === localId ? { ...image, id: grant.uploadId } : image,
        ),
      );
    } catch (error) {
      if (signal.aborted) return;
      drop(localId);
      const text = problemDetailOf(error);
      setProblem(text ? { text } : { key: 'failed', name: file.name });
    }
  };

  const add = (files: readonly File[]) => {
    setProblem(null);
    let free = MAX_REVIEW_IMAGES - images.length;
    for (const file of files) {
      const refused = fileProblem(file);
      if (refused) {
        setProblem(refused);
      } else if (free === 0) {
        setProblem({ key: 'tooMany', name: file.name });
      } else {
        free -= 1;
        const localId = nextId.current++;
        const url = URL.createObjectURL(file);
        previews.current.push(url);
        setImages((current) => [...current, { localId, name: file.name, url, id: null }]);
        void upload(localId, file);
      }
    }
  };

  return {
    images,
    problem,
    uploading: images.some((image) => image.id === null),
    ids: images.flatMap((image) => (image.id === null ? [] : [image.id])),
    add,
    remove: (localId: number) => {
      setProblem(null);
      drop(localId);
    },
  };
}
