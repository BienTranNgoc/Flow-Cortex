// Screenshots every member and admin screen at three widths, light and dark, and probes each view.
//
//   node capture/capture.mjs <out-dir> [extra-routes.json]
//
// Writes <slug>-<width>-<theme>.jpg and results.json. Needs a stack seeded by seed.mjs, which also
// writes the extra routes. Env: PLAYWRIGHT_BASE_URL, PLAYWRIGHT_ADMIN_URL and the E2E_* accounts.
// Exits non-zero when a sign-in fails or a route does not load; probe findings never fail it.
import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { chromium } from '@playwright/test';
import { ADMIN, MEMBER } from './accounts.mjs';
import { CV_FILE, JOB_DESCRIPTION, JOBS, REPORT } from './cv-check-samples.mjs';
import { probe } from './probe.mjs';

const MEMBER_URL = process.env.PLAYWRIGHT_BASE_URL || 'http://localhost:5173';
const ADMIN_URL = process.env.PLAYWRIGHT_ADMIN_URL || 'http://localhost:5174';
const VIEWPORTS = [
  { width: 1440, height: 900 },
  { width: 768, height: 1024 },
  { width: 390, height: 844 },
];
const THEMES = ['light', 'dark'];
const TOTP_STEP_MS = 30_000;
const TOTP_ATTEMPTS = 3;

const PUBLIC_ROUTES = [
  '/login',
  '/register',
  '/confirm-email',
  '/set-password',
  '/forgot-password',
  '/reset-password',
  '/email/unsubscribe/sample',
  '/legal',
  '/legal/privacy',
  '/legal/privacy/history',
];
const MEMBER_ROUTES = [
  '/',
  '/workflows',
  '/runs',
  '/runs/schedules',
  '/runs/batches',
  '/assets',
  '/assets?tab=history',
  '/entities',
  '/entities/new',
  '/wording-memory',
  '/trash',
  '/explore',
  '/community',
  '/check-cv',
  '/integrations',
  '/chat',
  '/chat/history',
  '/chat/memory',
  '/chat/profile',
  '/pricing',
  '/billing/plans',
  '/billing/topups',
  '/billing/credits',
  '/billing/profiles',
  '/billing/transactions',
  '/builder/dashboard',
  '/notifications',
  '/notifications/preferences',
  '/profile',
  '/docs',
  '/docs/api',
  '/docs/guides',
];
const ADMIN_ROUTES = [
  '/dashboard',
  '/workflows',
  '/runs',
  '/workflow-reports',
  '/community-reports',
  '/users',
  '/credits',
  '/providers',
  '/model-catalog',
  '/model-catalog/evaluate_cv',
  '/sms-outbox',
  '/phone-verification',
  '/settings',
  '/features',
  '/media-jobs',
  '/onboarding-sample',
  '/admin-accounts',
  '/roles',
  '/roles/new',
  '/roles/CUSTOMER_SUPPORT',
  '/audit',
  '/payment-settings',
  '/payment-reviews',
  '/support/articles',
  '/support/articles/new',
  '/support/groups',
  '/support/requests',
  '/support/settings',
  '/chat/settings',
  '/chat/usage',
  '/chat/conversations',
  '/content/documents',
  '/content/documents/dev-sample',
  '/content/media',
  '/content/trend-taxonomy',
];

if (!process.argv[2]) {
  console.error('usage: node capture/capture.mjs <out-dir> [extra-routes.json]');
  process.exit(2);
}
const outDir = path.resolve(process.argv[2]);
fs.mkdirSync(outDir, { recursive: true });
const extra = process.argv[3]
  ? JSON.parse(fs.readFileSync(process.argv[3], 'utf8'))
  : { member: [], admin: [] };

const named = (route) => ({
  path: route,
  name: route === '/' ? 'home' : route.replace(/[^a-z0-9]+/gi, '-').replace(/^-/, ''),
});

function totpCode(secret) {
  const alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567';
  const bits = [...secret.toUpperCase()]
    .map((char) => alphabet.indexOf(char))
    .filter((value) => value >= 0)
    .map((value) => value.toString(2).padStart(5, '0'))
    .join('');
  const key = Buffer.from(bits.match(/.{8}/g).map((byte) => Number.parseInt(byte, 2)));
  const counter = Buffer.alloc(8);
  counter.writeBigUInt64BE(BigInt(Math.floor(Date.now() / TOTP_STEP_MS)));
  const digest = crypto.createHmac('sha1', key).update(counter).digest();
  const code = digest.readUInt32BE(digest.at(-1) & 0x0f) & 0x7fffffff;
  return String(code % 1_000_000).padStart(6, '0');
}

