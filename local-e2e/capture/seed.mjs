// Fills a running dev-profile stack with sample data and writes the detail routes to capture.
//
//   node capture/seed.mjs <dir>    -> <dir>/extra-routes.json
//
// Env: API_URL (default http://localhost:8080). Stops at the first refused request.
import { randomUUID } from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { setTimeout as sleep } from 'node:timers/promises';
import { MEMBER } from './accounts.mjs';

const API = `${process.env.API_URL || 'http://localhost:8080'}/api/v1`;
const PARALLEL = 4;
const MAX_ATTEMPTS = 4;
const RUN_TIMEOUT_MS = 120_000;
const LONG_NAME =
  'Lồng tiếng và phụ đề song ngữ cho loạt video giới thiệu xưởng gốm Bát Tràng mùa lễ hội cuối năm, bản dành cho điện thoại';

const outDir = process.argv[2];
if (!outDir) {
  console.error('usage: node capture/seed.mjs <dir>');
  process.exit(2);
}

let token;

async function call(method, route, body) {
  const headers = { 'Accept-Language': 'vi' };
  if (token) headers.Authorization = `Bearer ${token}`;
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  if (method === 'POST') headers['Idempotency-Key'] = randomUUID();
  for (let attempt = 1; ; attempt += 1) {
    const response = await fetch(API + route, {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
      signal: AbortSignal.timeout(30_000),
    });
    const text = await response.text();
    if (response.ok) return text ? JSON.parse(text) : null;
    if (response.status !== 429 || attempt === MAX_ATTEMPTS) {
      throw new Error(`${method} ${route} answered ${response.status}: ${text.slice(0, 300)}`);
    }
    const wait = Math.min(Number(response.headers.get('retry-after')) || 5, 60);
    console.log(`${method} ${route} is rate limited, retrying in ${wait} s`);
    await sleep(wait * 1000);
  }
}

async function many(label, count, create) {
  const created = new Array(count);
  let next = 0;
  const worker = async () => {
    while (next < count) {
      const index = next;
      next += 1;
      created[index] = await create(index);
    }
  };
  await Promise.all(Array.from({ length: PARALLEL }, worker));
  console.log(`${label}: ${count}`);
  return created;
}

async function waitFor(route, expected) {
  const deadline = Date.now() + RUN_TIMEOUT_MS;
  for (;;) {
    const { status } = await call('GET', route);
    if (status === expected) return;
    if (status !== 'running') throw new Error(`${route} is ${status}, expected ${expected}`);
    if (Date.now() > deadline) throw new Error(`${route} is still running, expected ${expected}`);
    await sleep(500);
  }
}

const session = await call('POST', '/auth/login', {
  email: MEMBER.email,
  password: MEMBER.password,
});
token = session.accessToken;
if (!token) throw new Error(`sign-in as ${MEMBER.email} returned no access token`);
const memberId = JSON.parse(Buffer.from(token.split('.')[1], 'base64url').toString()).sub;

await call('POST', '/onboarding/progress', { step: 'done', finished: true });
await call('POST', '/onboarding/quiz', { skipped: true, finished: true });

const workflows = await call('GET', '/workflows');
const demo = (prefix) => {
  const found = workflows.find((workflow) => workflow.name.startsWith(prefix));
  if (!found) throw new Error(`no "${prefix}" workflow: is the backend on the dev profile?`);
  return found.id;
};
const echo = demo('Echo Demo');
const failing = demo('Failing Demo');

const drafts = await many('workflows', 45, (i) =>
  call('POST', '/workflows', { name: i % 9 === 0 ? LONG_NAME : `Quy trình mẫu số ${i + 1}` }),
);

const KINDS = ['brand', 'product', 'character', 'voice'];
const entities = await many('entities', 40, (i) =>
  call('POST', '/entities', {
    kind: KINDS[i % KINDS.length],
    name: i % 8 === 0 ? LONG_NAME.slice(0, 110) : `Thực thể mẫu ${i + 1}`,
    fields: {},
    tags: Array.from({ length: i % 7 }, (_, tag) => `nhãn-${tag}`),
  }),
);

await many('drive items', 50, (i) =>
  call('POST', '/drive/items', {
    name: i % 10 === 0 ? LONG_NAME : `Ghi chú ${i + 1}`,
    contentType: 'text',
    semanticRole: 'brand_voice_text',
    textValue: 'Xưởng gốm mở cửa từ tám giờ sáng. '.repeat(1 + (i % 12)),
  }),
);

