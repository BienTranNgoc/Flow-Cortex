import { cleanup, render, screen } from '@testing-library/react';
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
    Element.prototype.scrollIntoView = vi.fn();
  });

  afterEach(() => {
    cleanup();
  });

  it('renders continuous PDF pages and supports zoom, fit-width, and page controls', async () => {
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

    const { container } = render(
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
    expect(screen.getByText('115%')).toBeInTheDocument();

    const fitBtn = screen.getByRole('button', { name: 'Vừa khung' });
    expect(fitBtn).toHaveAttribute('aria-pressed', 'false');
    await user.click(fitBtn);
    expect(screen.getByText('100%')).toBeInTheDocument();
    expect(fitBtn).toHaveAttribute('aria-pressed', 'true');

    await user.click(screen.getByRole('button', { name: 'Trang sau' }));
    expect(screen.getByText('2 / 2')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Đổi PDF' }));
    expect(onChangePdf).toHaveBeenCalledTimes(1);

    await user.click(screen.getByRole('button', { name: 'Xóa file PDF' }));
    expect(onRemovePdf).toHaveBeenCalledTimes(1);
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
