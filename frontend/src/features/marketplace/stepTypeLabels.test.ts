import i18n from '../../lib/i18n';
import { LABELLED_STEP_TYPES, stepTypeLabelKey } from './stepTypeLabels';

const DUB_STEPS: readonly [string, string, string][] = [
  ['transcribe', 'Transcribe speech', 'Chép lời thoại'],
  ['compose_sales_dub', 'Compose sales dub', 'Ghép video lồng tiếng bán hàng'],
];

const VIDEO_OPS: readonly [string, string, string][] = [
  ['inspect', 'Inspect video', 'Kiểm tra video'],
  ['contact_sheet', 'Contact sheet', 'Bảng ảnh xem trước'],
  ['detect_shots', 'Detect shots', 'Tách cảnh'],
  ['still', 'Image to clip', 'Ảnh thành clip'],
  ['flip', 'Flip video', 'Lật video'],
  ['reframe', 'Reframe video', 'Đổi khung hình'],
  ['derive', 'Edit clip', 'Chỉnh clip'],
  ['grade_match', 'Match colour', 'Đồng bộ màu'],
  ['concat_video', 'Join clips', 'Ghép clip'],
  ['caption_burn', 'Burn captions', 'Chèn phụ đề'],
  ['clean_overlay', 'Remove overlay', 'Xoá chữ chèn'],
];

describe('stepTypeLabels', () => {
  it.each([...VIDEO_OPS, ...DUB_STEPS])('names %s in the marketplace step list', (type, en, vi) => {
    expect(LABELLED_STEP_TYPES).toContain(type);
    const key = stepTypeLabelKey(type);
    expect(key).toBe(`workflow.marketplace.stepTypes.${type}`);
    expect(i18n.getFixedT('en')(key!)).toBe(en);
    expect(i18n.getFixedT('vi')(key!)).toBe(vi);
  });

  it('leaves an unknown type without a label key', () => {
    expect(stepTypeLabelKey('future_op')).toBeNull();
  });
});
