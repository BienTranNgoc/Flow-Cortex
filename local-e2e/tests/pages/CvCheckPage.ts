import { expect, type Locator, type Page } from '@playwright/test';

export class CvCheckPage {
  readonly page: Page;
  readonly baseUrl: string;
  readonly fileInput: Locator;
  readonly pdfInfo: Locator;
  readonly jdTextarea: Locator;
  readonly submitButton: Locator;
  readonly errorBanner: Locator;
  readonly scoreNumber: Locator;

  constructor(page: Page, baseUrl: string) {
    this.page = page;
    this.baseUrl = baseUrl;
    this.fileInput = page.locator('input[type="file"][accept*="pdf"]');
    this.pdfInfo = page.locator('.cv-check-pdf-info-left');
    this.jdTextarea = page.locator('textarea.cv-check-jd-textarea');
    this.submitButton = page.locator('button.cv-check-submit-btn');
    this.errorBanner = page.locator('.cv-check-error, [role="alert"]').first();
    this.scoreNumber = page.locator('.cv-check-score-number');
  }

  async login(email: string, password: string): Promise<void> {
    await this.page.goto(`${this.baseUrl}/login`, { waitUntil: 'domcontentloaded' });
    await this.page.locator('#login-email').fill(email);
    await this.page.locator('#login-password').fill(password);
    await this.page.locator('button[type="submit"]').click();
    await this.page.waitForURL((url) => !url.pathname.startsWith('/login'), { timeout: 10000 });
  }

  async goto(): Promise<void> {
    await this.page.goto(`${this.baseUrl}/check-cv`, { waitUntil: 'domcontentloaded' });
    await this.submitButton.waitFor({ state: 'visible', timeout: 10000 });
  }

  async uploadPdf(name: string, buffer: Buffer): Promise<void> {
    await this.fileInput.setInputFiles({
      name,
      mimeType: 'application/pdf',
      buffer,
    });
    await expect(this.pdfInfo).toContainText(name);
  }

  async fillJobDescription(jd: string): Promise<void> {
    await this.jdTextarea.fill(jd);
  }

  async submit(): Promise<void> {
    await expect(this.submitButton).toBeEnabled();
    await this.submitButton.click();
  }
}
