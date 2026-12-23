import { setToken } from '@flow-cortex/api-client';
import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createHash, webcrypto } from 'node:crypto';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
import { MAX_HASH_BYTES } from './checkFile';
import { PassportPage } from './PassportPage';

const CONTENT = 'the original export';
const PATH = 'GET /api/v1/passports/abc';
const DENIAL = 'Kết quả này không có nghĩa video là giả';
const FORBIDDEN = ['giả', 'bị can thiệp', 'đã xác thực', '100% thật', 'an toàn', 'bị thay đổi'];

type LineClass = 'kept' | 'edited' | 'shortened';

function line(index: number, lineClass: LineClass, overrides: object = {}) {
  return {
    index,
    startMs: index * 1000,
    endMs: index * 1000 + 900,
    zh: `中文${index}`,
    draft: `nháp ${index}`,
    approved: lineClass === 'edited' ? `duyệt ${index}` : `nháp ${index}`,
    voiced: null,
    class: lineClass,
    ...overrides,
  };
}

const LINES = [line(1, 'kept'), line(2, 'edited'), line(3, 'kept')];

function passport(overrides: object = {}) {
  return {
    total: 3,
    kept: 2,
    edited: 1,
    shortened: 0,
    voice: 'female',
    durationMs: 24338,
    exportedAt: '2026-12-23T12:42:00Z',
    file: { sha256: createHash('sha256').update(CONTENT).digest('hex'), bytes: CONTENT.length },
    linesPublic: true,
    lines: LINES,
    ...overrides,
  };
}

function open(handler: Handler) {
  const calls = stubApi({ [PATH]: handler });
  renderRoute('/p/:code', '/p/abc', <PassportPage />);
  return calls;
}

async function openPassport(overrides: object = {}) {
  const calls = open({ status: 200, body: passport(overrides) });
  await screen.findByRole('heading', { name: 'Hộ chiếu video' });
  return calls;
}

function pageText(): string {
  return screen.getByRole('main').textContent ?? '';
}

/** jsdom's File has no `arrayBuffer()`. */
function fileOf(content: string, name = 'ban-cuoi.mp4', type = 'video/mp4'): File {
  return Object.assign(new File([content], name, { type }), {
    arrayBuffer: async () => new TextEncoder().encode(content).buffer,
  });
}

