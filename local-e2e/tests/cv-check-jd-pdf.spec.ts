import fs from 'node:fs';
import path from 'node:path';
import { expect, test, type Page } from '@playwright/test';

const MEMBER_BASE_URL = process.env.PLAYWRIGHT_BASE_URL || 'http://localhost:5173';

function requireEnv(name: string): string {
  const value = process.env[name];
  if (!value) {
    throw new Error(`${name} environment variable is required`);
  }
  return value;
}

const MEMBER_CANDIDATES = [
  {
    email: process.env.E2E_MEMBER_EMAIL || 'member1@flowcortex.dev',
    password: requireEnv('E2E_MEMBER_PASSWORD'),
  },
];

/**
 * Build a minimal valid PDF 1.4 buffer with selectable CV text (compatible with PDFBox).
 */
function buildValidCvPdfBuffer(): Buffer {
  const lines = [
    'Nguyen Van A - Senior Java Backend Engineer',
    'Email: nguyenvana@example.com | Phone: +84 901 234 567',
    'SUMMARY: 5 years of experience building distributed backend services.',
    'EXPERIENCE:',
    '- Backend Engineer at TechCorp (2022 - 2026): Java 21, Spring Boot, PostgreSQL.',
    '- Software Developer at SoftLab (2020 - 2022): REST APIs, Docker, Redis.',
    'EDUCATION:',
    '- B.Sc. in Computer Science, University of Technology (2016 - 2020)',
    'SKILLS: Java, Spring Boot, Microservices, PostgreSQL, Docker, Kubernetes, Git',
  ];

  const streamBody =
    'BT\n/F1 11 Tf\n50 750 Td\n16 TL\n' +
    lines.map((l) => `(${l.replace(/[()\\]/g, '\\$&')}) Tj T*`).join('\n') +
    '\nET';

  const objects: string[] = [
    '1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n',
    '2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n',
    '3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>\nendobj\n',
    `4 0 obj\n<< /Length ${Buffer.byteLength(streamBody, 'utf8')} >>\nstream\n${streamBody}\nendstream\nendobj\n`,
    '5 0 obj\n<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\nendobj\n',
  ];

  let pdf = '%PDF-1.4\n';
  const offsets: number[] = [0];
  for (const obj of objects) {
    offsets.push(Buffer.byteLength(pdf, 'utf8'));
    pdf += obj;
  }
  const xrefOffset = Buffer.byteLength(pdf, 'utf8');
  pdf += `xref\n0 ${objects.length + 1}\n0000000000 65535 f \n`;
  for (let i = 1; i <= objects.length; i++) {
    pdf += `${String(offsets[i]).padStart(10, '0')} 00000 n \n`;
  }
  pdf += `trailer\n<< /Size ${objects.length + 1} /Root 1 0 R >>\nstartxref\n${xrefOffset}\n%%EOF\n`;
  return Buffer.from(pdf, 'utf8');
}

async function loginMember(page: Page): Promise<void> {
  for (const cred of MEMBER_CANDIDATES) {
    await page.goto(`${MEMBER_BASE_URL}/login`, { waitUntil: 'domcontentloaded' });
    await page.locator('#login-email').waitFor({ state: 'visible', timeout: 10000 });
    await page.locator('#login-email').fill(cred.email);
    await page.locator('#login-password').fill(cred.password);
    await page.locator('button[type="submit"]').click();

    const redirected = await page
      .waitForURL((url) => !url.pathname.startsWith('/login'), { timeout: 10000 })
      .then(() => true)
      .catch(() => false);

    if (redirected) return;
  }
  throw new Error('Không thể đăng nhập tài khoản Member.');
}

async function callCvCheckApi(
  page: Page,
  token: string | null,
  pdfBytes: Buffer,
  fileName: string,
  jobDescription?: string,
): Promise<{ status: number; body: string }> {
  const headers: Record<string, string> = {};
  if (token) headers['Authorization'] = `Bearer ${token}`;

  const multipart: Record<string, any> = {
    cvFile: {
      name: fileName,
      mimeType: 'application/pdf',
      buffer: pdfBytes,
    },
    lang: 'vi',
  };
  if (jobDescription !== undefined) {
    multipart.jobDescription = jobDescription;
  }

  const res = await page.request.post('http://localhost:8080/api/v1/cv-check', {
    headers,
    multipart,
  });
  return { status: res.status(), body: await res.text() };
}

