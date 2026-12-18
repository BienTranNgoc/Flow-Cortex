import http from 'k6/http';
import { check, group, sleep } from 'k6';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const MEMBER_EMAIL = __ENV.MEMBER_EMAIL || 'member1@flowcortex.dev';
const MEMBER_PASSWORD = __ENV.MEMBER_PASSWORD;

export const options = {
  stages: [
    { duration: '10s', target: 10 },
    { duration: '20s', target: 30 },
    { duration: '15s', target: 30 },
    { duration: '10s', target: 0 },
  ],
  thresholds: {
    http_req_duration: ['p(95)<800'],
    http_req_failed: ['rate<0.05'],
  },
};

export function setup() {
  if (!MEMBER_PASSWORD) {
    throw new Error('MEMBER_PASSWORD environment variable is required');
  }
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

  sleep(1);
}
