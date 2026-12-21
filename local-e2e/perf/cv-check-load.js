import http from 'k6/http';
import { check, group, sleep } from 'k6';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
const MEMBER_EMAIL = __ENV.MEMBER_EMAIL || 'member1@flowcortex.dev';
const MEMBER_PASSWORD = __ENV.MEMBER_PASSWORD;

export const options = {
  stages: [
    { duration: '10s', target: 5 },
    { duration: '20s', target: 15 },
    { duration: '10s', target: 0 },
  ],
  thresholds: {
    http_req_duration: ['p(95)<800'],
    http_req_failed: ['rate<0.01'],
  },
};

export function setup() {
  if (!MEMBER_PASSWORD) {
    throw new Error('MEMBER_PASSWORD environment variable is required');
  }
  const loginRes = http.post(
    `${BASE_URL}/api/v1/auth/login`,
    JSON.stringify({ email: MEMBER_EMAIL, password: MEMBER_PASSWORD }),
    {
      headers: { 'Content-Type': 'application/json' },
      tags: { name: 'POST /api/v1/auth/login (setup)' },
    },
  );
  check(loginRes, {
    'setup login 200': (r) => r.status === 200,
    'setup login has token': (r) => Boolean(r.json('accessToken')),
  });
  return { accessToken: loginRes.json('accessToken') || '' };
}

export default function (data) {
  const authHeaders = {
    'Content-Type': 'application/json',
    Authorization: `Bearer ${data.accessToken}`,
  };

  group('CV Check - Auth Gate (401)', () => {
    const res = http.post(
      `${BASE_URL}/api/v1/cv-check`,
      JSON.stringify({ cvText: 'Sample CV', lang: 'vi' }),
      {
        headers: { 'Content-Type': 'application/json' },
        responseCallback: http.expectedStatuses(401),
        tags: { name: 'POST /api/v1/cv-check (401)' },
      },
    );
    check(res, { 'unauthenticated returns 401': (r) => r.status === 401 });
  });

  group('CV Check - Fast Validation Gate (400 / 422)', () => {
    const blankRes = http.post(
      `${BASE_URL}/api/v1/cv-check`,
      JSON.stringify({ cvText: '   ', lang: 'vi' }),
      {
        headers: authHeaders,
        responseCallback: http.expectedStatuses(400, 429),
        tags: { name: 'POST /api/v1/cv-check (blank 400)' },
      },
    );
    check(blankRes, { 'blank cvText returns 400 or 429': (r) => r.status === 400 || r.status === 429 });

    const invalidJdRes = http.post(
      `${BASE_URL}/api/v1/cv-check`,
      JSON.stringify({
        cvText:
          'Nguyen Van A\nBackend Engineer\nEmail: a@example.com | Phone: +84 912 345 678\n' +
          'EXPERIENCE: Built Spring Boot services and PostgreSQL databases for 3 years.\n' +
          'EDUCATION: B.S. Computer Science\nSKILLS: Java, Spring Boot, PostgreSQL, Docker',
        jobDescription: 'lam game thu lien quan',
        lang: 'vi',
      }),
      {
        headers: authHeaders,
        responseCallback: http.expectedStatuses(422, 429),
        tags: { name: 'POST /api/v1/cv-check (invalid-jd 422)' },
      },
    );
    check(invalidJdRes, {
      'invalid JD returns 422 or 429': (r) => r.status === 422 || r.status === 429,
    });
  });

  sleep(1);
}
