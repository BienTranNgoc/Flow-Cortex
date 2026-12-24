import http from 'k6/http';
import { check, group, sleep } from 'k6';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const MEMBER_EMAIL = __ENV.MEMBER_EMAIL || 'member1@flowcortex.dev';
const MEMBER_PASSWORD = __ENV.MEMBER_PASSWORD || 'MemberPass123!';

export const options = {
  stages: [
    { duration: '10s', target: 10 },
    { duration: '20s', target: 30 },
    { duration: '15s', target: 30 },
    { duration: '10s', target: 0 },
  ],
  thresholds: {
    http_req_duration: ['p(95)<2000'],
    http_req_failed: ['rate<0.05'],
  },
};

export function setup() {
  const loginRes = http.post(
    `${BASE_URL}/api/v1/auth/login`,
    JSON.stringify({
      email: MEMBER_EMAIL,
      password: MEMBER_PASSWORD,
    }),
    {
      headers: { 'Content-Type': 'application/json' },
      tags: { name: 'POST /api/v1/auth/login (setup)' },
    },
  );

  check(loginRes, {
    'setup login status is 200': (r) => r.status === 200,
    'setup login has accessToken': (r) => Boolean(r.json('accessToken')),
  });

  return {
    accessToken: loginRes.json('accessToken') || '',
  };
}

export default function (data) {
  group('Health Check', () => {
    const res = http.get(`${BASE_URL}/readyz`, {
      tags: { name: 'GET /readyz' },
    });
    check(res, {
      'readyz status is 200': (r) => r.status === 200,
      'readyz status is UP': (r) => r.json('status') === 'UP',
    });
  });

  group('Auth & Profile', () => {
    if (__ITER === 0) {
      const loginRes = http.post(
        `${BASE_URL}/api/v1/auth/login`,
        JSON.stringify({
          email: MEMBER_EMAIL,
          password: MEMBER_PASSWORD,
        }),
        {
          headers: { 'Content-Type': 'application/json' },
          tags: { name: 'POST /api/v1/auth/login' },
        },
      );
      check(loginRes, {
        'login status is 200': (r) => r.status === 200,
        'login returns token': (r) => Boolean(r.json('accessToken')),
      });
    }

    const authHeaders = {
      headers: {
        Authorization: `Bearer ${data.accessToken}`,
      },
      tags: { name: 'GET /api/v1/auth/me' },
    };

    const meRes = http.get(`${BASE_URL}/api/v1/auth/me`, authHeaders);
    check(meRes, {
      'me status is 200': (r) => r.status === 200,
      'me email matches': (r) => r.json('email') === MEMBER_EMAIL,
    });

    const profileRes = http.get(`${BASE_URL}/api/v1/auth/profile`, {
      headers: {
        Authorization: `Bearer ${data.accessToken}`,
      },
      tags: { name: 'GET /api/v1/auth/profile' },
    });
    check(profileRes, {
      'profile status is 200': (r) => r.status === 200,
    });
  });

  group('Workflows', () => {
    const wfRes = http.get(`${BASE_URL}/api/v1/workflows`, {
      headers: {
        Authorization: `Bearer ${data.accessToken}`,
      },
      tags: { name: 'GET /api/v1/workflows' },
    });
    check(wfRes, {
      'workflows status is 200': (r) => r.status === 200,
      'workflows returns array': (r) => Array.isArray(r.json()),
    });
  });

  const bearer = { Authorization: `Bearer ${data.accessToken}` };

  group('Library & Entities', () => {
    const assetsRes = http.get(`${BASE_URL}/api/v1/assets`, {
      headers: bearer,
      tags: { name: 'GET /api/v1/assets' },
    });
    check(assetsRes, { 'assets status is 200': (r) => r.status === 200 });

    const entitiesRes = http.get(`${BASE_URL}/api/v1/entities`, {
      headers: bearer,
      tags: { name: 'GET /api/v1/entities' },
    });
    check(entitiesRes, { 'entities status is 200': (r) => r.status === 200 });

    const historyRes = http.get(`${BASE_URL}/api/v1/drive/memory`, {
      headers: bearer,
      tags: { name: 'GET /api/v1/drive/memory' },
    });
    check(historyRes, { 'result history status is 200': (r) => r.status === 200 });
  });

  group('Credits, Billing & Notifications', () => {
    const creditsRes = http.get(`${BASE_URL}/api/v1/credits/balance`, {
      headers: bearer,
      tags: { name: 'GET /api/v1/credits/balance' },
    });
    check(creditsRes, { 'credits balance status is 200': (r) => r.status === 200 });

    const billingRes = http.get(`${BASE_URL}/api/v1/billing/profiles`, {
      headers: bearer,
      tags: { name: 'GET /api/v1/billing/profiles' },
    });
    check(billingRes, { 'billing profiles status is 200': (r) => r.status === 200 });

    const notifRes = http.get(`${BASE_URL}/api/v1/notifications/unread-count`, {
      headers: bearer,
      tags: { name: 'GET /api/v1/notifications/unread-count' },
    });
    check(notifRes, { 'notifications unread-count status is 200': (r) => r.status === 200 });
  });

  sleep(1);
}
