import { useQuery } from '@tanstack/react-query';
import { authHeaders, listTemplates, unwrap } from '@flow-cortex/api-client';
import type { TFunction } from 'i18next';
import { z } from 'zod';

const ProductVideoTemplateSpecSchema = z.object({
  id: z.enum(['showroom-v1', 'mc-v1']),
  version: z.number().int().positive(),
  estimatedCredits: z.number().nonnegative().nullable().optional(),
  maxProductImages: z.number().int().positive(),
  requiredRoles: z.array(z.string()),
  optionalRoles: z.array(z.string()),
  available: z.boolean().default(true),
});

const McPresetOptionSchema = z.object({
  id: z.string().min(1),
  voiceGender: z.enum(['male', 'female']),
  imageUrl: z.string().min(1),
});

const BackgroundPresetOptionSchema = z.object({
  id: z.string().min(1),
  imageUrl: z.string().min(1),
});

export const ProductVideoTemplatesCatalogSchema = z.object({
  templates: z.array(ProductVideoTemplateSpecSchema).min(1),
  mcPresets: z.array(McPresetOptionSchema),
  backgroundPresets: z.array(BackgroundPresetOptionSchema),
});

export type ProductVideoTemplateId = 'showroom-v1' | 'mc-v1';
export type VoiceGender = 'male' | 'female';
export type ProductVideoTemplateSpec = z.infer<typeof ProductVideoTemplateSpecSchema>;
export type McPresetOption = z.infer<typeof McPresetOptionSchema>;
export type BackgroundPresetOption = z.infer<typeof BackgroundPresetOptionSchema>;
export type ProductVideoTemplatesCatalog = z.infer<typeof ProductVideoTemplatesCatalogSchema>;

/** The server serves stable ids only; the member sees the copy of their language. */
export function templateName(t: TFunction, id: string): string {
  return t(`workflow.productVideo.template.${id}.name`, { defaultValue: id });
}

export function templateSummary(t: TFunction, id: string): string {
  return t(`workflow.productVideo.template.${id}.summary`, { defaultValue: '' });
}

export function mcPresetLabel(t: TFunction, id: string): string {
  return t(`workflow.productVideo.mcPreset.${id}`, { defaultValue: id });
}

export function backgroundPresetLabel(t: TFunction, id: string): string {
  return t(`workflow.productVideo.bgPreset.${id}`, { defaultValue: id });
}

async function fetchProductVideoTemplates(): Promise<ProductVideoTemplatesCatalog> {
  return ProductVideoTemplatesCatalogSchema.parse(await unwrap(listTemplates(authHeaders())));
}

export function useProductVideoTemplatesQuery() {
  return useQuery({
    queryKey: ['product-video-templates'],
    queryFn: fetchProductVideoTemplates,
    staleTime: 5 * 60 * 1000,
  });
}
