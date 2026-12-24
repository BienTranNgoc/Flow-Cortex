import { describe, expect, it } from 'vitest';
import { validateAdVideoForm } from './adVideoValidation';

function makeImage(name = 'shoe.jpg'): File {
  return new File(['img'], name, { type: 'image/jpeg' });
}

describe('validateAdVideoForm', () => {
  it('reports all missing required fields at once and focuses the first one', () => {
    const result = validateAdVideoForm({
      text: { productName: '   ', description: '' },
      files: [],
      templateId: 'mc-v1',
      mcMode: 'upload',
      mcFile: null,
    });

    expect(result.valid).toBe(false);
    expect(result.fieldErrors).toEqual({
      productName: 'workflow.adVideo.field.productName',
      description: 'workflow.adVideo.field.description',
      mcUpload: 'workflow.adVideo.mcUploadRequired',
    });
    expect(result.imageProblem).toEqual({ messageKey: 'workflow.validation.noImage' });
    expect(result.missingFieldLabelKeys).toEqual([
      'workflow.adVideo.field.productName',
      'workflow.adVideo.field.description',
      'workflow.adVideo.field.productImage',
      'workflow.adVideo.field.mcImage',
    ]);
    expect(result.firstErrorId).toBe('product-name');
  });

  it('names each film scene that is blank or too short and focuses the first of them', () => {
    const film = {
      text: { productName: 'Nước hoa', description: 'Quà tặng cho nàng' },
      files: [makeImage()],
      templateId: 'film-v1' as const,
      mcMode: 'preset' as const,
      mcFile: null,
    };

    const refused = validateAdVideoForm({
      ...film,
      sceneTexts: ['Chai đứng trên bàn gỗ', '   ', '  quá ngắn  '],
    });
    expect(refused.valid).toBe(false);
    expect(refused.fieldErrors).toEqual({ sceneTexts: [null, 'missing', 'short'] });
    expect(refused.missingFieldLabelKeys).toEqual([
      'workflow.adVideo.film.scene2',
      'workflow.adVideo.film.scene3',
    ]);
    expect(refused.firstErrorId).toBe('pv-scene-2');

    const accepted = validateAdVideoForm({
      ...film,
      sceneTexts: ['Chai đứng trên bàn gỗ', 'Nắng lướt qua chai', '0123456789'],
    });
    expect(accepted.valid).toBe(true);
    expect(accepted.fieldErrors).toEqual({});
  });

  it('passes when all required showroom fields and images are provided', () => {
    const result = validateAdVideoForm({
      text: { productName: 'Mũ bảo hiểm', description: 'Chống va đập tốt' },
      files: [makeImage()],
      templateId: 'showroom-v1',
      mcMode: 'preset',
      mcFile: null,
    });

    expect(result.valid).toBe(true);
    expect(result.fieldErrors).toEqual({});
    expect(result.imageProblem).toBeNull();
    expect(result.firstErrorId).toBeNull();
  });
});