const signedIn = (page, timeout) =>
  page
    .waitForURL((url) => !url.pathname.startsWith('/login'), { timeout })
    .then(() => true)
    .catch(() => false);

async function signIn(page, baseUrl, account) {
  await page.goto(`${baseUrl}/login`, { waitUntil: 'domcontentloaded' });
  await page.locator('#login-email').fill(account.email);
  await page.locator('#login-password').fill(account.password);
  await page.locator('button[type="submit"]').click();
  if (!account.totpSecret) {
    if (await signedIn(page, 20_000)) return;
  } else {
    const field = page.locator('#totp-code');
    await field.waitFor({ timeout: 20_000 });
    for (let attempt = 1; attempt <= TOTP_ATTEMPTS; attempt += 1) {
      await field.fill(totpCode(account.totpSecret));
      await page.locator('button[type="submit"]').click();
      if (await signedIn(page, 8_000)) return;
      // The server takes each code once, so a refused one needs the next 30 s window.
      if (attempt < TOTP_ATTEMPTS) await sleep(TOTP_STEP_MS - (Date.now() % TOTP_STEP_MS) + 500);
    }
  }
  const alerts = await page.locator('[role="alert"]').allInnerTexts();
  throw new Error(`sign-in as ${account.email} failed: ${alerts.join(' ') || 'no message shown'}`);
}

/** Waits until the page stops changing; a live event stream may keep the network busy for good. */
async function settle(page) {
  await page.waitForLoadState('networkidle', { timeout: 2_500 }).catch(() => {});
  const deadline = Date.now() + 6_000;
  let previous = '';
  let unchanged = 0;
  while (unchanged < 3 && Date.now() < deadline) {
    const state = await page.evaluate(() => {
      const busy = document.querySelector('[aria-busy="true"]') ? 'busy' : 'idle';
      const nodes = document.querySelectorAll('*').length;
      return `${busy} ${nodes} ${document.body.innerText.length}`;
    });
    unchanged = state === previous && state.startsWith('idle') ? unchanged + 1 : 0;
    previous = state;
    await sleep(150);
  }
}

const themeIs = (page, theme, timeout) =>
  page
    .locator(`html[data-theme="${theme}"]`)
    .waitFor({ state: 'attached', timeout })
    .then(() => true)
    .catch(() => false);

/** The app shells follow the system theme live; the sign-in pages read it only while loading. */
async function switchTheme(page, theme, canReload) {
  await page.emulateMedia({ colorScheme: theme });
  if (await themeIs(page, theme, 700)) return;
  if (canReload) {
    await page.reload({ waitUntil: 'domcontentloaded', timeout: 20_000 });
    await settle(page);
    if (await themeIs(page, theme, 1_000)) return;
  }
  throw new Error(`the page did not switch to the ${theme} theme`);
}

async function shootViews(page, record, canReload, beforeView) {
  // A select laid out before the web font arrived can keep that width: resize once with the font in.
  await page.evaluate(() => document.fonts.ready.then(() => undefined));
  await page.setViewportSize(VIEWPORTS.at(-1));
  await sleep(250);
  for (const theme of THEMES) {
    await page.setViewportSize(VIEWPORTS[0]);
    await switchTheme(page, theme, canReload);
    for (const viewport of VIEWPORTS) {
      await page.setViewportSize(viewport);
      await sleep(250);
      await beforeView?.();
      const view = `${viewport.width}-${theme}`;
      record.views[view] = await page.evaluate(probe);
      await page.screenshot({
        path: path.join(outDir, `${record.slug}-${view}.jpg`),
        type: 'jpeg',
        quality: 70,
        animations: 'disabled',
      });
    }
  }
}

const results = [];

/** Runs `open`, then captures every view; a failure is recorded and the next route goes on. */
async function shoot(page, app, route, open, { needsSession, canReload, beforeView }) {
  const slug = `${app}-${route.name}`;
  const record = { app, route: route.path, slug, views: {} };
  const pageErrors = new Set();
  const consoleErrors = new Set();
  const httpErrors = new Set();
  const onPageError = (error) => pageErrors.add(error.message.slice(0, 160));
  const onConsole = (message) => {
    if (message.type() === 'error') consoleErrors.add(message.text().slice(0, 160));
  };
  const onResponse = (response) => {
    if (response.status() < 400) return;
    const { pathname } = new URL(response.url());
    httpErrors.add(`${response.status()} ${response.request().method()} ${pathname}`);
  };
  page.on('pageerror', onPageError);
  page.on('console', onConsole);
  page.on('response', onResponse);
  try {
    await page.setViewportSize(VIEWPORTS[0]);
    await page.emulateMedia({ colorScheme: THEMES[0] });
    await open();
    const { pathname } = new URL(page.url());
    if (needsSession && pathname.startsWith('/login')) throw new Error('the session was lost');
    if (!(await page.locator('body').innerText()).trim()) throw new Error('the page is empty');
    if (pathname !== route.path.split('?')[0]) record.redirectedTo = pathname;
    await shootViews(page, record, canReload, beforeView);
  } catch (error) {
    record.fail = error.message.slice(0, 300);
  } finally {
    page.off('pageerror', onPageError);
    page.off('console', onConsole);
    page.off('response', onResponse);
  }
  record.pageErrors = [...pageErrors];
  record.consoleErrors = [...consoleErrors];
  record.httpErrors = [...httpErrors];
  results.push(record);
}

