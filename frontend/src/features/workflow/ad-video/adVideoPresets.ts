import { useQuery } from '@tanstack/react-query';
import { authHeaders, listTemplates, unwrap } from '@flow-cortex/api-client';
import type { TFunction } from 'i18next';
import { z } from 'zod';

const AdVideoTemplateSpecSchema = z.object({
  id: z.enum(['showroom-v1', 'mc-v1', 'film-v1']),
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

export const AdVideoTemplatesCatalogSchema = z.object({
  templates: z.array(AdVideoTemplateSpecSchema).min(1),
  mcPresets: z.array(McPresetOptionSchema),
  backgroundPresets: z.array(BackgroundPresetOptionSchema),
  clipAvailability: z
    .object({
      available: z.boolean(),
      reason: z.enum(['REGION', 'DAILY_LIMIT']).optional(),
      limit: z.number().int().optional(),
      reopensAt: z.string().optional(),
      coldStartNotice: z.boolean().optional(),
    })
    .optional(),
  mcUploadEnabled: z.boolean().optional(),
});

export type AdVideoTemplateId = 'showroom-v1' | 'mc-v1' | 'film-v1';
export type VoiceGender = 'male' | 'female';
export type AdVideoTemplateSpec = z.infer<typeof AdVideoTemplateSpecSchema>;
export type McPresetOption = z.infer<typeof McPresetOptionSchema>;
export type BackgroundPresetOption = z.infer<typeof BackgroundPresetOptionSchema>;
export type AdVideoTemplatesCatalog = z.infer<typeof AdVideoTemplatesCatalogSchema>;

/** The server serves stable ids only; the member sees the copy of their language. */
export function templateName(t: TFunction, id: string): string {
  return t(`workflow.adVideo.template.${id}.name`, { defaultValue: id });
}

export function templateSummary(t: TFunction, id: string): string {
  return t(`workflow.adVideo.template.${id}.summary`, { defaultValue: '' });
}

export function mcPresetLabel(t: TFunction, id: string): string {
  return t(`workflow.adVideo.mcPreset.${id}`, { defaultValue: id });
}

export function backgroundPresetLabel(t: TFunction, id: string): string {
  return t(`workflow.adVideo.bgPreset.${id}`, { defaultValue: id });
}

async function fetchAdVideoTemplates(): Promise<AdVideoTemplatesCatalog> {
  return AdVideoTemplatesCatalogSchema.parse(await unwrap(listTemplates(authHeaders())));
}

export function useAdVideoTemplatesQuery() {
  return useQuery({
    queryKey: ['ad-video-templates'],
    queryFn: fetchAdVideoTemplates,
    staleTime: 5 * 60 * 1000,
  });
}
