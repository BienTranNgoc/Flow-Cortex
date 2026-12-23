import { authHeaders, unwrap } from './client';
import { setClientId } from './clientId';
import { downloadFile } from './customFetch';
import { ensureSession } from './session';
import { completeTotpSignIn, enableTotp, login, logout, me } from './generated/flowCortexApi';
import { subscribeNetworkSignals, type NetworkSignal } from './networkSignals';
import { getToken, setToken } from './tokenStore';
import { setLocaleProvider } from './locale';

const PERSISTENT_KEY = 'flowcortex.auth.token';
const SESSION_KEY = 'flowcortex.auth.sessionToken';

/** An unsigned JWT carrying `sub`; the client only reads the payload. */
const jwt = (sub: string, issuedAt = 1) => `h.${btoa(JSON.stringify({ sub, iat: issuedAt }))}.sig`;
const OLD = jwt('member-a', 1);
const NEW = jwt('member-a', 2);
const OTHER = jwt('member-b');

interface Call {
  path: string;
  method: string;
  authorization: string | null;
  client: string | null;
  language: string | null;
}

/** Stubs `fetch`; `answer` decides each reply from the request path and the bearer it carried. */
function stubFetch(answer: (call: Call) => Response | Promise<Response>): Call[] {
  const calls: Call[] = [];
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: string, init?: RequestInit) => {
      const call: Call = {
        path: input.split('?')[0] ?? input,
        method: init?.method ?? 'GET',
        authorization: new Headers(init?.headers).get('Authorization'),
        client: new Headers(init?.headers).get('X-FlowCortex-Client'),
        language: new Headers(init?.headers).get('Accept-Language'),
      };
      calls.push(call);
      return answer(call);
    }),
  );
  return calls;
}

const json = (status: number, body: unknown) => new Response(JSON.stringify(body), { status });
const refreshCalls = (calls: Call[]) => calls.filter((c) => c.path === '/api/v1/auth/refresh');

