import type { TFunction } from 'i18next';
import type { CvAtsCheck } from './cvCheckTypes';
import { CvCheckError } from './useCvCheck';

export type ActiveTab = 'evaluation' | 'bullets' | 'interview' | 'jobs';

export const DEFAULT_RUBRIC_NAME = 'Google XYZ · Harvard OCS · SHRM ATS';

export function formatSyncDate(iso: string, lang: 'en' | 'vi'): string {
  const locale = lang === 'en' ? 'en-US' : 'vi-VN';
  return new Date(iso).toLocaleDateString(locale);
}

export function formatFileSize(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}

export function formatAtsCheckDetail(check: CvAtsCheck, t: TFunction): string {
  if (!check.code) return check.detail;
  return t(`cvCheck.atsChecks.${check.code}`, {
    ...(check.params ?? {}),
    defaultValue: check.detail,
  });
}

const SPECIFIC_ERROR_COPY: Readonly<Record<string, { key: string; fallback: string }>> = {
  'cv-file-too-large': {
    key: 'cvCheck.error.fileTooLarge',
    fallback: 'File PDF vượt quá dung lượng tối đa 8MB. Vui lòng nén nhỏ file hoặc chọn file khác.',
  },
  'cv-too-long': {
    key: 'cvCheck.error.cvTooLong',
    fallback: 'Nội dung CV vượt quá 20.000 ký tự. Vui lòng rút gọn rồi thử lại.',
  },
  'jd-too-long': {
    key: 'cvCheck.error.jdTooLong',
    fallback: 'Mô tả công việc vượt quá 10.000 ký tự. Vui lòng rút gọn rồi thử lại.',
  },
  'cv-check-rate-limited': {
    key: 'cvCheck.error.rateLimited',
    fallback: 'Bạn thao tác quá nhanh. Vui lòng đợi khoảng một phút rồi thử lại.',
  },
  'cv-check-quota': {
    key: 'cvCheck.error.quota',
    fallback: 'Bạn đã dùng hết lượt hôm nay. Hạn mức được làm mới vào 00:00 (giờ Việt Nam).',
  },
  'insufficient-credits': {
    key: 'cvCheck.error.insufficientCredits',
    fallback: 'Số dư điểm không đủ để thực hiện. Vui lòng nạp thêm điểm rồi thử lại.',
  },
  'cv-check-disabled': {
    key: 'cvCheck.error.disabled',
    fallback: 'Tính năng kiểm tra CV đang tạm tắt. Vui lòng quay lại sau.',
  },
  'cv-check-busy': {
    key: 'cvCheck.error.busy',
    fallback: 'Hệ thống phân tích đang quá tải. Vui lòng thử lại sau ít phút.',
  },
  'cv-check-unavailable': {
    key: 'cvCheck.error.unavailable',
    fallback:
      'Dịch vụ AI phân tích CV tạm thời không khả dụng. Vui lòng thử lại sau ít phút.',
  },
};

export function specificErrorMessage(error: unknown, t: TFunction): string | undefined {
  const code = error instanceof CvCheckError ? error.code : undefined;
  const copy = code ? SPECIFIC_ERROR_COPY[code] : undefined;
  return copy ? t(copy.key, copy.fallback) : undefined;
}

/** Copy for a failed recorded run; its stored message is a bare code or an exception text. */
export function recordedErrorMessage(errorCode: string | undefined, t: TFunction): string {
  const copy =
    errorCode === 'unavailable' || errorCode === 'busy'
      ? SPECIFIC_ERROR_COPY[`cv-check-${errorCode}`]
      : undefined;
  return copy
    ? t(copy.key, copy.fallback)
    : t(
        'cvCheck.error.general',
        'Đã xảy ra lỗi khi phân tích CV. Vui lòng kiểm tra lại file PDF hoặc thử lại sau ít phút.',
      );
}
