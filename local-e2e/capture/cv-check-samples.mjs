// Invented answers of the CV Checker API: the capture stack has no language model.
export const JOB_DESCRIPTION =
  'Tuyển kỹ sư backend Java: Spring Boot, PostgreSQL, hàng đợi thông điệp, ba năm kinh nghiệm.';

export const REPORT = {
  overallScore: 87,
  mode: 'jd',
  jdFit: {
    level: 'MODERATE_FIT',
    summary: 'Đáp ứng phần lớn yêu cầu backend, còn thiếu kinh nghiệm vận hành hàng đợi thông điệp.',
    matchedRequirements: ['Java và Spring Boot', 'PostgreSQL'],
    missingRequirements: ['Hàng đợi thông điệp'],
  },
  summary: 'Hồ sơ backend vững, cần thêm số liệu kết quả.',
  dimensions: {
    hardSkills: 90,
    experienceImpact: 85,
    softSkills: 80,
    atsCompliance: 90,
    domainRelevance: 88,
  },
  atsChecks: [
    { id: 'pages', status: 'PASS', detail: 'Hồ sơ dài một trang.', standard: 'ATS' },
    { id: 'metrics', status: 'WARN', detail: 'Ít dòng kinh nghiệm có số liệu.', standard: 'ATS' },
    { id: 'links', status: 'FAIL', detail: 'Không có liên kết tới dự án mẫu.', standard: 'ATS' },
  ],
  strengths: ['Kinh nghiệm Spring Boot rõ ràng', 'Có tối ưu truy vấn cơ sở dữ liệu'],
  weaknesses: ['Cần bổ sung số liệu', 'Chưa nêu vai trò trong nhóm'],
  missingKeywords: ['RabbitMQ', 'Kubernetes'],
  rewrittenBullets: [
    {
      section: 'Kinh nghiệm làm việc',
      original: 'Xây dựng REST API',
      improved: 'Thiết kế hơn 15 REST API, giảm 40% độ trễ phản hồi',
      reason: 'Nêu rõ quy mô và kết quả đo được.',
    },
  ],
  interviewQuestions: [
    {
      question: 'PostgreSQL xử lý hai giao dịch cùng sửa một dòng như thế nào?',
      suggestedAnswer: 'Trình bày khoá dòng, mức cô lập và một tình huống bạn từng xử lý.',
    },
  ],
  jobProfile: {
    primaryRole: 'Java Backend Engineer',
    seniority: 'Middle',
    topSkills: ['Java', 'Spring Boot', 'PostgreSQL'],
    location: 'Hà Nội',
  },
};

export const JOBS = {
  jobs: [
    {
      title: 'Kỹ sư Backend Java',
      company: 'Công ty Mẫu An Phú',
      location: 'Hà Nội',
      salary: '25 - 35 triệu',
      workMode: 'Hybrid',
      matchScore: 91,
      matchedSkills: ['Java', 'Spring Boot'],
      summary: 'Phát triển dịch vụ đơn hàng cho sàn bán đồ gốm.',
      applyUrl: 'https://example.com/jobs/1',
      source: 'Nguồn mẫu',
    },
    {
      title: 'Lập trình viên API',
      company: 'Xưởng Phần mềm Minh Hoạ',
      location: 'Đà Nẵng',
      matchScore: 78,
      matchedSkills: ['PostgreSQL'],
      summary: 'Xây dựng API nội bộ và báo cáo.',
      applyUrl: 'https://example.com/jobs/2',
      source: 'Nguồn mẫu',
    },
  ],
  searchLinks: [{ label: 'Tìm thêm việc tương tự', url: 'https://example.com/jobs' }],
};

const PDF_LINES = [
  '%PDF-1.4',
  '1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj',
  '2 0 obj << /Type /Pages /Kids [3 0 R] /Count 1 >> endobj',
  '3 0 obj << /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] >> endobj',
  'trailer << /Size 4 /Root 1 0 R >>',
  '%%EOF',
];

export const CV_FILE = {
  name: 'cv-mau-ky-su-backend.pdf',
  mimeType: 'application/pdf',
  buffer: Buffer.from(PDF_LINES.join('\n')),
};
