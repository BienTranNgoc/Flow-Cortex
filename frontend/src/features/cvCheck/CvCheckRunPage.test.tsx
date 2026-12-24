import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import type { TFunction } from 'i18next';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import i18n from '../../lib/i18n';
import {
  formatAtsCheckDetail,
  formatFileSize,
  formatSyncDate,
  specificErrorMessage,
} from './cvCheckFormat';
import { CvCheckRunPage } from './CvCheckRunPage';
import {
  clearCvCheckSession,
  getCvCheckSession,
  saveCvCheckSession,
} from './cvCheckSession';
import { CvCheckError } from './useCvCheck';

vi.mock('./CvRunCanvasSection', () => ({
  CvRunCanvasSection: () => <div data-testid="cv-run-canvas" />,
}));

vi.mock('pdfjs-dist', () => ({
  GlobalWorkerOptions: { workerSrc: '' },
  getDocument: () => ({
    promise: Promise.resolve({
      numPages: 1,
      getPage: async () => ({
        getViewport: ({ scale }: { scale: number }) => ({
          width: 595 * scale,
          height: 842 * scale,
        }),
        render: () => ({ promise: Promise.resolve(), cancel: vi.fn() }),
      }),
    }),
    destroy: vi.fn().mockResolvedValue(undefined),
  }),
}));

vi.mock('pdfjs-dist/build/pdf.worker.min.mjs?worker', () => ({
  default: class MockPdfWorker {
    terminate = vi.fn();
  },
}));

