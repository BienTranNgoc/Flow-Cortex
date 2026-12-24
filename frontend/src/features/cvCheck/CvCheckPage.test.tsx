import { setToken } from '@flow-cortex/api-client';
import { act, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import i18n from '../../lib/i18n';
import { renderRoute, settled, stubApi } from '../../test/fakeApi';
import { CvCheckPage } from './CvCheckPage';
import { CvCheckRunPage } from './CvCheckRunPage';
import { clearCvCheckSession } from './cvCheckSession';
import type { CvCheckReport } from './cvCheckTypes';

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

function renderCvFlow() {
  return renderRoute(
    '/check-cv',
    '/check-cv',
    <CvCheckPage />,
    <Route path="/check-cv/run" element={<CvCheckRunPage />} />,
  );
}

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
      section: 'Kinh nghiệm làm việc',
      original: 'Sử dụng Redis cache để lưu dữ liệu danh mục',
      improved: 'Thiết kế cơ chế caching đa tầng với Redis, giảm độ trễ API từ 450ms xuống 120ms (giảm 73%)',
      reason: 'Bổ sung động từ hành động mạnh và định lượng kết quả theo chuẩn Google XYZ.',
    },
  ],
  interviewQuestions: [
    {
      question: 'Bạn đã giải quyết vấn đề cache stampede hoặc cache invalidation trong Redis như thế nào?',
      suggestedAnswer:
        'Trình bày cách bạn thiết kế TTL kèm cơ chế mutex/singleflight hoặc cache-aside cho danh mục sản phẩm giúp giảm độ trễ từ 450ms xuống 120ms.',
    },
  ],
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
    clearCvCheckSession();
    setToken(null);
    vi.unstubAllGlobals();
  });

  it('renders heading and PDF dropzone', async () => {
    stubApi(ROUTES);
    const { queryClient } = renderCvFlow();
    await settled(queryClient);

    expect(screen.getByRole('heading', { level: 1 })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Khung tải lên file CV PDF|PDF CV upload frame/i })).toBeInTheDocument();
  });

  it('uploads PDF and renders preview frame', async () => {
    stubApi(ROUTES);
    const user = userEvent.setup();
    const { container, queryClient } = renderCvFlow();
    await settled(queryClient);

    const input = container.querySelector('input[type="file"]') as HTMLInputElement;
    const pdfFile = new File(['%PDF-1.4 sample'], 'CV_Nguyen_Van_An_Backend_Java.pdf', {
      type: 'application/pdf',
    });
    await user.upload(input, pdfFile);

    expect(
      await screen.findByRole('region', { name: /Xem trước CV PDF|PDF CV Preview/i }),
    ).toBeInTheDocument();
    expect(screen.getByText(/CV_Nguyen_Van_An_Backend_Java.pdf/i)).toBeInTheDocument();
  });

  it('submits form and displays analysis report score and dimensions', async () => {
    const calls = stubApi(ROUTES);
    const user = userEvent.setup();
    const { container, queryClient } = renderCvFlow();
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

    const bulletsTab = screen.getByRole('button', {
      name: /Tối ưu câu mô tả|STAR Bullet Optimization/i,
    });
    await user.click(bulletsTab);
    expect(await screen.findByText('Kinh nghiệm làm việc')).toBeInTheDocument();
    expect(screen.getByText(/định lượng kết quả theo chuẩn Google XYZ/i)).toBeInTheDocument();

    const interviewTab = screen.getByRole('button', {
      name: /Dự đoán câu hỏi phỏng vấn|Predicted Interview Questions/i,
    });
    await user.click(interviewTab);
    expect(await screen.findByText(/cache stampede/i)).toBeInTheDocument();
    expect(screen.getByText(/450ms xuống 120ms/i)).toBeInTheDocument();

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
    const { container, queryClient } = renderCvFlow();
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
      /số dư điểm không đủ|credit balance is too low/i,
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
    const { container, queryClient } = renderCvFlow();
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
    const { container, queryClient } = renderCvFlow();
    await settled(queryClient);

    const input = container.querySelector('input[type="file"]') as HTMLInputElement;
    await user.upload(input, new File(['%PDF-1.4 cv'], 'cv.pdf', { type: 'application/pdf' }));
    await user.click(screen.getByRole('button', { name: /Analyze CV|Đánh giá CV/i }));
    await settled(queryClient);
    await user.click(screen.getByRole('button', { name: /Việc làm phù hợp|Matching Jobs/i }));

    expect(await screen.findByText(/số dư điểm không đủ|credit balance is too low/i)).toBeInTheDocument();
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
    const { container, queryClient } = renderCvFlow();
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
      'POST /api/v1/cv-check/translate': { status: 200, body: reportWithChecks },
      'POST /api/v1/cv-check/jobs': { status: 200, body: MOCK_JOBS },
    });
    const user = userEvent.setup();
    const { container, queryClient } = renderCvFlow();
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

      expect(calls.filter((c) => c.path === '/api/v1/cv-check').length).toBe(1);
      expect(calls.filter((c) => c.path === '/api/v1/cv-check/translate').length).toBe(1);

      await act(async () => {
        await i18n.changeLanguage('en');
      });
      await settled(queryClient);
      expect(await screen.findByText('1 page (meets 1–2 page standard)')).toBeInTheDocument();
      expect(calls.filter((c) => c.path === '/api/v1/cv-check').length).toBe(1);
      expect(calls.filter((c) => c.path === '/api/v1/cv-check/translate').length).toBe(1);
    } finally {
      await act(async () => {
        await i18n.changeLanguage('en');
      });
    }
  });

  it('shows JD-specific warning (not PDF error) on 422 cv-invalid-jd', async () => {
    stubApi({
      'POST /api/v1/cv-check': {
        status: 422,
        body: { detail: 'cv-invalid-jd: The text does not describe a real job role.' },
      },
    });
    const user = userEvent.setup();
    const { container, queryClient } = renderCvFlow();
    await settled(queryClient);

    const input = container.querySelector('input[type="file"]') as HTMLInputElement;
    await user.upload(input, new File(['%PDF-1.4 cv'], 'cv.pdf', { type: 'application/pdf' }));
    const jdBox = screen.getByRole('textbox', { name: /Job Description|Bản mô tả công việc/i });
    await user.type(jdBox, 'random joke text');
    await user.click(screen.getByRole('button', { name: /Evaluate CV vs JD|Đánh giá độ phù hợp CV & JD/i }));
    await settled(queryClient);

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent(/Job Description \(JD\) does not look valid|Job Description \(JD\) chưa hợp lệ/i);
    expect(alert).toHaveTextContent('The text does not describe a real job role.');
    expect(alert).not.toHaveTextContent(/PDF does not look like a CV|file PDF này không phải là CV/i);

    await user.click(screen.getByRole('button', { name: /Back to edit|Quay lại chỉnh sửa/i }));
    expect(screen.getByRole('textbox', { name: /Job Description|Bản mô tả công việc/i })).toHaveValue(
      'random joke text',
    );
  });

  it('starts with an empty form when reopening /check-cv directly after a previous session', async () => {
    const { saveCvCheckSession } = await import('./cvCheckSession');
    saveCvCheckSession({
      cvFile: new File(['%PDF-1.4 old'], 'old-resume.pdf', { type: 'application/pdf' }),
      cvText: '',
      jobDescription: 'Old JD text',
    });

    stubApi(ROUTES);
    const { queryClient } = renderCvFlow();
    await settled(queryClient);

    expect(
      screen.getByRole('button', { name: /Khung tải lên file CV PDF|PDF CV upload frame/i }),
    ).toBeInTheDocument();
    expect(screen.queryByText('old-resume.pdf')).not.toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: /Job Description|Bản mô tả công việc/i })).toHaveValue(
      '',
    );
  });
});