describe('customFetch', () => {
  afterEach(() => {
    setToken(null);
    window.localStorage.clear();
    window.sessionStorage.clear();
    vi.unstubAllGlobals();
  });

  it('refreshes once for parallel 401s and replays every failed request with the new token', async () => {
    setToken(OLD, true);
    const calls = stubFetch((call) => {
      if (call.path === '/api/v1/auth/refresh') return json(200, { accessToken: NEW, expiresIn: 900 });
      return call.authorization === `Bearer ${NEW}` ? json(200, { id: 'u1' }) : json(401, { status: 401 });
    });

    const results = await Promise.all([
      unwrap(me(authHeaders())),
      unwrap(me(authHeaders())),
    ]);

    expect(results).toEqual([{ id: 'u1' }, { id: 'u1' }]);
    expect(refreshCalls(calls)).toHaveLength(1);
    expect(calls.filter((c) => c.authorization === `Bearer ${NEW}`)).toHaveLength(2);
    expect(getToken()).toBe(NEW);
  });

  it('keeps the persistence the user chose when it stores the refreshed token', async () => {
    setToken(OLD, false);
    stubFetch((call) =>
      call.path === '/api/v1/auth/refresh'
        ? json(200, { accessToken: NEW, expiresIn: 900 })
        : call.authorization === `Bearer ${NEW}`
          ? json(200, {})
          : json(401, {}),
    );

    await unwrap(me(authHeaders()));

    expect(window.sessionStorage.getItem(SESSION_KEY)).toBe(NEW);
    expect(window.localStorage.getItem(PERSISTENT_KEY)).toBeNull();
  });

  it('clears the token and surfaces the 401 when the refresh fails, without refreshing again', async () => {
    setToken(OLD, true);
    const calls = stubFetch(() => json(401, { status: 401 }));

    await expect(unwrap(me(authHeaders()))).rejects.toMatchObject({ status: 401 });

    expect(refreshCalls(calls)).toHaveLength(1);
    expect(calls.filter((c) => c.path === '/api/v1/auth/me')).toHaveLength(1);
    expect(getToken()).toBeNull();
  });

  it('does not refresh a second time when the replayed request is rejected again', async () => {
    setToken(OLD, true);
    const calls = stubFetch((call) =>
      call.path === '/api/v1/auth/refresh'
        ? json(200, { accessToken: NEW, expiresIn: 900 })
        : json(401, { status: 401 }),
    );

    await expect(unwrap(me(authHeaders()))).rejects.toMatchObject({ status: 401 });

    expect(refreshCalls(calls)).toHaveLength(1);
    expect(calls.filter((c) => c.path === '/api/v1/auth/me')).toHaveLength(2);
  });

  it('replays with the current token instead of refreshing when another request already renewed it', async () => {
    setToken(NEW, true);
    const calls = stubFetch((call) =>
      call.authorization === `Bearer ${NEW}` ? json(200, {}) : json(401, {}),
    );

    const late = await me({ headers: { Authorization: `Bearer ${OLD}` } });

    expect(late.status).toBe(200);
    expect(refreshCalls(calls)).toHaveLength(0);
  });

  describe('when the token to replay with is not known to be of the same account', () => {
    const sentAs = (calls: Call[]) =>
      calls.filter((c) => c.path === '/api/v1/auth/me').map((c) => c.authorization);

    it.each([
      [
        'another tab stored the token of another account',
        () => {
          setToken(OLD, true);
          window.localStorage.setItem(PERSISTENT_KEY, OTHER);
        },
      ],
      ['this tab already holds the token of another account', () => setToken(OTHER, true)],
      ['the refresh cookie belongs to another account', () => setToken(OLD, true)],
    ])('sends the request once and signs out: %s', async (_name, takeOver) => {
      takeOver();
      const calls = stubFetch((call) => {
        if (call.path === '/api/v1/auth/refresh') return json(200, { accessToken: OTHER, expiresIn: 900 });
        return call.authorization === `Bearer ${OLD}` ? json(401, { status: 401 }) : json(200, {});
      });

      await expect(
        unwrap(me({ headers: { Authorization: `Bearer ${OLD}` } })),
      ).rejects.toMatchObject({ status: 401 });

      expect(sentAs(calls)).toEqual([`Bearer ${OLD}`]);
      expect(getToken()).toBeNull();
    });

    it('does not replay when the account of the tokens cannot be read', async () => {
      setToken('opaque-1', true);
      const calls = stubFetch((call) =>
        call.path === '/api/v1/auth/refresh'
          ? json(200, { accessToken: 'opaque-2', expiresIn: 900 })
          : json(401, { status: 401 }),
      );

      expect((await me(authHeaders())).status).toBe(401);

      expect(sentAs(calls)).toEqual(['Bearer opaque-1']);
    });

    it('still replays a request that was first sent without a token', async () => {
      setToken(OTHER, true);
      const calls = stubFetch((call) =>
        call.authorization === null ? json(401, { status: 401 }) : json(200, {}),
      );

      expect((await me()).status).toBe(200);

      expect(sentAs(calls)).toEqual([null, `Bearer ${OTHER}`]);
    });
  });

  it.each([
    ['login',() => login({ email: 'a@b.c', password: 'x' })],
    ['logout', () => logout()],
  ])('never refreshes after a 401 from %s', async (_name, call) => {
    const calls = stubFetch(() => json(401, { status: 401 }));

    const response = await call();

    expect(response.status).toBe(401);
    expect(calls).toHaveLength(1);
  });

  describe('client id', () => {
    afterEach(() => setClientId(null));

    const refreshingOnExpiry = (call: Call) => {
      if (call.path === '/api/v1/auth/refresh') return json(200, { accessToken: NEW, expiresIn: 900 });
      if (call.path === '/api/v1/auth/me') return call.authorization === `Bearer ${NEW}` ? json(200, {}) : json(401, {});
      return json(200, { accessToken: 'a', expiresIn: 900 });
    };

    it('marks login, refresh and logout with the configured client id and nothing else', async () => {
      setClientId('admin');
      setToken(OLD, true);
      const calls = stubFetch(refreshingOnExpiry);

      await login({ email: 'a@b.c', password: 'x' });
      await me(authHeaders());
      await logout();

      const marked = Object.fromEntries(calls.map((c) => [c.path, c.client]));
      expect(marked['/api/v1/auth/login']).toBe('admin');
      expect(marked['/api/v1/auth/refresh']).toBe('admin');
      expect(marked['/api/v1/auth/logout']).toBe('admin');
      expect(calls.filter((c) => c.path === '/api/v1/auth/me').map((c) => c.client)).toEqual([null, null]);
    });

    it('marks the code step of sign-in and the enrolment confirmation with the client id', async () => {
      setClientId('admin');
      const calls = stubFetch(refreshingOnExpiry);

      await completeTotpSignIn({ code: '123456' });
      await enableTotp({ code: '123456', stepUpProof: 'proof' });

      const marked = Object.fromEntries(calls.map((c) => [c.path, c.client]));
      expect(marked['/api/v1/auth/login/totp']).toBe('admin');
      expect(marked['/api/v1/auth/totp/enable']).toBe('admin');
    });

    it('carries the client id on both calls of the admin two-step sign-in', async () => {
      setClientId('admin');
      const calls = stubFetch((call) =>
        call.path === '/api/v1/auth/login'
          ? json(202, { totpRequired: true })
          : json(200, { accessToken: 'a', expiresIn: 900, persistent: false }),
      );

      await login({ email: 'a@b.c', password: 'x' });
      await completeTotpSignIn({ code: '123456' });

      expect(calls.map((c) => [c.path, c.client])).toEqual([
        ['/api/v1/auth/login', 'admin'],
        ['/api/v1/auth/login/totp', 'admin'],
      ]);
    });

    it('sends no client header from an app that never configured one', async () => {
      setToken(OLD, true);
      const calls = stubFetch(refreshingOnExpiry);

      await login({ email: 'a@b.c', password: 'x' });
      await me(authHeaders());
      await logout();

      expect(calls.length).toBeGreaterThan(3);
      expect(calls.every((c) => c.client === null)).toBe(true);
    });

    it('marks the bootstrap refresh made by ensureSession', async () => {
      setClientId('admin');
      const calls = stubFetch(() => json(200, { accessToken: 'boot', expiresIn: 900 }));

      await ensureSession();

      expect(refreshCalls(calls).map((c) => c.client)).toEqual(['admin']);
    });
  });

  describe('active language', () => {
    afterEach(() => setLocaleProvider(() => null));

    it('sends the provider language on the first request, the refresh and the replay', async () => {
      setLocaleProvider(() => 'en');
      setToken(OLD, true);
      const calls = stubFetch((call) => {
        if (call.path === '/api/v1/auth/refresh') return json(200, { accessToken: NEW, expiresIn: 900 });
        return call.authorization === `Bearer ${NEW}` ? json(200, {}) : json(401, {});
      });

      await unwrap(me(authHeaders()));

      expect(calls.map((c) => [c.path, c.authorization, c.language])).toEqual([
        ['/api/v1/auth/me', `Bearer ${OLD}`, 'en'],
        ['/api/v1/auth/refresh', null, 'en'],
        ['/api/v1/auth/me', `Bearer ${NEW}`, 'en'],
      ]);
    });

    it('sends no language header when the provider has none', async () => {
      setLocaleProvider(() => null);
      const calls = stubFetch(() => json(200, {}));

      await me();

      expect(calls.map((c) => c.language)).toEqual([null]);
    });
  });

  it('returns a 401 on the code step of sign-in without refreshing or replaying', async () => {
    setToken(OLD, true);
    const calls = stubFetch(() => json(401, { code: 'TOTP_CHALLENGE_INVALID' }));

    const result = await completeTotpSignIn({ code: '123456' });

    expect(result.status).toBe(401);
    expect(calls.map((c) => c.path)).toEqual(['/api/v1/auth/login/totp']);
  });

  it('reports a 429 as rate-limited with the wait the problem names, and returns it unchanged', async () => {
    stubFetch(() => json(429, { status: 429, retryAfterSeconds: 20 }));
    const signals: NetworkSignal[] = [];
    const unsubscribe = subscribeNetworkSignals((signal) => signals.push(signal));

    const response = await me();
    unsubscribe();

    expect(response.status).toBe(429);
    expect(signals).toEqual([{ type: 'rate-limited', waitSeconds: 20 }]);
  });

  it('answers a 204 with no data', async () => {
    stubFetch(() => new Response(null, { status: 204 }));

    const response = await logout();

    expect(response.status).toBe(204);
    expect(response.data).toBeUndefined();
  });
});

