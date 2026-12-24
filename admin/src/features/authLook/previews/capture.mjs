// Captures the six preview pictures from a running member app. Run it again when a look changes:
//   npm run dev -w frontend
//   PLAYWRIGHT_PATH=<folder of an installed playwright> node admin/src/features/authLook/previews/capture.mjs http://localhost:5173
// Without PLAYWRIGHT_PATH, `playwright` is resolved as usual. No running backend is needed.
import { writeFileSync } from 'node:fs';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';

const { chromium } = createRequire(import.meta.url)(process.env.PLAYWRIGHT_PATH ?? 'playwright');
const app = process.argv[2] ?? 'http://localhost:5173';
const MAX_BYTES = 80 * 1024;
const LOOKS = ['default', 'christmas', 'tet'];
const SIZES = { desktop: { width: 1366, height: 768 }, phone: { width: 375, height: 812 } };

const json = (route, status, body) =>
  route.fulfill({ status, contentType: 'application/json', body: JSON.stringify(body) });

async function open(browser, look, viewport) {
  const context = await browser.newContext({ viewport, locale: 'vi-VN', reducedMotion: 'reduce' });
  await context.route(
    (url) => url.pathname.startsWith('/api/'),
    (route) => {
      const path = new URL(route.request().url()).pathname;
      if (path === '/api/v1/auth-look') {
        const endsAt = look === 'default' ? null : '2099-01-01T00:00:00Z';
        return json(route, 200, { look, endsAt });
      }
      if (path === '/api/v1/features') return json(route, 200, { passwordReset: true });
      return json(route, 401, { status: 401 });
    },
  );
  const page = await context.newPage();
  await page.goto(`${app}/login`, { waitUntil: 'networkidle' });
  await page
    .locator(look === 'default' ? '.auth-shell' : `.auth-shell[data-look="${look}"]`)
    .waitFor();
  await page.waitForLoadState('networkidle');
  await page.evaluate(() => document.fonts.ready);
  await page.waitForTimeout(500);
  return { context, page };
}

/** Playwright writes no WebP, so the browser re-encodes, lowering the quality until it fits. */
async function toWebp(encoder, png) {
  for (let quality = 0.9; quality > 0.2; quality -= 0.05) {
    const data = await encoder.evaluate(
      async ({ source, quality: q }) => {
        const image = new Image();
        image.src = source;
        await image.decode();
        const canvas = document.createElement('canvas');
        canvas.width = image.width;
        canvas.height = image.height;
        canvas.getContext('2d').drawImage(image, 0, 0);
        return canvas.toDataURL('image/webp', q).split(',')[1];
      },
      { source: `data:image/png;base64,${png.toString('base64')}`, quality },
    );
    const bytes = Buffer.from(data, 'base64');
    if (bytes.length < MAX_BYTES) return bytes;
  }
  throw new Error('a capture does not fit under 80 KB');
}

const browser = await chromium.launch();
try {
  const encoder = await browser.newPage();
  const warm = await open(browser, 'default', SIZES.desktop);
  await warm.context.close();
  for (const look of LOOKS) {
    for (const [size, viewport] of Object.entries(SIZES)) {
      const { context, page } = await open(browser, look, viewport);
      const bytes = await toWebp(encoder, await page.screenshot());
      writeFileSync(fileURLToPath(new URL(`./${look}-${size}.webp`, import.meta.url)), bytes);
      console.log(`${look}-${size}.webp ${Math.round(bytes.length / 1024)} KB`);
      await context.close();
    }
  }
} finally {
  await browser.close();
}
