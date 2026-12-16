import { setToken } from '@flow-cortex/api-client';
import { act, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import i18n from '../../lib/i18n';
import { renderRoute, settled, stubApi } from '../../test/fakeApi';
import { CvCheckPage } from './CvCheckPage';
import type { CvCheckReport } from './cvCheckTypes';

const MOCK_REPORT: CvCheckReport = {
  overallScore: 85,
  dimensions: {
    hardSkills: 90,
    experienceImpact: 80,
    softSkills: 85,
    atsCompliance: 95,
    domainRelevance: 75,
  },
  strengths: ['Thành thạo Java và Spring Boot', 'Có kinh nghiệm microservices và Redis caching'],
  weaknesses: ['Chưa có kinh nghiệm với Apache Kafka'],
  missingKeywords: ['Kafka', 'Fraud Detection'],
  rewrittenBullets: [
    {
      original: 'Sử dụng Redis cache để lưu dữ liệu danh mục',
      improved: 'Thiết kế cơ chế caching đa tầng với Redis, giảm độ trễ API từ 450ms xuống 120ms (giảm 73%)',
    },
  ],
  interviewQuestions: ['Bạn đã giải quyết vấn đề cache stampede hoặc cache invalidation trong Redis như thế nào?'],
  jobProfile: {
    primaryRole: 'Java Backend Developer',
    seniority: 'Middle',
    topSkills: ['Java', 'Spring Boot', 'PostgreSQL', 'Redis'],
    location: 'Hà Nội',
  },
  rubric: {
    id: 'google-xyz-harvard-shrm-v1',
    name: 'Google XYZ · Harvard OCS · SHRM ATS',
    tier: 'TIER_2',
    weights: {
      experienceImpact: 30,
      hardSkills: 25,
      atsCompliance: 20,
      domainRelevance: 15,
      softSkills: 10,
    },
    capsApplied: [],
  },
  atsChecks: [
    { id: 'page_count', status: 'PASS', detail: '1 trang (đạt chuẩn 1–2 trang)', standard: 'Harvard OCS' },
    { id: 'quantified_metrics', status: 'PASS', detail: 'Phát hiện 5 chỉ số định lượng (tốt)', standard: 'Google XYZ' },
  ],
};

const MOCK_JOBS = {
  jobs: [
    {
      title: 'Middle/Senior Java Backend Developer',
      company: 'FinTech Vietnam',
      location: 'Hà Nội',
      salary: '$1,800 - $2,800',
      workMode: 'Hybrid',
      matchScore: 91,
      matchedSkills: ['Java', 'Spring Boot', 'Redis'],
      summary: 'Phù hợp kinh nghiệm Spring Boot và hệ thống thanh toán.',
      source: 'ITviec',
      applyUrl: 'https://itviec.com/it-jobs/java-backend',
    },
  ],
  searchLinks: [
    { label: 'ITviec', url: 'https://itviec.com/it-jobs/java-backend-developer' },
    { label: 'TopCV', url: 'https://www.topcv.vn/tim-viec-lam-java-backend-developer' },
  ],
};

const ROUTES = {
  'POST /api/v1/cv-check': {
    status: 200,
    body: MOCK_REPORT,
  },
  'POST /api/v1/cv-check/jobs': {
    status: 200,
    body: MOCK_JOBS,
  },
};

describe('CvCheckPage', () => {
  beforeEach(() => {
    setToken('test-token', true);
    if (typeof URL.createObjectURL === 'undefined') {
      URL.createObjectURL = vi.fn(() => 'blob:mock-pdf-url');
    }
    if (typeof URL.revokeObjectURL === 'undefined') {
      URL.revokeObjectURL = vi.fn();
    }
  });

  afterEach(() => {
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('renders heading and PDF dropzone', async () => {
    stubApi(ROUTES);
    const { queryClient } = renderRoute('/check-cv', '/check-cv', <CvCheckPage />);
    await settled(queryClient);

    expect(screen.getByRole('heading', { level: 1 })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Khung tải lên file CV PDF|PDF CV upload frame/i })).toBeInTheDocument();
  });

  it('uploads PDF and renders preview frame', async () => {
    stubApi(ROUTES);
    const user = userEvent.setup();
    const { container, queryClient } = renderRoute('/check-cv', '/check-cv', <CvCheckPage />);
    await settled(queryClient);

    const input = container.querySelector('input[type="file"]') as HTMLInputElement;
    const pdfFile = new File(['%PDF-1.4 sample'], 'CV_Nguyen_Van_An_Backend_Java.pdf', {
      type: 'application/pdf',
    });
    await user.upload(input, pdfFile);

    expect(await screen.findByTitle(/Xem trước CV PDF|PDF CV Preview/i)).toBeInTheDocument();
    expect(screen.getByText(/CV_Nguyen_Van_An_Backend_Java.pdf/i)).toBeInTheDocument();
  });

  it('submits form and displays analysis report score and dimensions', async () => {
    const calls = stubApi(ROUTES);
    const user = userEvent.setup();
    const { container, queryClient } = renderRoute('/check-cv', '/check-cv', <CvCheckPage />);
    await settled(queryClient);

    const input = container.querySelector('input[type="file"]') as HTMLInputElement;
    const pdfFile = new File(['%PDF-1.4 sample'], 'CV_Nguyen_Van_An_Backend_Java.pdf', {
      type: 'application/pdf',
    });
    await user.upload(input, pdfFile);

    const submitBtn = screen.getByRole('button', { name: /Analyze CV|Đánh giá CV/i });
    await user.click(submitBtn);

    await settled(queryClient);

    expect(calls.length).toBe(2);
    expect(calls[0]?.path).toBe('/api/v1/cv-check');
    expect(calls[1]?.path).toBe('/api/v1/cv-check/jobs');
    expect(screen.getByText('85')).toBeInTheDocument();
    expect(screen.getByText('Google XYZ · Harvard OCS · SHRM ATS')).toBeInTheDocument();
    expect(screen.getByText('1 trang (đạt chuẩn 1–2 trang)')).toBeInTheDocument();
    expect(screen.getByText(/Thành thạo Java và Spring Boot/i)).toBeInTheDocument();

    const jobsTab = screen.getByRole('button', { name: /Việc làm phù hợp|Matching Jobs/i });
    await user.click(jobsTab);
    expect(await screen.findByText('Middle/Senior Java Backend Developer')).toBeInTheDocument();
    expect(screen.getByText('FinTech Vietnam')).toBeInTheDocument();
  });

  it('shows friendly warning when uploaded PDF is not a CV', async () => {
    const calls = stubApi({
      'POST /api/v1/cv-check': {
        status: 422,
        body: { detail: 'cv-not-a-cv: This file looks like an invoice.' },
      },
    });
    const user = userEvent.setup();
    const { container, queryClient } = renderRoute('/check-cv', '/check-cv', <CvCheckPage />);
    await settled(queryClient);

    const input = container.querySelector('input[type="file"]') as HTMLInputElement;
    const pdfFile = new File(['%PDF-1.4 invoice'], 'invoice.pdf', { type: 'application/pdf' });
    await user.upload(input, pdfFile);

    const submitBtn = screen.getByRole('button', { name: /Analyze CV|Đánh giá CV/i });
    await user.click(submitBtn);
    await settled(queryClient);

    expect(calls.length).toBe(1);
    expect(screen.getByRole('alert')).toHaveTextContent(/không phải là CV|does not look like a CV/i);
    expect(screen.getByText('This file looks like an invoice.')).toBeInTheDocument();
  });

  it.each([
    [429, { detail: 'cv-check-rate-limited' }, /quá nhanh|too fast/i],
    [429, { detail: 'cv-check-quota' }, /hết lượt hôm nay|used all of today/i],
    [
      402,
      { detail: 'Insufficient credits', code: 'INSUFFICIENT_CREDITS', balance: 0, required: 3 },
      /số dư credit không đủ|credit balance is too low/i,
    ],
    [
      400,
      { detail: 'cv-too-long: cvText must be at most 20000 characters' },
      /20\.000 ký tự|20,000 characters/i,
    ],
    [
      400,
      { detail: 'jd-too-long: jobDescription must be at most 10000 characters' },
      /10\.000 ký tự|10,000 characters/i,
    ],
    [503, { detail: 'cv-check-disabled' }, /tạm tắt|switched off/i],
    [429, { detail: 'cv-check-busy' }, /quá tải|overloaded/i],
  ])('shows a specific message for a %i refusal', async (status, body, message) => {
    stubApi({ 'POST /api/v1/cv-check': { status, body } });
    const user = userEvent.setup();
    const { container, queryClient } = renderRoute('/check-cv', '/check-cv', <CvCheckPage />);
    await settled(queryClient);

    const input = container.querySelector('input[type="file"]') as HTMLInputElement;
    await user.upload(input, new File(['%PDF-1.4 cv'], 'cv.pdf', { type: 'application/pdf' }));
    await user.click(screen.getByRole('button', { name: /Analyze CV|Đánh giá CV/i }));
    await settled(queryClient);

    expect(screen.getByRole('alert')).toHaveTextContent(message);
    expect(screen.getByRole('alert')).not.toHaveTextContent(/Đã xảy ra lỗi khi phân tích|error occurred while/i);
  });

  it('shows the credit message in the jobs tab when the recommendation cannot be paid for', async () => {
    stubApi({
      ...ROUTES,
      'POST /api/v1/cv-check/jobs': {
        status: 402,
        body: { detail: 'Insufficient credits', code: 'INSUFFICIENT_CREDITS' },
      },
    });
    const user = userEvent.setup();
    const { container, queryClient } = renderRoute('/check-cv', '/check-cv', <CvCheckPage />);
    await settled(queryClient);

    const input = container.querySelector('input[type="file"]') as HTMLInputElement;
    await user.upload(input, new File(['%PDF-1.4 cv'], 'cv.pdf', { type: 'application/pdf' }));
    await user.click(screen.getByRole('button', { name: /Analyze CV|Đánh giá CV/i }));
    await settled(queryClient);
    await user.click(screen.getByRole('button', { name: /Việc làm phù hợp|Matching Jobs/i }));

    expect(await screen.findByText(/số dư credit không đủ|credit balance is too low/i)).toBeInTheDocument();
  });

  it('submits optional Job Description and renders JD Fit verdict card', async () => {
    const jdReport: CvCheckReport = {
      ...MOCK_REPORT,
      mode: 'jd',
      jdFit: {
        level: 'STRONG_FIT',
        summary: 'Strong alignment with Java Backend requirements.',
        matchedRequirements: ['Java & Spring Boot', 'PostgreSQL optimization'],
        missingRequirements: ['Apache Kafka experience'],
      },
    };
    const calls = stubApi({
      'POST /api/v1/cv-check': { status: 200, body: jdReport },
      'POST /api/v1/cv-check/jobs': { status: 200, body: MOCK_JOBS },
    });
    const user = userEvent.setup();
    const { container, queryClient } = renderRoute('/check-cv', '/check-cv', <CvCheckPage />);
    await settled(queryClient);

    const input = container.querySelector('input[type="file"]') as HTMLInputElement;
    await user.upload(input, new File(['%PDF-1.4 cv'], 'cv.pdf', { type: 'application/pdf' }));

    const jdBox = screen.getByRole('textbox', { name: /Job Description|Bản mô tả công việc/i });
    await user.type(jdBox, 'Need Senior Java Spring Boot Developer with Kafka');

    await user.click(screen.getByRole('button', { name: /Evaluate CV vs JD|Đánh giá độ phù hợp CV & JD/i }));
    await settled(queryClient);

    expect(calls.length).toBe(2);
    expect(await screen.findByText('Strong alignment with Java Backend requirements.')).toBeInTheDocument();
    expect(screen.getByText('Java & Spring Boot')).toBeInTheDocument();
    expect(screen.getByText('Apache Kafka experience')).toBeInTheDocument();
  });

  it('localizes ATS checks from code/params and caches reports across language switches', async () => {
    const reportWithChecks: CvCheckReport = {
      ...MOCK_REPORT,
      atsChecks: [
        {
          id: 'page_count',
          status: 'PASS',
          code: 'page_count.pass_one',
          params: { count: 1 },
          detail: '1 page (meets 1–2 page standard)',
          standard: 'Harvard OCS',
        },
        {
          id: 'quantified_metrics',
          status: 'PASS',
          code: 'quantified_metrics.pass',
          params: { count: 6 },
          detail: 'Detected 6 quantified metrics (strong)',
          standard: 'Google XYZ',
        },
      ],
    };
    const calls = stubApi({
      'POST /api/v1/cv-check': { status: 200, body: reportWithChecks },
      'POST /api/v1/cv-check/jobs': { status: 200, body: MOCK_JOBS },
    });
    const user = userEvent.setup();
    const { container, queryClient } = renderRoute('/check-cv', '/check-cv', <CvCheckPage />);
    await settled(queryClient);

    const input = container.querySelector('input[type="file"]') as HTMLInputElement;
    await user.upload(input, new File(['%PDF-1.4 cv'], 'cv.pdf', { type: 'application/pdf' }));
    await user.click(screen.getByRole('button', { name: /Analyze CV/i }));
    await settled(queryClient);

    expect(await screen.findByText('1 page (meets 1–2 page standard)')).toBeInTheDocument();
    expect(screen.getByText('Detected 6 quantified metrics (strong)')).toBeInTheDocument();

    try {
      await act(async () => {
        await i18n.changeLanguage('vi');
      });
      await settled(queryClient);
      expect(await screen.findByText('1 trang (đạt chuẩn 1–2 trang)')).toBeInTheDocument();
      expect(screen.getByText('Phát hiện 6 chỉ số định lượng (tốt)')).toBeInTheDocument();

      const cvCheckCallsBeforeBack = calls.filter((c) => c.path === '/api/v1/cv-check').length;
      expect(cvCheckCallsBeforeBack).toBe(2);

      await act(async () => {
        await i18n.changeLanguage('en');
      });
      await settled(queryClient);
      expect(await screen.findByText('1 page (meets 1–2 page standard)')).toBeInTheDocument();
      expect(calls.filter((c) => c.path === '/api/v1/cv-check').length).toBe(2);
    } finally {
      await act(async () => {
        await i18n.changeLanguage('en');
      });
    }
  });

  it('ignores stale analysis response when user clicks Clear while request is in flight', async () => {
    let resolveCheck!: (reply: { status: number; body: unknown }) => void;
    const calls = stubApi({
      'POST /api/v1/cv-check': () =>
        new Promise((resolve) => {
          resolveCheck = resolve;
        }),
      'POST /api/v1/cv-check/jobs': { status: 200, body: MOCK_JOBS },
    });
    const user = userEvent.setup();
    const { container, queryClient } = renderRoute('/check-cv', '/check-cv', <CvCheckPage />);
    await settled(queryClient);

    const input = container.querySelector('input[type="file"]') as HTMLInputElement;
    await user.upload(input, new File(['%PDF-1.4 cv'], 'cv.pdf', { type: 'application/pdf' }));
    await user.click(screen.getByRole('button', { name: /Analyze CV|Đánh giá CV/i }));

    await user.click(screen.getByRole('button', { name: /Clear all|Xóa tất cả/i }));

    await act(async () => {
      resolveCheck({ status: 200, body: MOCK_REPORT });
      await Promise.resolve();
    });
    await settled(queryClient);

    expect(screen.queryByText('85')).not.toBeInTheDocument();
    expect(calls.filter((c) => c.path === '/api/v1/cv-check/jobs')).toHaveLength(0);
  });

  it('ignores stale job search response when input changes while job search is in flight', async () => {
    let resolveJobs!: (reply: { status: number; body: unknown }) => void;
    stubApi({
      'POST /api/v1/cv-check': { status: 200, body: MOCK_REPORT },
      'POST /api/v1/cv-check/jobs': () =>
        new Promise((resolve) => {
          resolveJobs = resolve;
        }),
    });
    const user = userEvent.setup();
    const { container, queryClient } = renderRoute('/check-cv', '/check-cv', <CvCheckPage />);
    await settled(queryClient);

    const input = container.querySelector('input[type="file"]') as HTMLInputElement;
    await user.upload(input, new File(['%PDF-1.4 cv'], 'cv.pdf', { type: 'application/pdf' }));
    await user.click(screen.getByRole('button', { name: /Analyze CV|Đánh giá CV/i }));
    expect(await screen.findByText('85')).toBeInTheDocument();

    const jdBox = screen.getByRole('textbox', { name: /Job Description|Bản mô tả công việc/i });
    await user.type(jdBox, 'Updated JD');

    await act(async () => {
      resolveJobs({ status: 200, body: MOCK_JOBS });
      await Promise.resolve();
    });
    await settled(queryClient);

    await user.click(screen.getByRole('button', { name: /Việc làm phù hợp|Matching Jobs/i }));
    expect(screen.queryByText('FinTech Vietnam')).not.toBeInTheDocument();
  });

  it('restores cached job recommendations when switching back to a cached language', async () => {
    const enJobs = {
      ...MOCK_JOBS,
      jobs: [{ ...MOCK_JOBS.jobs[0], summary: 'English job fit summary' }],
    };
    const viJobs = {
      ...MOCK_JOBS,
      jobs: [{ ...MOCK_JOBS.jobs[0], summary: 'Tóm tắt việc làm tiếng Việt' }],
    };
    let jobsCallCount = 0;
    const calls = stubApi({
      'POST /api/v1/cv-check': { status: 200, body: MOCK_REPORT },
      'POST /api/v1/cv-check/jobs': () => {
        jobsCallCount += 1;
        return { status: 200, body: jobsCallCount === 1 ? enJobs : viJobs };
      },
    });
    const user = userEvent.setup();
    const { container, queryClient } = renderRoute('/check-cv', '/check-cv', <CvCheckPage />);
    await settled(queryClient);

    const input = container.querySelector('input[type="file"]') as HTMLInputElement;
    await user.upload(input, new File(['%PDF-1.4 cv'], 'cv.pdf', { type: 'application/pdf' }));
    await user.click(screen.getByRole('button', { name: /Analyze CV/i }));
    await settled(queryClient);

    try {
      await act(async () => {
        await i18n.changeLanguage('vi');
      });
      await settled(queryClient);

      await act(async () => {
        await i18n.changeLanguage('en');
      });
      await settled(queryClient);

      await user.click(screen.getByRole('button', { name: /Matching Jobs|Việc làm phù hợp/i }));
      expect(await screen.findByText('English job fit summary')).toBeInTheDocument();
      expect(screen.queryByText('Tóm tắt việc làm tiếng Việt')).not.toBeInTheDocument();
      expect(calls.filter((c) => c.path === '/api/v1/cv-check/jobs')).toHaveLength(2);
    } finally {
      await act(async () => {
        await i18n.changeLanguage('en');
      });
    }
  });
});