describe('PassportPage', () => {
  beforeEach(() => {
    vi.stubGlobal('isSecureContext', true);
    vi.stubGlobal('crypto', webcrypto);
  });
  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('shows the counts, voice, length and export time in Vietnamese, without a token', async () => {
    setToken('member-token', true);
    await openPassport();

    const counts = within(screen.getByRole('region', { name: 'Ai quyết định lời lồng tiếng' }))
      .getAllByRole('listitem')
      .map((item) => item.textContent);
    expect(counts).toEqual(['3 câu thoại', '2 câu giữ nguyên bản AI', '1 câu người sửa']);
    expect(screen.getByRole('main')).toHaveAttribute('lang', 'vi');
    expect(pageText()).toContain('Nữ (giọng AI)');
    expect(pageText()).toContain('0:24');
    expect(pageText()).toContain('Xuất lúc 19:42, 23/12/2026');
    expect(screen.getByText('0 câu AI rút gọn sau khi duyệt.')).toBeInTheDocument();
    expect(
      screen.getByText('AI viết bản nháp cho tất cả các câu. Người dùng đã bấm duyệt.'),
    ).toBeInTheDocument();

    const init = vi.mocked(fetch).mock.calls[0]?.[1];
    expect(new Headers(init?.headers).has('Authorization')).toBe(false);
    expect(init?.credentials).toBe('omit');
  });

  it('opens the edited lines first and folds the kept ones away', async () => {
    await openPassport();

    const headings = screen.getAllByRole('heading', { level: 3 });
    expect(headings.map((heading) => heading.textContent?.slice(0, 5))).toEqual([
      'Câu 2',
      'Câu 1',
      'Câu 3',
    ]);
    const edited = headings[0]!.closest('li')!;
    expect(edited).toBeVisible();
    expect(edited).toHaveTextContent('Người sửa');
    expect(edited).toHaveTextContent('AI viếtnháp 2');
    expect(edited).toHaveTextContent('Bản đã duyệtduyệt 2');
    expect(within(edited).getByText('中文2')).toHaveAttribute('lang', 'zh-Hans');

    const fold = screen.getByText('Xem 2 câu giữ nguyên bản AI').closest('details')!;
    expect(fold).not.toHaveAttribute('open');
    expect(within(fold).getAllByText('Giữ nguyên bản AI')).toHaveLength(2);
  });

  it('says every line kept the draft when nobody edited, with no empty list', async () => {
    await openPassport({
      kept: 3,
      edited: 0,
      lines: LINES.map((_, index) => line(index + 1, 'kept')),
    });

    expect(
      screen.getByText(
        '3 câu đều giữ nguyên bản AI. Người dùng đã bấm duyệt và không sửa câu nào.',
      ),
    ).toBeInTheDocument();
    expect(pageText().split('Người dùng đã bấm duyệt')).toHaveLength(2);
    expect(screen.getByText('Xem tất cả 3 câu')).toBeInTheDocument();
    for (const list of screen.getByRole('main').querySelectorAll('ol, ul')) {
      expect(list.children.length).toBeGreaterThan(0);
    }
  });

  it('says the lines are not public, and suggests comparing only the length', async () => {
    await openPassport({ linesPublic: false, lines: undefined });

    expect(screen.getByText('Chủ video không công khai lời thoại.')).toBeInTheDocument();
    expect(screen.queryByRole('heading', { level: 3 })).not.toBeInTheDocument();
    expect(
      screen.getByText('QR có thể bị gắn nhầm vào video khác, hãy so thời lượng.'),
    ).toBeInTheDocument();
  });

  it('shows what was voiced beside a line the AI shortened, and never calls it kept', async () => {
    await openPassport({
      kept: 2,
      edited: 0,
      shortened: 1,
      lines: [line(1, 'kept'), line(2, 'shortened', { voiced: 'ngắn 2' }), line(3, 'kept')],
    });

    expect(screen.getByText('1 câu AI rút gọn sau khi duyệt.')).toBeInTheDocument();
    expect(screen.getByText('Người dùng đã bấm duyệt và không sửa câu nào.')).toBeInTheDocument();
    expect(pageText()).not.toContain('đều giữ nguyên');
    const shortened = screen.getAllByRole('heading', { level: 3 })[0]!.closest('li')!;
    expect(shortened).toBeVisible();
    expect(shortened).toHaveTextContent('AI rút gọn sau khi duyệt');
    expect(shortened).toHaveTextContent('Câu được đọc trong videongắn 2');
  });

  it('says shortening was not recorded, without a count', async () => {
    await openPassport({ shortened: null });

    expect(screen.getByText(/không ghi lại việc AI có rút gọn/)).toBeInTheDocument();
    expect(pageText()).not.toMatch(/\d+ câu AI rút gọn/);
  });

  it('claims no more than "not edited" when shortening was not recorded', async () => {
    await openPassport({
      kept: 3,
      edited: 0,
      shortened: null,
      lines: LINES.map((_, index) => line(index + 1, 'kept')),
    });

    expect(screen.getByText('Người dùng đã bấm duyệt và không sửa câu nào.')).toBeInTheDocument();
    expect(pageText()).not.toContain('đều giữ nguyên');
    expect(screen.getByText(/không ghi lại việc AI có rút gọn/)).toBeInTheDocument();
  });

  it('lists an edited line before a shortened one that comes earlier in the video', async () => {
    await openPassport({
      kept: 1,
      edited: 1,
      shortened: 1,
      lines: [line(1, 'shortened', { voiced: 'ngắn 1' }), line(2, 'edited'), line(3, 'kept')],
    });

    const headings = screen.getAllByRole('heading', { level: 3 });
    expect(headings.map((heading) => heading.textContent?.slice(0, 5))).toEqual([
      'Câu 2',
      'Câu 1',
      'Câu 3',
    ]);
  });

  it('shows an emptied line as not voiced', async () => {
    await openPassport({ lines: [line(1, 'kept'), line(2, 'edited', { approved: ' ' })] });

    expect(screen.getByText('Để trống, không được đọc trong video.')).toBeVisible();
  });

  it.each([
    [404, 'Không tìm thấy hộ chiếu.'],
    [410, 'Hộ chiếu này hiện không mở.'],
  ])('answers a %i with "%s" and nothing about the video', async (status, headline) => {
    open({ status, body: { status } });

    expect(await screen.findByRole('heading', { name: headline })).toBeInTheDocument();
    expect(screen.queryByRole('button')).not.toBeInTheDocument();
    expect(pageText()).not.toContain('câu');
  });

  it.each<[string, Handler]>([
    ['the server fails', { status: 500, body: { status: 500 } }],
    ['the answer has another shape', { status: 200, body: { total: 'many' } }],
    [
      'there is no network',
      () => {
        throw new TypeError('Failed to fetch');
      },
    ],
  ])('offers another try when %s', async (_, failure) => {
    const user = userEvent.setup();
    let failed = false;
    const answer: Handler = () => {
      if (failed) return { status: 200, body: passport() };
      failed = true;
      return typeof failure === 'function' ? failure() : failure;
    };
    open(answer);

    expect(await screen.findByRole('heading', { name: 'Chưa mở được hộ chiếu.' })).toBeVisible();
    await user.click(screen.getByRole('button', { name: 'Thử lại' }));
    const heading = await screen.findByRole('heading', { name: 'Hộ chiếu video' });
    await waitFor(() => expect(heading).toHaveFocus());
  });

  it('moves focus to the heading when another try fails too', async () => {
    const user = userEvent.setup();
    const calls = open({ status: 500, body: { status: 500 } });

    await user.click(await screen.findByRole('button', { name: 'Thử lại' }));

    await waitFor(() =>
      expect(screen.getByRole('heading', { name: 'Chưa mở được hộ chiếu.' })).toHaveFocus(),
    );
    expect(calls).toHaveLength(2);
  });

  it('states its limits', async () => {
    await openPassport();

    expect(pageText()).toContain('Trang không xác nhận nội dung video là đúng sự thật.');
    expect(pageText()).toContain(
      'QR có thể bị gắn nhầm vào video khác, hãy so thời lượng và lời thoại.',
    );
  });

  it('says in a live region that the renamed original matches, and sends nothing', async () => {
    const user = userEvent.setup();
    const calls = await openPassport();
    const status = screen.getByRole('status');

    await user.upload(screen.getByLabelText('Chọn file video'), fileOf(CONTENT));

    await waitFor(() => expect(status).toHaveTextContent('Trùng khớp với file gốc.'));
    expect(status).toHaveTextContent('đã xuất lúc 19:42, 23/12/2026');
    expect(status.querySelector('svg')).toBeInTheDocument();
    expect(calls).toHaveLength(1);
  });

  it('explains another file calmly, with no accusing word on the page', async () => {
    const user = userEvent.setup();
    await openPassport();

    await user.upload(screen.getByLabelText('Chọn file video'), fileOf('re-encoded'));

    const status = screen.getByRole('status');
    await waitFor(() => expect(status).toHaveTextContent('Không trùng với file gốc.'));
    expect(status).toHaveTextContent('ứng dụng nén video');
    expect(status).toHaveTextContent(DENIAL);
    expect(within(status).queryByRole('alert')).not.toBeInTheDocument();
    const text = pageText().replace(DENIAL, '').toLowerCase();
    for (const word of FORBIDDEN) {
      expect(text).not.toContain(word);
    }
  });

  it('lets the original be chosen without an extension, and matches it', async () => {
    const user = userEvent.setup();
    await openPassport();
    const input = screen.getByLabelText('Chọn file video');

    expect(input).not.toHaveAttribute('accept');
    await user.upload(input, fileOf(CONTENT, 'ban-cuoi', 'application/octet-stream'));

    await waitFor(() =>
      expect(screen.getByRole('status')).toHaveTextContent('Trùng khớp với file gốc.'),
    );
  });

  it('names the 200 MB limit for a larger file, without a verdict', async () => {
    const user = userEvent.setup();
    const bytes = MAX_HASH_BYTES + 1;
    await openPassport({ file: { sha256: 'a'.repeat(64), bytes } });
    const large = Object.defineProperty(fileOf('x'), 'size', { value: bytes });

    await user.upload(screen.getByLabelText('Chọn file video'), large);

    const status = screen.getByRole('status');
    await waitFor(() => expect(status).toHaveTextContent('Chưa kiểm tra được file này'));
    expect(status).toHaveTextContent('Trang này chỉ kiểm tra được file tối đa 200 MB.');
    expect(status).not.toHaveTextContent('máy tính');
  });

  it('asks for a video when a picture is chosen', async () => {
    const user = userEvent.setup();
    await openPassport();

    await user.upload(
      screen.getByLabelText('Chọn file video'),
      fileOf('x', 'IMG_2031.jpg', 'image/jpeg'),
    );

    await waitFor(() =>
      expect(screen.getByRole('status')).toHaveTextContent('Đây không phải file video.'),
    );
  });

  it('offers no file choice on an insecure page and says why', async () => {
    vi.stubGlobal('isSecureContext', false);
    await openPassport();

    expect(screen.queryByLabelText('Chọn file video')).not.toBeInTheDocument();
    expect(screen.getByText(/Trang cần kết nối HTTPS/)).toBeInTheDocument();
  });
});
