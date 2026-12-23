import { formatClock } from '../workflow/dubSegments';

const VIETNAM_TIME = new Intl.DateTimeFormat('en-GB', {
  timeZone: 'Asia/Ho_Chi_Minh',
  hour: '2-digit',
  minute: '2-digit',
  hourCycle: 'h23',
  day: '2-digit',
  month: '2-digit',
  year: 'numeric',
});

/** `19:42, 23/12/2026`, in Vietnam time wherever the visitor is. */
export function formatExportedAt(instant: string): string {
  const parts = VIETNAM_TIME.formatToParts(new Date(instant));
  const get = (type: Intl.DateTimeFormatPartTypes) =>
    parts.find((part) => part.type === type)?.value ?? '';
  return `${get('hour')}:${get('minute')}, ${get('day')}/${get('month')}/${get('year')}`;
}

/** `m:ss`, the way a video player shows a length. */
export function formatDuration(ms: number): string {
  return formatClock(Math.floor(ms / 1000) * 1000).split('.')[0] ?? '';
}

/**
 * Every word of the public page. It is Vietnamese whatever language the visitor's app is in, since
 * it goes with a Vietnamese video, so it stays out of the locale files.
 */
export const COPY = {
  title: 'Hộ chiếu video',
  exported: (at: string) => `Xuất lúc ${at}`,

  loading: 'Đang mở hộ chiếu…',
  notFound: 'Không tìm thấy hộ chiếu.',
  notFoundNext: 'Kiểm tra lại link hoặc quét lại QR.',
  off: 'Hộ chiếu này hiện không mở.',
  offNext: 'Hãy hỏi người gửi link cho bạn.',
  failed: 'Chưa mở được hộ chiếu.',
  failedNext: 'Thử lại sau ít phút.',
  retry: 'Thử lại',

  countsTitle: 'Ai quyết định lời lồng tiếng',
  drafted: 'AI viết bản nháp cho tất cả các câu.',
  approvedByUser: 'Người dùng đã bấm duyệt.',
  total: 'câu thoại',
  kept: 'câu giữ nguyên bản AI',
  edited: 'câu người sửa',
  allKept: (total: number) =>
    `${total} câu đều giữ nguyên bản AI. Người dùng đã bấm duyệt và không sửa câu nào.`,
  noneEdited: 'Người dùng đã bấm duyệt và không sửa câu nào.',
  shortened: (count: number) => `${count} câu AI rút gọn sau khi duyệt.`,
  shortenedUnknown:
    'Lượt làm video này không ghi lại việc AI có rút gọn câu nào sau khi duyệt hay không.',

  voice: 'Giọng đọc',
  voices: { female: 'Nữ (giọng AI)', male: 'Nam (giọng AI)' },
  duration: 'Thời lượng',

  linesTitle: 'Lời thoại từng câu',
  linesHidden: 'Chủ video không công khai lời thoại.',
  showAll: (count: number) => `Xem tất cả ${count} câu`,
  showRest: (count: number) => `Xem ${count} câu giữ nguyên bản AI`,
  line: (position: number) => `Câu ${position}`,
  zh: 'Tiếng Trung',
  draft: 'AI viết',
  approved: 'Bản đã duyệt',
  voiced: 'Câu được đọc trong video',
  empty: 'Để trống, không được đọc trong video.',
  classes: {
    kept: 'Giữ nguyên bản AI',
    edited: 'Người sửa',
    shortened: 'AI rút gọn sau khi duyệt',
  },

  fileTitle: 'Bạn có file video? So với file gốc.',
  filePrivate: 'File ở lại trên máy bạn, không tải lên.',
  fileIphone: 'iPhone: nên chọn từ ứng dụng Tệp, vì chọn từ Ảnh có thể làm video bị nén.',
  pick: 'Chọn file video',
  checking: 'Đang so file…',
  match: 'Trùng khớp với file gốc.',
  matchNext: (at: string) => `File này giống hệt file FlowCortex đã xuất lúc ${at}.`,
  noMatch: 'Không trùng với file gốc.',
  noMatchNext: (compare: string) =>
    'Điều này thường gặp khi video đã qua Facebook, TikTok, Zalo hoặc được lưu lại, vì ứng dụng nén video. ' +
    'Kết quả này không có nghĩa video là giả, và cũng không cho biết file khác ở điểm nào. ' +
    `Muốn chắc hơn, hãy so ${compare} hoặc xin chủ video file gốc.`,
  notVideo: 'Đây không phải file video.',
  notVideoNext: 'Hãy chọn file .mp4.',
  notChecked: 'Chưa kiểm tra được file này trên thiết bị của bạn.',
  notCheckedNext: {
    insecure: 'Trang cần kết nối HTTPS.',
    'too-large': 'Trang này chỉ kiểm tra được file tối đa 200 MB.',
    unreadable: 'Trình duyệt không đọc được file. Hãy chọn lại hoặc thử trên máy tính.',
  },
  insecurePage: 'Chưa so được file trên trang này. Trang cần kết nối HTTPS.',

  limitsTitle: 'Trang này nói lên điều gì',
  limitsScope:
    'Trang này cho biết video được làm thế nào trong FlowCortex. Trang không xác nhận nội dung video là đúng sự thật.',
} as const;

/** What a visitor can still compare by eye, with the lines public or hidden. */
export function comparable(linesPublic: boolean) {
  return linesPublic
    ? { file: 'lời thoại', qr: 'thời lượng và lời thoại' }
    : { file: 'thời lượng', qr: 'thời lượng' };
}

export function qrLimit(linesPublic: boolean): string {
  return `QR có thể bị gắn nhầm vào video khác, hãy so ${comparable(linesPublic).qr}.`;
}