function renderRunRoute() {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  return render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={['/check-cv/run']}>
        <Routes>
          <Route path="/check-cv" element={<div>UPLOAD_PAGE</div>} />
          <Route path="/check-cv/run" element={<CvCheckRunPage />} />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

const fakeT = ((key: string, opts?: string | { defaultValue?: string }) =>
  typeof opts === 'string' ? opts : opts?.defaultValue ?? key) as unknown as TFunction;

describe('cvCheckSession & cvCheckFormat helpers', () => {
  afterEach(() => {
    clearCvCheckSession();
  });

  it('saves, increments runId, reads, and clears session', () => {
    expect(getCvCheckSession()).toBeNull();
    const first = saveCvCheckSession({ cvFile: null, cvText: 'CV 1', jobDescription: '' });
    const second = saveCvCheckSession({ cvFile: null, cvText: 'CV 2', jobDescription: 'JD' });
    expect(second.runId).toBe(first.runId + 1);
    expect(getCvCheckSession()?.cvText).toBe('CV 2');
    clearCvCheckSession();
    expect(getCvCheckSession()).toBeNull();
  });

  it('formats file sizes, sync dates, ATS checks, and known error codes', () => {
    expect(formatFileSize(512)).toBe('512 B');
    expect(formatFileSize(2048)).toBe('2.0 KB');
    expect(formatFileSize(2 * 1024 * 1024)).toBe('2.0 MB');
    expect(formatSyncDate('2026-12-20T00:00:00Z', 'en')).toContain('2026');
    expect(formatSyncDate('2026-12-20T00:00:00Z', 'vi')).toContain('2026');

    expect(
      formatAtsCheckDetail({ id: 'c1', status: 'PASS', detail: 'Fallback detail', standard: 'ATS' }, fakeT),
    ).toBe('Fallback detail');
    expect(
      formatAtsCheckDetail(
        { id: 'c2', status: 'PASS', code: 'page_count_ok', params: { pages: 1 }, detail: '1 page', standard: 'ATS' },
        fakeT,
      ),
    ).toBe('1 page');

    expect(specificErrorMessage(new CvCheckError('too large', 413, 'cv-file-too-large'), fakeT)).toContain('8MB');
    expect(specificErrorMessage(new CvCheckError('quota', 429, 'cv-check-quota'), fakeT)).toContain('00:00');
    expect(specificErrorMessage(new Error('unknown'), fakeT)).toBeUndefined();
  });
});

describe('CvCheckRunPage', () => {
  afterEach(() => {
    clearCvCheckSession();
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  it('redirects to /check-cv when opened without an active session', () => {
    renderRunRoute();
    expect(screen.getByText('UPLOAD_PAGE')).toBeInTheDocument();
  });

  it('runs evaluation, displays score and lets user switch result tabs', async () => {
    saveCvCheckSession({
      cvFile: new File(['%PDF-1.4'], 'candidate.pdf', { type: 'application/pdf' }),
      cvText: '',
      jobDescription: 'Senior Java Backend Engineer',
    });

    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        const url = String(input);
        if (url.endsWith('/api/v1/cv-check/jobs')) {
          return new Response(
            JSON.stringify({
              jobs: [
                {
                  title: 'Senior Java Engineer',
                  company: 'FlowTech',
                  location: 'Ho Chi Minh City',
                  matchScore: 91,
                  matchedSkills: ['Java'],
                  summary: 'Strong backend fit.',
                  applyUrl: 'https://example.com/jobs/1',
                  source: 'VietnamWorks',
                },
              ],
              searchLinks: [],
            }),
            { status: 200, headers: { 'Content-Type': 'application/json' } },
          );
        }
        return new Response(
          JSON.stringify({
            overallScore: 87,
            summary: 'Solid backend profile',
            dimensions: {
              hardSkills: 90,
              experienceImpact: 85,
              softSkills: 80,
              atsCompliance: 90,
              domainRelevance: 88,
            },
            atsChecks: [],
            strengths: ['Strong Spring Boot experience'],
            weaknesses: ['Add more metrics'],
            rewrittenBullets: [
              {
                section: 'Work Experience',
                original: 'Built REST APIs',
                improved: 'Architected 15+ REST APIs, reducing latency by 40%',
                reason: 'Quantifies scope and measurable impact.',
              },
              {
                original: 'Maintained legacy module',
                improved: 'Refactored legacy module to cut bug rate by 30%',
              },
            ],
            interviewQuestions: [
              {
                question: 'Explain PostgreSQL MVCC',
                suggestedAnswer: 'Describe snapshot isolation and how you tuned queries in your Java services.',
              },
              'Legacy plain-string question',
            ],
            jobProfile: {
              primaryRole: 'Java Backend Engineer',
              seniority: 'Senior',
              topSkills: ['Java'],
              location: 'Ho Chi Minh City',
            },
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } },
        );
      }),
    );

    renderRunRoute();
    const user = userEvent.setup();

    expect(await screen.findByText('87')).toBeInTheDocument();
    expect(screen.getByText('Strong Spring Boot experience')).toBeInTheDocument();
    expect(screen.queryByTitle(/Xem trước CV PDF đối chiếu|CV PDF reference preview/i)).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /Hiện CV PDF đối chiếu|Show PDF CV/i }));
    expect(screen.getByTitle(/Xem trước CV PDF đối chiếu|CV PDF reference preview/i)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /Ẩn CV PDF|Hide PDF CV/i }));
    expect(screen.queryByTitle(/Xem trước CV PDF đối chiếu|CV PDF reference preview/i)).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /STAR|câu mô tả/i }));
    expect(await screen.findByText('Work Experience')).toBeInTheDocument();
    expect(screen.getByText('Quantifies scope and measurable impact.')).toBeInTheDocument();
    expect(screen.getByText('Refactored legacy module to cut bug rate by 30%')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^Chấp thuận$|^Accept$/i })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /phỏng vấn|interview/i }));
    expect(await screen.findByText('Explain PostgreSQL MVCC')).toBeInTheDocument();
    expect(
      screen.getByText('Describe snapshot isolation and how you tuned queries in your Java services.'),
    ).toBeInTheDocument();
    expect(screen.getByText('Legacy plain-string question')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /việc làm|jobs/i }));
    expect(await screen.findByText('Senior Java Engineer')).toBeInTheDocument();
  });

  it('shows JD-specific warning banner when API returns 422 cv-invalid-jd', async () => {
    saveCvCheckSession({
      cvFile: new File(['%PDF-1.4'], 'candidate.pdf', { type: 'application/pdf' }),
      cvText: '',
      jobDescription: 'lam game thu lien quan',
    });

    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        new Response(JSON.stringify({ detail: 'cv-invalid-jd' }), {
          status: 422,
          headers: { 'Content-Type': 'application/problem+json' },
        }),
      ),
    );

    renderRunRoute();

    await waitFor(() => {
      expect(screen.getByRole('alert')).toBeInTheDocument();
    });
  });

  it('shows translation error banner, keeps existing report, and exposes aria-pressed on PDF toggle', async () => {
    await act(async () => {
      await i18n.changeLanguage('vi');
    });

    saveCvCheckSession({
      cvFile: new File(['%PDF-1.4'], 'candidate.pdf', { type: 'application/pdf' }),
      cvText: '',
      jobDescription: '',
    });

    vi.stubGlobal(
      'fetch',
      vi.fn(async (input: RequestInfo | URL) => {
        const url = String(input);
        if (url.endsWith('/api/v1/cv-check/translate')) {
          return new Response(JSON.stringify({ detail: 'cv-check-unavailable' }), {
            status: 502,
            headers: { 'Content-Type': 'application/problem+json' },
          });
        }
        return new Response(
          JSON.stringify({
            overallScore: 84,
            dimensions: {
              hardSkills: 85,
              experienceImpact: 82,
              softSkills: 80,
              atsCompliance: 86,
              domainRelevance: 84,
            },
            atsChecks: [],
            strengths: ['Điểm mạnh ban đầu'],
            weaknesses: ['Cần bổ sung số liệu'],
            rewrittenBullets: [],
            interviewQuestions: [],
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } },
        );
      }),
    );

    renderRunRoute();
    const user = userEvent.setup();

    expect(await screen.findByText('84')).toBeInTheDocument();
    const toggleBtn = screen.getByRole('button', { name: /Hiện CV PDF đối chiếu|Show PDF CV/i });
    expect(toggleBtn).toHaveAttribute('aria-pressed', 'false');
    await user.click(toggleBtn);
    expect(screen.getByRole('button', { name: /Ẩn CV PDF|Hide PDF CV/i })).toHaveAttribute(
      'aria-pressed',
      'true',
    );

    await act(async () => {
      await i18n.changeLanguage('en');
    });

    await waitFor(() => {
      expect(screen.getByRole('alert')).toBeInTheDocument();
    });
    expect(screen.getByText('Điểm mạnh ban đầu')).toBeInTheDocument();

    await act(async () => {
      await i18n.changeLanguage('vi');
    });
  });

  it('toggles PDF preview pane and shows specific 502 message when evaluation fails', async () => {
    saveCvCheckSession({
      cvFile: new File(['%PDF-1.4'], 'candidate.pdf', { type: 'application/pdf' }),
      cvText: '',
      jobDescription: '',
    });

    vi.stubGlobal(
      'fetch',
      vi.fn(async () =>
        new Response(JSON.stringify({ detail: 'upstream unavailable' }), {
          status: 502,
          headers: { 'Content-Type': 'application/problem+json' },
        }),
      ),
    );

    renderRunRoute();
    const user = userEvent.setup();

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent(/tạm thời không khả dụng|temporarily unavailable/i);
    expect(alert).not.toHaveTextContent('502');
    expect(screen.queryByTitle(/Xem trước CV PDF đối chiếu|CV PDF reference preview/i)).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /Hiện CV PDF đối chiếu|Show PDF CV/i }));
    expect(screen.getByTitle(/Xem trước CV PDF đối chiếu|CV PDF reference preview/i)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /Ẩn CV PDF|Hide PDF CV/i }));
    expect(screen.queryByTitle(/Xem trước CV PDF đối chiếu|CV PDF reference preview/i)).not.toBeInTheDocument();
  });
});
