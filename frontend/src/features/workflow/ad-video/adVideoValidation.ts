import type { AdVideoTemplateId } from './adVideoPresets';
import { firstImageProblem, type ImageProblem } from './adVideoUpload';
import type { AssetMode } from './AssetPickerField';
import { FILM_SCENES, filmSceneProblem, type FilmSceneProblem } from './filmScenes';
import { TEXT_FIELDS, type TextFieldName } from './useProductDraftImages';

export interface AdVideoFieldErrors {
  productName?: string;
  description?: string;
  mcUpload?: string;
  /** One entry per film scene, null where the text can be sent. */
  sceneTexts?: (FilmSceneProblem | null)[];
}

export interface AdVideoValidationInput {
  text: Record<TextFieldName, string>;
  files: File[];
  templateId: AdVideoTemplateId;
  mcMode: AssetMode;
  mcFile: File | null;
  sceneTexts?: readonly string[];
}

export interface AdVideoValidationResult {
  valid: boolean;
  fieldErrors: AdVideoFieldErrors;
  imageProblem: ImageProblem | null;
  missingFieldLabelKeys: string[];
  firstErrorId: string | null;
}

/** Validates every required Ad-Video field at once so the member sees all missing items together. */
export function validateAdVideoForm(input: AdVideoValidationInput): AdVideoValidationResult {
  const fieldErrors: AdVideoFieldErrors = {};
  const missingFieldLabelKeys: string[] = [];
  let firstErrorId: string | null = null;

  for (const field of TEXT_FIELDS) {
    if (field.required && input.text[field.name].trim() === '') {
      fieldErrors[field.name] = field.labelKey;
      missingFieldLabelKeys.push(field.labelKey);
      firstErrorId ??= field.id;
    }
  }

  const imageProblem = firstImageProblem(input.files);
  if (imageProblem) {
    missingFieldLabelKeys.push('workflow.adVideo.field.productImage');
    firstErrorId ??= 'product-images-trigger';
  }

  if (input.templateId === 'mc-v1' && input.mcMode === 'upload' && !input.mcFile) {
    fieldErrors.mcUpload = 'workflow.adVideo.mcUploadRequired';
    missingFieldLabelKeys.push('workflow.adVideo.field.mcImage');
    firstErrorId ??= 'pv-mc-upload-trigger';
  }

  if (input.templateId === 'film-v1') {
    const problems = FILM_SCENES.map((_, index) => filmSceneProblem(input.sceneTexts?.[index]));
    FILM_SCENES.forEach((scene, index) => {
      if (!problems[index]) return;
      fieldErrors.sceneTexts = problems;
      missingFieldLabelKeys.push(scene.labelKey);
      firstErrorId ??= scene.id;
    });
  }

  const valid =
    Object.keys(fieldErrors).length === 0 && imageProblem === null;

  return {
    valid,
    fieldErrors,
    imageProblem,
    missingFieldLabelKeys,
    firstErrorId,
  };
}
