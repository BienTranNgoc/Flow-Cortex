import { act, cleanup, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import type { TFunction } from 'i18next';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { CvPdfPreview } from './CvPdfPreview';

const mockGetDocument = vi.fn();

vi.mock('pdfjs-dist', () => ({
  GlobalWorkerOptions: { workerSrc: '' },
  getDocument: (...args: unknown[]) => mockGetDocument(...args),
}));

vi.mock('pdfjs-dist/build/pdf.worker.min.mjs?worker', () => ({
  default: class MockWorker {
    terminate = vi.fn();
  },
}));

const t = ((key: string, opts?: string | { count?: number; defaultValue?: string }) => {
  if (typeof opts === 'string') return opts;
  if (opts && typeof opts === 'object' && opts.defaultValue) {
    return opts.defaultValue.replace('{{count}}', String(opts.count ?? ''));
  }
  return key;
}) as unknown as TFunction;

function makeMockPage() {
  return {
    getViewport: ({ scale }: { scale: number }) => ({
      width: 595 * scale,
      height: 842 * scale,
    }),
    render: () => ({
      promise: Promise.resolve(),
      cancel: vi.fn(),
    }),
  };
}

describe('CvPdfPreview', () => {
  beforeEach(() => {
    mockGetDocument.mockReset();
  });

  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  it('renders continuous PDF pages and supports zoom, fit-page, and page controls', async () => {
    mockGetDocument.mockReturnValue({
      promise: Promise.resolve({
        numPages: 2,
        getPage: vi.fn().mockResolvedValue(makeMockPage()),
      }),
      destroy: vi.fn().mockResolvedValue(undefined),
    });

    const user = userEvent.setup();
    const onChangePdf = vi.fn();
    const onRemovePdf = vi.fn();
    const file = new File(['%PDF-1.4 sample'], 'Pham-Le-Anh-Khoa.pdf', {
      type: 'application/pdf',
    });

    const { container, rerender } = render(
      <CvPdfPreview
        file={file}
        pdfUrl="blob:cv-preview"
        onChangePdf={onChangePdf}
        onRemovePdf={onRemovePdf}
        t={t}
      />,
    );

    expect(await screen.findByText('1 / 2')).toBeInTheDocument();
    expect(screen.getByText('Pham-Le-Anh-Khoa.pdf')).toBeInTheDocument();
    expect(container.querySelectorAll('canvas')).toHaveLength(2);

    const zoomIn = screen.getByRole('button', { name: 'Phóng to' });
    await user.click(zoomIn);
    expect(screen.getByText('120%')).toBeInTheDocument();

    const fitBtn = screen.getByRole('button', { name: 'Vừa trang' });
    expect(fitBtn).toHaveAttribute('aria-pressed', 'false');
    await user.click(fitBtn);
    expect(screen.getByText('100%')).toBeInTheDocument();
    expect(fitBtn).toHaveAttribute('aria-pressed', 'true');

    const viewport = screen.getByRole('region', { name: 'Xem trước CV PDF' });
    const secondSheet = container.querySelector('[data-page-number="2"]')!;
    vi.spyOn(secondSheet, 'getBoundingClientRect').mockReturnValue(new DOMRect(0, 500));
    await user.click(screen.getByRole('button', { name: 'Trang sau' }));
    expect(screen.getByText('2 / 2')).toBeInTheDocument();
    expect(viewport.scrollTop).toBe(500);

    await user.click(screen.getByRole('button', { name: 'Đổi PDF' }));
    expect(onChangePdf).toHaveBeenCalledTimes(1);

    await user.click(screen.getByRole('button', { name: 'Xóa file PDF' }));
    expect(onRemovePdf).toHaveBeenCalledTimes(1);

    await user.click(zoomIn);
    rerender(
      <CvPdfPreview
        file={new File(['%PDF-1.4 replacement'], 'replacement.pdf', { type: 'application/pdf' })}
        pdfUrl="blob:replacement"
        onChangePdf={onChangePdf}
        onRemovePdf={onRemovePdf}
        t={t}
      />,
    );
    expect(await screen.findByText('1 / 2')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Vừa trang' })).toHaveAttribute(
      'aria-pressed',
      'true',
    );
    expect(viewport.scrollTop).toBe(0);
  });

  it('fits the full page to the measured content area after resize', async () => {
    mockGetDocument.mockReturnValue({
      promise: Promise.resolve({ numPages: 1, getPage: vi.fn().mockResolvedValue(makeMockPage()) }),
      destroy: vi.fn().mockResolvedValue(undefined),
    });
    let resize!: () => void;
    vi.stubGlobal(
      'ResizeObserver',
      class {
        constructor(callback: () => void) {
          resize = callback;
        }
        observe() {}
        disconnect() {}
      },
    );

    const { container } = render(
      <CvPdfPreview
        file={new File(['%PDF-1.4 sample'], 'sample.pdf', { type: 'application/pdf' })}
        pdfUrl="blob:resize"
        onChangePdf={vi.fn()}
        onRemovePdf={vi.fn()}
        t={t}
      />,
    );

    await screen.findByRole('button', { name: 'Vừa trang' });
    const viewport = screen.getByRole('region', { name: 'Xem trước CV PDF' });
    const canvas = container.querySelector('canvas');
    viewport.style.padding = '10px';
    const width = vi.spyOn(viewport, 'clientWidth', 'get').mockReturnValue(520);
    const height = vi.spyOn(viewport, 'clientHeight', 'get').mockReturnValue(320);
    act(resize);
    expect(canvas).toHaveStyle({ width: '211px', height: '300px' });

    width.mockReturnValue(220);
    height.mockReturnValue(520);
    act(resize);
    expect(canvas).toHaveStyle({ width: '200px', height: '283px' });
  });

  it('renders only the first 8 pages of a longer document and says so', async () => {
    const getPage = vi.fn().mockResolvedValue(makeMockPage());
    mockGetDocument.mockReturnValue({
      promise: Promise.resolve({ numPages: 12, getPage }),
      destroy: vi.fn().mockResolvedValue(undefined),
    });

    const { container } = render(
      <CvPdfPreview
        file={new File(['%PDF-1.4 long'], 'long.pdf', { type: 'application/pdf' })}
        pdfUrl="blob:long"
        t={t}
      />,
    );

    expect(await screen.findByText('1 / 8')).toBeInTheDocument();
    expect(container.querySelectorAll('[data-page-number]')).toHaveLength(8);
    expect(getPage).toHaveBeenCalledTimes(8);
    expect(screen.getByText(/· 12 trang$/)).toBeInTheDocument();
    expect(screen.getByText('Chỉ hiển thị 8 trang đầu.')).toBeInTheDocument();
  });

  it('shows fallback error with new-tab link when PDF cannot be parsed', async () => {
    mockGetDocument.mockReturnValue({
      promise: Promise.reject(new Error('Invalid PDF')),
      destroy: vi.fn().mockResolvedValue(undefined),
    });

    const file = new File(['corrupt'], 'broken.pdf', { type: 'application/pdf' });
    render(
      <CvPdfPreview
        file={file}
        pdfUrl="blob:broken"
        onChangePdf={vi.fn()}
        onRemovePdf={vi.fn()}
        t={t}
      />,
    );

    expect(
      await screen.findByText('Không thể hiển thị bản xem trước PDF này.'),
    ).toBeInTheDocument();
    expect(screen.getAllByRole('link', { name: 'Mở trong tab mới' }).length).toBeGreaterThan(0);
  });
});