async function shootRoutes(page, app, baseUrl, routes, needsSession) {
  for (const route of routes) {
    const open = async () => {
      const response = await page.goto(baseUrl + route.path, {
        waitUntil: 'domcontentloaded',
        timeout: 20_000,
      });
      if (response && !response.ok()) throw new Error(`the page answered ${response.status()}`);
      await settle(page);
    };
    await shoot(page, app, route, open, { needsSession, canReload: true });
  }
}

const json = (status, body) => ({
  status,
  contentType: status < 400 ? 'application/json' : 'application/problem+json',
  body: JSON.stringify(body),
});

const CV_RUN_STATES = [
  // Never answered: past 1.6 s the page's own timers have reached the scoring stage.
  { name: 'running', check: null, shown: (page) => page.waitForTimeout(2_000) },
  {
    name: 'completed',
    check: json(200, REPORT),
    shown: (page) => page.getByText(REPORT.strengths[0]).first().waitFor({ timeout: 10_000 }),
  },
  {
    name: 'failed',
    check: json(502, { status: 502, detail: 'cv-check-unavailable' }),
    shown: (page) => page.locator('main [role="alert"]').first().waitFor({ timeout: 10_000 }),
  },
];

/** The run view keeps its input in memory, so it opens through the form and must not be reloaded. */
async function shootCvRuns(page) {
  for (const state of CV_RUN_STATES) {
    const open = async () => {
      await page.route('**/api/v1/cv-check', (route) => state.check && route.fulfill(state.check));
      await page.route('**/api/v1/cv-check/jobs', (route) => route.fulfill(json(200, JOBS)));
      await page.goto(`${MEMBER_URL}/check-cv`, { waitUntil: 'domcontentloaded', timeout: 20_000 });
      await settle(page);
      await page.locator('main input[type="file"]').setInputFiles(CV_FILE);
      await page.locator('main textarea').fill(JOB_DESCRIPTION);
      await page.locator('main').getByRole('button', { name: /^(Đánh giá|Evaluate)/ }).click();
      await page.waitForURL('**/check-cv/run', { timeout: 10_000 });
      await state.shown(page);
      await settle(page);
    };
    const route = { path: '/check-cv/run', name: `check-cv-run-${state.name}` };
    await shoot(page, 'member', route, open, { needsSession: true, canReload: false });
    await page.unrouteAll({ behavior: 'ignoreErrors' });
  }
}

/** Two seconds of moving shapes, recorded by the browser itself: the seed has no video to upload. */
async function sampleClip(page) {
  const base64 = await page.evaluate(async () => {
    const canvas = Object.assign(document.createElement('canvas'), { width: 360, height: 480 });
    const pen = canvas.getContext('2d');
    const recorder = new MediaRecorder(canvas.captureStream(12), { mimeType: 'video/webm' });
    const parts = [];
    recorder.ondataavailable = (event) => parts.push(event.data);
    const stopped = new Promise((resolve) => (recorder.onstop = resolve));
    recorder.start();
    for (let frame = 0; frame < 24; frame += 1) {
      pen.fillStyle = '#7d8f7f';
      pen.fillRect(0, 0, 360, 480);
      pen.fillStyle = '#b8714f';
      pen.fillRect(120, 180 + frame, 120, 180);
      await new Promise((resolve) => setTimeout(resolve, 80));
    }
    recorder.stop();
    await stopped;
    const bytes = new Uint8Array(await new Blob(parts).arrayBuffer());
    return btoa(Array.from(bytes, (byte) => String.fromCharCode(byte)).join(''));
  });
  return Buffer.from(base64, 'base64');
}