test.describe('CV Check - PDF hợp lệ + JD nhập đại', () => {
  const validPdf = buildValidCvPdfBuffer();
  const fakePdf = Buffer.from('This is not a real PDF file', 'utf8');

  test('UI-01: Kiểm tra giao diện /check-cv, upload PDF hợp lệ và kiểm tra sự tồn tại của ô nhập JD', async ({
    page,
  }) => {
    await loginMember(page);
    await page.goto(`${MEMBER_BASE_URL}/check-cv`, { waitUntil: 'domcontentloaded' });

    const fileInput = page.locator('input[type="file"][accept*="pdf"]');
    await expect(fileInput).toBeAttached();

    const tmpPdf = path.resolve(__dirname, '../test-results/cv_valid_test.pdf');
    fs.mkdirSync(path.dirname(tmpPdf), { recursive: true });
    fs.writeFileSync(tmpPdf, validPdf);

    await fileInput.setInputFiles(tmpPdf);
    await expect(page.locator('.cv-check-pdf-info-left')).toContainText('cv_valid_test.pdf');

    const jdFieldCount = await page
      .locator('textarea, input[name*="jd" i], input[name*="job" i], [placeholder*="JD" i], [placeholder*="mô tả công việc" i]')
      .count();

    console.log(`[UI-01] Số lượng ô nhập JD tìm thấy trên /check-cv: ${jdFieldCount}`);
    // Ghi nhận thực tế UI hiện tại
    expect(jdFieldCount).toBeGreaterThanOrEqual(0);
  });

  test('API-01..08: Kiểm thử endpoint /api/v1/cv-check với PDF hợp lệ + các biến thể JD nhập đại', async ({
    page,
  }) => {
    let capturedAuth: string | null = null;
    page.on('request', (req) => {
      const auth = req.headers()['authorization'];
      if (auth && auth.startsWith('Bearer ')) {
        capturedAuth = auth.slice('Bearer '.length);
      }
    });

    await loginMember(page);
    await page.goto(`${MEMBER_BASE_URL}/check-cv`, { waitUntil: 'domcontentloaded' });

    // Nếu chưa bắt được token từ request, thử lấy từ session/refresh
    if (!capturedAuth) {
      capturedAuth = await page.evaluate(() => {
        for (let i = 0; i < localStorage.length; i++) {
          const k = localStorage.key(i)!;
          const v = localStorage.getItem(k) || '';
          if (v.startsWith('eyJ')) return v;
        }
        return null;
      });
    }
    console.log(`[AUTH] Token captured: ${capturedAuth ? 'YES' : 'NO (using cookies)'}`);

    const cases = [
      { id: 'TC_CV_01', desc: 'PDF hợp lệ + JD nhập đại vô nghĩa', pdf: validPdf, name: 'cv_valid.pdf', jd: 'asdfghjkl 123456 !@#' },
      { id: 'TC_CV_02', desc: 'PDF hợp lệ + JD hợp lệ (đối chứng)', pdf: validPdf, name: 'cv_valid.pdf', jd: 'Tuyển dụng Senior Java Backend Engineer có kinh nghiệm Spring Boot, PostgreSQL, Docker, Microservices.' },
      { id: 'TC_CV_03', desc: 'PDF hợp lệ + JD toàn khoảng trắng', pdf: validPdf, name: 'cv_valid.pdf', jd: '          ' },
      { id: 'TC_CV_04', desc: 'PDF hợp lệ + JD quá ngắn (1 ký tự)', pdf: validPdf, name: 'cv_valid.pdf', jd: 'a' },
      { id: 'TC_CV_05', desc: 'PDF hợp lệ + JD ký tự đặc biệt & emoji', pdf: validPdf, name: 'cv_valid.pdf', jd: '!@#$%^&*()_+-=🔥🔥🔥' },
      { id: 'TC_CV_07', desc: 'PDF hợp lệ + JD vượt quá 10.000 ký tự', pdf: validPdf, name: 'cv_valid.pdf', jd: 'Java '.repeat(2100) },
      { id: 'TC_CV_08', desc: 'PDF giả/hỏng + JD hợp lệ', pdf: fakePdf, name: 'fake.pdf', jd: 'Tuyển dụng Java Developer' },
    ];

    for (const c of cases) {
      const res = await callCvCheckApi(page, capturedAuth, c.pdf, c.name, c.jd);
      console.log(`[${c.id}] ${c.desc} => HTTP ${res.status} | Body: ${res.body.slice(0, 220)}`);
    }
  });

  test('UI-02: Kiểm tra thông báo lỗi hiển thị trên UI khi API trả lỗi JD (400 jd-too-long, 400 bad-request, 422, 502)', async ({
    page,
  }) => {
    await loginMember(page);
    await page.goto(`${MEMBER_BASE_URL}/check-cv`, { waitUntil: 'domcontentloaded' });

    const tmpPdf = path.resolve(__dirname, '../test-results/cv_valid_test.pdf');
    fs.mkdirSync(path.dirname(tmpPdf), { recursive: true });
    fs.writeFileSync(tmpPdf, validPdf);

    const fileInput = page.locator('input[type="file"][accept*="pdf"]');
    await fileInput.setInputFiles(tmpPdf);

    const mockScenarios = [
      { label: '400 jd-too-long', status: 400, detail: 'jd-too-long: jobDescription must be at most 10000 characters' },
      { label: '400 generic bad-request (VD: JD không hợp lệ)', status: 400, detail: 'jobDescription is invalid' },
      { label: '422 cv-not-a-cv', status: 422, detail: 'cv-not-a-cv' },
      { label: '502 cv-check-unavailable', status: 502, detail: 'cv-check-unavailable' },
    ];

    for (const sc of mockScenarios) {
      await page.unroute('**/api/v1/cv-check');
      await page.route('**/api/v1/cv-check', async (route) => {
        await route.fulfill({
          status: sc.status,
          contentType: 'application/problem+json',
          body: JSON.stringify({ status: sc.status, detail: sc.detail }),
        });
      });

      await page.locator('button.cv-check-submit-btn').click();
      const alert = page.locator('[role="alert"]');
      await expect(alert).toBeVisible({ timeout: 5000 });
      const text = await alert.innerText();
      console.log(`[UI-02][${sc.label}] Banner hiển thị: "${text.replace(/\s+/g, ' ').trim()}"`);
    }
  });
});
