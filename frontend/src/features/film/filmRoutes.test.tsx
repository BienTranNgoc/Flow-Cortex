import { setToken } from '@flow-cortex/api-client';
import { render, screen } from '@testing-library/react';
import { App } from '../../App';
import { stubApi } from '../../test/fakeApi';
import { film, FILM_PATH } from './filmTestKit';

describe('the addresses of the film studio', () => {
  beforeEach(() => {
    // The app reports the reads this test does not answer.
    vi.spyOn(console, 'error').mockImplementation(() => {});
    setToken('t', true);
  });
  afterEach(() => {
    setToken(null);
    window.history.pushState({}, '', '/');
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  function open(url: string) {
    const calls = stubApi({
      'GET /api/v1/auth/me': {
        status: 200,
        body: { id: 'u1', email: 'member1@flowcortex.dev', name: 'Member One', role: 'MEMBER' },
      },
      'GET /api/v1/notifications/unread-count': { status: 200, body: { unreadCount: 0 } },
      'GET /api/v1/features': { status: 200, body: { filmStudio: true } },
      [`GET ${FILM_PATH}`]: { status: 200, body: film() },
    });
    window.history.pushState({}, '', url);
    render(<App />);
    return calls;
  }

  it.each([
    ['/films', 'What story do you want to tell today?', false],
    ['/films/f1', 'Ngọn đèn bến sông', true],
  ])('opens %s under its own heading', async (url, name, reads) => {
    const calls = open(url);

    expect(
      await screen.findByRole('heading', { level: 1, name }, { timeout: 5000 }),
    ).toBeInTheDocument();
    expect(calls.some((call) => call.path === FILM_PATH)).toBe(reads);
  });
});