/** The dubbing review as it is with an uploaded video, on a line of the video and with one edit. */
async function shootDubReview(page) {
  const review = extra.member.find((route) => route.name === 'run-waiting-approval');
  if (!review) return;
  const clip = await sampleClip(page);
  const clipUrl = `${MEMBER_URL}/capture-sample.webm`;
  const input = {
    bindingKey: 'video',
    kind: 'video',
    mimeType: 'video/webm',
    url: clipUrl,
    expiresAt: '2999-01-01T00:00:00Z',
  };
  // A player can move in a video only when the server answers byte ranges.
  await page.route(clipUrl, (route) => {
    const asked = /^bytes=(\d+)-(\d*)$/.exec(route.request().headers().range ?? '');
    const from = asked ? Number(asked[1]) : 0;
    const to = asked?.[2] ? Math.min(Number(asked[2]), clip.length - 1) : clip.length - 1;
    return route.fulfill({
      status: asked ? 206 : 200,
      contentType: 'video/webm',
      headers: {
        'accept-ranges': 'bytes',
        ...(asked && { 'content-range': `bytes ${from}-${to}/${clip.length}` }),
      },
      body: clip.subarray(from, to + 1),
    });
  });
  await page.route('**/api/v1/runs/*/inputs', (route) => route.fulfill(json(200, [input])));
  const lines = page.locator('.dub-segment textarea');
  const open = async () => {
    await page.goto(MEMBER_URL + review.path, { waitUntil: 'domcontentloaded', timeout: 20_000 });
    await settle(page);
    await lines.nth(1).fill('Đất được nhào thật đều tay để không còn sót lại một bọt khí nào bên trong.');
  };
  // The run page builds the review anew when its width changes, and the chosen line goes with it.
  const beforeView = async () => {
    await lines.nth(1).focus();
    await lines.first().focus();
    await settle(page);
  };
  const route = { path: review.path, name: 'run-waiting-approval-video' };
  await shoot(page, 'member', route, open, { needsSession: true, canReload: false, beforeView });
  // The kept edit must not reach the plain capture of the same review.
  await page.evaluate(() => {
    for (const key of Object.keys(sessionStorage)) {
      if (key.startsWith('flow-cortex:dub-draft:')) sessionStorage.removeItem(key);
    }
  });
  await page.unrouteAll({ behavior: 'ignoreErrors' });
}

const browser = await chromium.launch();

async function withPage(work) {
  const context = await browser.newContext({
    locale: 'vi-VN',
    timezoneId: 'Asia/Ho_Chi_Minh',
    colorScheme: 'light',
    reducedMotion: 'reduce',
    viewport: VIEWPORTS[0],
  });
  if (extra.now) await context.clock.setFixedTime(extra.now);
  // Left unanswered: every page load opens a stream, the server allows five per person and frees a
  // closed one late, so a fast walk through the pages would show its "too many requests" notice.
  await context.route('**/api/v1/realtime/stream?*', () => {});
  try {
    return await work(await context.newPage());
  } finally {
    await context.close();
  }
}

const memberRoutes = [...MEMBER_ROUTES.map(named), ...extra.member];
const half = (index) => memberRoutes.filter((_, position) => position % 2 === index);
const started = Date.now();
const jobs = await Promise.allSettled([
  withPage(async (page) => {
    await shootRoutes(page, 'member', MEMBER_URL, PUBLIC_ROUTES.map(named), false);
    await shootRoutes(page, 'admin', ADMIN_URL, [named('/login')], false);
  }),
  withPage(async (page) => {
    await signIn(page, MEMBER_URL, MEMBER);
    await shootRoutes(page, 'member', MEMBER_URL, half(0), true);
  }),
  withPage(async (page) => {
    await signIn(page, MEMBER_URL, MEMBER);
    await shootCvRuns(page);
    await shootDubReview(page);
    await shootRoutes(page, 'member', MEMBER_URL, half(1), true);
  }),
  withPage(async (page) => {
    await signIn(page, ADMIN_URL, ADMIN);
    await shootRoutes(page, 'admin', ADMIN_URL, [...ADMIN_ROUTES.map(named), ...extra.admin], true);
  }),
]);
await browser.close();

results.sort((a, b) => a.slug.localeCompare(b.slug));
fs.writeFileSync(path.join(outDir, 'results.json'), `${JSON.stringify(results, null, 1)}\n`);

const stopped = jobs.filter((job) => job.status === 'rejected');
const failed = results.filter((record) => record.fail);
for (const job of stopped) console.log(`STOPPED ${job.reason.message}`);
for (const record of failed) console.log(`FAILED ${record.slug}: ${record.fail}`);
// Told apart from a failure: some routes only forward, but a page switched off also ends up here.
for (const record of results.filter((entry) => entry.redirectedTo)) {
  console.log(`REDIRECTED ${record.slug}: ${record.route} -> ${record.redirectedTo}`);
}
const seconds = Math.round((Date.now() - started) / 1000);
console.log(`${results.length - failed.length} of ${results.length} routes captured in ${seconds} s`);
process.exit(stopped.length || failed.length ? 1 : 0);