describe('downloadFile', () => {
  afterEach(() => {
    setToken(null);
    window.localStorage.clear();
    window.sessionStorage.clear();
    vi.unstubAllGlobals();
  });

  it('returns the blob and the file name of a 2xx answer', async () => {
    stubFetch(
      () =>
        new Response('a,b', {
          status: 200,
          headers: { 'Content-Disposition': 'attachment; filename="users-20261110-0900.csv"' },
        }),
    );

    const result = await downloadFile('/api/v1/users/export', { headers: { Accept: 'text/csv' } });

    expect(result.status).toBe(200);
    expect(result.blob?.size).toBe(3);
    expect(await result.blob?.text()).toBe('a,b');
    expect(result.fileName).toBe('users-20261110-0900.csv');
    expect(result.problem).toBeUndefined();
  });

  it('returns the parsed problem, with its code, of a non-2xx answer', async () => {
    stubFetch(() => json(422, { status: 422, code: 'user.exportTooLarge', detail: 'too many' }));

    const result = await downloadFile('/api/v1/users/export');

    expect(result.status).toBe(422);
    expect(result.blob).toBeUndefined();
    expect(result.problem).toMatchObject({ code: 'user.exportTooLarge', detail: 'too many' });
  });

  it('returns no problem when the error body is not JSON', async () => {
    stubFetch(() => new Response('<html>bad gateway</html>', { status: 502 }));

    const result = await downloadFile('/api/v1/users/export');

    expect(result).toEqual({ status: 502, problem: undefined });
  });

  it('refreshes the token once and replays the download', async () => {
    setToken(OLD, true);
    const calls = stubFetch((call) => {
      if (call.path === '/api/v1/auth/refresh') return json(200, { accessToken: NEW, expiresIn: 900 });
      return call.authorization === `Bearer ${NEW}` ? new Response('ok', { status: 200 }) : json(401, {});
    });

    const result = await downloadFile('/api/v1/users/export', authHeaders());

    expect(result.status).toBe(200);
    expect(refreshCalls(calls)).toHaveLength(1);
    expect(calls.filter((c) => c.path === '/api/v1/users/export')).toHaveLength(2);
  });
});

describe('ensureSession', () => {
  afterEach(() => {
    setToken(null);
    window.localStorage.clear();
    window.sessionStorage.clear();
    vi.unstubAllGlobals();
  });

  it('exchanges the refresh cookie for an access token when none is stored', async () => {
    const calls = stubFetch(() => json(200, { accessToken: 'boot', expiresIn: 900 }));

    await ensureSession();

    expect(getToken()).toBe('boot');
    expect(refreshCalls(calls)).toHaveLength(1);
  });

  it('does nothing when a token is already stored', async () => {
    setToken('have', true);
    const calls = stubFetch(() => json(200, { accessToken: 'boot', expiresIn: 900 }));

    await ensureSession();

    expect(calls).toHaveLength(0);
    expect(getToken()).toBe('have');
  });

  it('stays signed out after one failed attempt', async () => {
    const calls = stubFetch(() => json(401, { status: 401 }));

    await ensureSession();

    expect(getToken()).toBeNull();
    expect(calls).toHaveLength(1);
  });
});