const isFailing = (i) => i % 5 === 0;
const runs = await many('runs', 60, (i) =>
  call('POST', `/workflows/${isFailing(i) ? failing : echo}/runs`, {
    input: `Lượt chạy số ${i + 1}: ${LONG_NAME}`,
  }),
);

const batch = await call('POST', `/workflows/${echo}/batches`, {
  name: 'Lô nội dung mẫu',
  rows: Array.from({ length: 6 }, (_, i) => `Dòng nội dung mẫu số ${i + 1}`),
});

// A review step whose input has the shape of a dubbing translation, so its editor is on screen.
const review = await call('POST', '/workflows', { name: 'Kiểm tra duyệt lồng tiếng' });
await call('POST', `/workflows/${review.id}/steps`, { type: 'echo', name: 'Bản dịch' });
await call('POST', `/workflows/${review.id}/steps`, {
  type: 'APPROVAL_CHECKPOINT',
  name: 'Duyệt bản dịch',
});
const segments = Array.from({ length: 12 }, (_, i) => ({
  index: i,
  startMs: i * 4000 + 300,
  endMs: i * 4000 + 3700,
  zh: '这只杯子，从一团泥开始。',
  vi: 'Chiếc cốc này bắt đầu từ một cục đất.',
}));
const reviewRun = await call('POST', `/workflows/${review.id}/runs`, {
  input: JSON.stringify({ segments }),
});

const support = await call('POST', '/support/requests', {
  type: 'workflow',
  subject: 'Bản lồng tiếng bị lệch so với hình',
  description:
    'Đoạn giữa video mẫu có tiếng chậm hơn hình khoảng một giây. Nhờ đội hỗ trợ kiểm tra giúp.',
});

for (const [i, run] of runs.entries()) {
  await waitFor(`/runs/${run.id}`, isFailing(i) ? 'error' : 'completed');
}
await waitFor(`/runs/${reviewRun.id}`, 'waiting_approval');
// A batch starts its rows one after another; captured halfway, the run lists would keep growing.
await waitFor(`/batches/${batch.id}`, 'completed');
console.log('every run reached its state');

const member = [
  { name: 'workflow-detail', path: `/workflows/${echo}` },
  { name: 'workflow-builder-empty', path: `/workflows/${drafts[1].id}/edit` },
  { name: 'workflow-builder-steps', path: `/workflows/${review.id}/edit` },
  { name: 'run-completed', path: `/workflows/${echo}/runs/${runs[1].id}` },
  { name: 'run-failed', path: `/workflows/${failing}/runs/${runs[0].id}` },
  { name: 'run-waiting-approval', path: `/workflows/${review.id}/runs/${reviewRun.id}` },
  { name: 'batch-detail', path: `/runs/batches/${batch.id}` },
  { name: 'entity-detail', path: `/entities/${entities[0].id}` },
  { name: 'entity-edit', path: `/entities/${entities[0].id}/edit` },
];
const admin = [
  { name: 'workflow-detail', path: `/workflows/${echo}` },
  { name: 'run-detail', path: `/runs/${runs[0].id}` },
  { name: 'user-detail', path: `/users/${memberId}` },
  { name: 'member-credits', path: `/credits/${memberId}` },
  { name: 'support-request-detail', path: `/support/requests/${support.number}` },
];

// Optional: there is no model, so the answer fails, and a backend may refuse to open the chat at all.
try {
  const chat = await call('POST', '/chat/conversations', {
    title: 'Ý tưởng video xưởng gốm',
    firstMessage: { text: 'Gợi ý ba ý tưởng video ngắn giới thiệu xưởng gốm.' },
  });
  member.push({ name: 'chat-conversation', path: `/chat/${chat.id}` });
} catch (error) {
  console.log(`no chat conversation to capture: ${error.message}`);
}

fs.mkdirSync(outDir, { recursive: true });
const file = path.join(outDir, 'extra-routes.json');
// Both captures show the pages as of this moment, so relative times read the same.
const now = new Date().toISOString();
fs.writeFileSync(file, `${JSON.stringify({ now, member, admin }, null, 2)}\n`);
console.log(`wrote ${member.length + admin.length} detail routes to ${file}`);
