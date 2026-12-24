import { useEffect, useMemo, useState } from 'react';
import { z } from 'zod';
import { MAX_IMAGES } from './adVideoUpload';
import { FILM_SCENES } from './filmScenes';

export const TEXT_FIELDS = [
  {
    id: 'product-name',
    name: 'productName',
    labelKey: 'workflow.adVideo.field.productName',
    placeholderKey: 'workflow.adVideo.productNamePlaceholder',
    required: true,
    maxLength: 200,
  },
  {
    id: 'product-description',
    name: 'description',
    labelKey: 'workflow.adVideo.field.description',
    placeholderKey: 'workflow.adVideo.descriptionPlaceholder',
    required: true,
    maxLength: 4000,
    multiline: true,
  },
] as const;

export type TextFieldName = (typeof TEXT_FIELDS)[number]['name'];

const DraftImageSchema = z.object({
  name: z.string().min(1),
  mimeType: z.string().min(1),
  url: z.string().url(),
});

type DraftImage = z.infer<typeof DraftImageSchema>;

const ProductDraftStateSchema = z.object({
  productDraft: z.object({
    productName: z.string().optional(),
    description: z.string().optional(),
    images: z.array(DraftImageSchema).optional(),
    sceneTexts: z.array(z.string()).optional(),
  }),
});

const MIME_TO_EXT: Record<string, string> = {
  'image/jpeg': '.jpg',
  'image/png': '.png',
  'image/webp': '.webp',
};

const NON_PRODUCT_DRAFT_NAMES = new Set(['mc', 'background']);

function normalizeDraftFileName(name: string, mimeType: string): string {
  const lower = name.toLowerCase();
  if (lower.endsWith('.jpg') || lower.endsWith('.jpeg') || lower.endsWith('.png') || lower.endsWith('.webp')) {
    return name;
  }
  const ext = MIME_TO_EXT[mimeType.toLowerCase()] ?? '.jpg';
  return `${name}${ext}`;
}

export function readInitialDraft(state: unknown): Record<TextFieldName, string> {
  const parsed = ProductDraftStateSchema.safeParse(state);
  if (!parsed.success) return { productName: '', description: '' };
  return {
    productName: parsed.data.productDraft.productName ?? '',
    description: parsed.data.productDraft.description ?? '',
  };
}

/** One text per film scene; empty where the previous run had none. */
export function readInitialScenes(state: unknown): string[] {
  const parsed = ProductDraftStateSchema.safeParse(state);
  const texts = parsed.success ? (parsed.data.productDraft.sceneTexts ?? []) : [];
  return FILM_SCENES.map((_, index) => texts[index] ?? '');
}

function readInitialImages(state: unknown): DraftImage[] {
  const parsed = ProductDraftStateSchema.safeParse(state);
  if (!parsed.success || !parsed.data.productDraft.images) return [];
  return parsed.data.productDraft.images
    .filter((item) => !NON_PRODUCT_DRAFT_NAMES.has(item.name.trim().toLowerCase()))
    .slice(0, MAX_IMAGES);
}

export function useObjectUrl(file: File | null): string | null {
  const url = useMemo(() => {
    if (!file || typeof URL.createObjectURL !== 'function') return null;
    return URL.createObjectURL(file);
  }, [file]);

  useEffect(() => {
    return () => {
      if (url && typeof URL.revokeObjectURL === 'function') {
        URL.revokeObjectURL(url);
      }
    };
  }, [url]);

  return url;
}

export function useProductDraftImages(locationState: unknown) {
  const [initialImages] = useState<DraftImage[]>(() => readInitialImages(locationState));
  const [restoringImages, setRestoringImages] = useState(initialImages.length > 0);
  const [unrestoredImages, setUnrestoredImages] = useState(0);
  const [files, setFiles] = useState<File[]>([]);

  useEffect(() => {
    if (initialImages.length === 0) return;
    const controller = new AbortController();
    void (async () => {
      const loaded: File[] = [];
      let failed = 0;
      for (const item of initialImages) {
        try {
          const response = await fetch(item.url, { signal: controller.signal });
          if (!response.ok) {
            failed += 1;
            continue;
          }
          const blob = await response.blob();
          const mime = blob.type || item.mimeType;
          const fileName = normalizeDraftFileName(item.name, mime);
          loaded.push(new File([blob], fileName, { type: mime }));
        } catch {
          if (controller.signal.aborted) return;
          failed += 1;
        }
      }
      if (controller.signal.aborted) return;
      if (loaded.length > 0) {
        setFiles((current) => (current.length > 0 ? current : loaded));
      }
      setUnrestoredImages(failed);
      setRestoringImages(false);
    })();
    return () => controller.abort();
  }, [initialImages]);

  const previewUrls = useMemo(() => {
    if (typeof URL.createObjectURL !== 'function') return [] as string[];
    return files.map((file) => URL.createObjectURL(file));
  }, [files]);

  useEffect(() => {
    return () => {
      if (typeof URL.revokeObjectURL === 'function') {
        for (const url of previewUrls) {
          URL.revokeObjectURL(url);
        }
      }
    };
  }, [previewUrls]);

  return {
    files,
    setFiles,
    previewUrls,
    restoringImages,
    unrestoredImages,
  };
}
