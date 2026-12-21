import { expect, test } from '@playwright/test';
import { CvCheckPage } from './pages/CvCheckPage';

const MEMBER_BASE_URL = process.env.PLAYWRIGHT_BASE_URL || 'http://localhost:5173';
const MEMBER_EMAIL = process.env.E2E_MEMBER_EMAIL || 'member1@flowcortex.dev';

function requireMemberPassword(): string {
  const value = process.env.E2E_MEMBER_PASSWORD;
  if (!value) {
    throw new Error('E2E_MEMBER_PASSWORD environment variable is required');
  }
  return value;
}

function sampleCvPdf(): Buffer {
  const lines = [
    'Nguyen Van A - Senior Java Backend Engineer',
    'Email: nguyenvana@example.com | Phone: +84 901 234 567',
    'EXPERIENCE: Backend Engineer at Acme (2022 - 2026) - Spring Boot, PostgreSQL, Docker.',
    'EDUCATION: B.S. Computer Science, UTC2 (2018 - 2022)',
    'SKILLS: Java, Spring Boot, PostgreSQL, Redis, Docker, JUnit 5',
  ];
  const stream =
    'BT\n/F1 11 Tf\n50 750 Td\n16 TL\n' +
    lines.map((l) => `(${l.replace(/[()\\]/g, '\\$&')}) Tj T*`).join('\n') +
    '\nET';
  const objects = [
    '1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n',
    '2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n',
    '3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>\nendobj\n',
    `4 0 obj\n<< /Length ${Buffer.byteLength(stream, 'utf8')} >>\nstream\n${stream}\nendstream\nendobj\n`,
    '5 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n',
  ];
  let pdf = '%PDF-1.4\n';
  const offsets = [0];
  for (const obj of objects) {
    offsets.push(Buffer.byteLength(pdf, 'utf8'));
    pdf += obj;
  }
  const xref = Buffer.byteLength(pdf, 'utf8');
  pdf += `xref\n0 ${objects.length + 1}\n0000000000 65535 f \n`;
  for (let i = 1; i <= objects.length; i++) {
    pdf += `${String(offsets[i]).padStart(10, '0')} 00000 n \n`;
  }
  pdf += `trailer\n<< /Size ${objects.length + 1} /Root 1 0 R >>\nstartxref\n${xref}\n%%EOF\n`;
  return Buffer.from(pdf, 'utf8');
}

const MOCK_REPORT = {
  overallScore: 88,
  summary: 'Strong Java Backend profile matching Spring Boot and PostgreSQL requirements.',
  mode: 'jd',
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
  dimensions: {
    experienceImpact: 86,
    hardSkills: 90,
    atsCompliance: 90,
    domainRelevance: 88,
    softSkills: 84,
  },
  atsChecks: [
    { id: 'page_count', code: 'page_count_ok', status: 'PASS', standard: 'Harvard OCS', detail: '1 page', params: { pages: 1 } },
  ],
  strengths: ['Strong Spring Boot & PostgreSQL production experience.'],
  weaknesses: ['Add more quantified latency metrics.'],
  rewrittenBullets: [],
  interviewQuestions: ['How do you tune PostgreSQL indexes for high write throughput?'],
  jobProfile: {
    primaryRole: 'Java Backend Engineer',
    seniority: 'Senior',
    topSkills: ['Java', 'Spring Boot', 'PostgreSQL'],
    location: 'Ho Chi Minh City',
  },
};

const MOCK_JOBS = {
  jobs: [
    {
      title: 'Senior Java Backend Engineer',
      company: 'FlowTech',
      location: 'Ho Chi Minh City',
      matchScore: 91,
      matchedSkills: ['Java', 'Spring Boot', 'PostgreSQL'],
      summary: 'Directly matches your Java and PostgreSQL experience.',
      applyUrl: 'https://example.com/jobs/1',
      source: 'VietnamWorks',
    },
  ],
  searchLinks: [],
};

test.describe('CV Check E2E (Page Object Model)', () => {
  test('E2E-01: /check-cv renders upload dropzone, optional JD textarea, and disabled submit initially', async ({
    page,
  }) => {
    const cvPage = new CvCheckPage(page, MEMBER_BASE_URL);
    await cvPage.login(MEMBER_EMAIL, requireMemberPassword());
    await cvPage.goto();

    await expect(cvPage.jdTextarea).toBeVisible();
    await expect(cvPage.submitButton).toBeDisabled();
  });

  test('E2E-02: Upload PDF + JD navigates to /check-cv/run and renders evaluation results & jobs', async ({
    page,
  }) => {
    const cvPage = new CvCheckPage(page, MEMBER_BASE_URL);
    await cvPage.login(MEMBER_EMAIL, requireMemberPassword());
    await cvPage.goto();

    await page.route('**/api/v1/cv-check', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify(MOCK_REPORT),
      }),
    );
    await page.route('**/api/v1/cv-check/jobs', (route) =>
      route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: JSON.stringify(MOCK_JOBS),
      }),
    );

    await cvPage.uploadPdf('candidate_cv.pdf', sampleCvPdf());
    await cvPage.fillJobDescription('Senior Java Backend Engineer with Spring Boot and PostgreSQL.');
    await cvPage.submit();

    await expect(page).toHaveURL(/\/check-cv\/run/);
    await expect(cvPage.scoreNumber).toContainText('88', { timeout: 15000 });
  });

  test('E2E-03: Invalid JD (422 cv-invalid-jd) displays JD warning without blaming the PDF', async ({
    page,
  }) => {
    const cvPage = new CvCheckPage(page, MEMBER_BASE_URL);
    await cvPage.login(MEMBER_EMAIL, requireMemberPassword());
    await cvPage.goto();

    await page.route('**/api/v1/cv-check', (route) =>
      route.fulfill({
        status: 422,
        contentType: 'application/problem+json',
        body: JSON.stringify({
          title: 'Unprocessable Entity',
          status: 422,
          detail: 'cv-invalid-jd',
        }),
      }),
    );

    await cvPage.uploadPdf('candidate_cv.pdf', sampleCvPdf());
    await cvPage.fillJobDescription('lam game thu lien quan');
    await cvPage.submit();

    await expect(cvPage.errorBanner).toBeVisible({ timeout: 10000 });
    await expect(cvPage.errorBanner).toContainText(/JD|mô tả công việc|Job Description/i);
  });
});
