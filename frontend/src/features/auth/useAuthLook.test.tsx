import { act, render, renderHook, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Link, MemoryRouter, Route, Routes } from 'react-router-dom';
import { stubApi, type Handler } from '../../test/fakeApi';
import { AuthLayout } from './AuthLayout';
import * as christmasArt from './looks/christmas';
import { seasonLoaders } from './looks/season';
import * as tetArt from './looks/tet';
import { AUTH_LOOK_KEY, AUTH_LOOK_TIMEOUT_MS, forgetAuthLook, useAuthLook } from './useAuthLook';

// The shared setup stands the hook down; these tests are of the real one.
vi.unmock('./useAuthLook');

const PATH = 'GET /api/v1/auth-look';
const AHEAD = '2999-01-01T00:00:00Z';
const PAST = '2000-01-01T00:00:00Z';

const answer = (look: string, endsAt: string | null = AHEAD) => ({
  status: 200,
  body: { look, endsAt },
});

const storeLook = (look: string, endsAt = AHEAD) =>
  window.localStorage.setItem(AUTH_LOOK_KEY, JSON.stringify({ look, endsAt }));

/** Lets the answered read and the art import it starts run to their end. */
const flush = () => act(() => new Promise<void>((resolve) => setTimeout(resolve, 20)));

async function settledLook(reply: Handler) {
  const calls = stubApi({ [PATH]: reply });
  const hook = renderHook(() => useAuthLook());
  await waitFor(() => expect(calls).toHaveLength(1));
  await flush();
  return hook;
}

/** A reply the test sends when it chooses. */
function heldReply() {
  let send!: (reply: ReturnType<typeof answer>) => void;
  const reply = new Promise<ReturnType<typeof answer>>((resolve) => {
    send = resolve;
  });
  return { handler: () => reply, send };
}

describe('useAuthLook', () => {
  afterEach(() => {
    forgetAuthLook();
    window.localStorage.clear();
    vi.useRealTimers();
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  it('gives the live look with its art and remembers it', async () => {
    const { result } = await settledLook(answer('christmas'));
    await waitFor(() => expect(result.current).toEqual({ look: 'christmas', art: christmasArt }));
    expect(JSON.parse(window.localStorage.getItem(AUTH_LOOK_KEY)!)).toEqual({
      look: 'christmas',
      endsAt: AHEAD,
    });
  });

  it.each([
    ['fails', { status: 500, body: { status: 500 } }],
    ['has a bad body', { status: 200, body: { look: 'tet' } }],
    ['names an unknown look', answer('halloween')],
  ])('keeps the default look when the read %s', async (_case, reply) => {
    const { result } = await settledLook(reply);
    expect(result.current).toBeNull();
  });

  it('keeps the remembered look when the read fails', async () => {
    storeLook('tet');
    const { result } = await settledLook({ status: 500, body: { status: 500 } });
    await waitFor(() => expect(result.current).toEqual({ look: 'tet', art: tetArt }));
  });

  it('ignores an answer that takes longer than the limit', async () => {
    vi.useFakeTimers();
    const held = heldReply();
    stubApi({ [PATH]: held.handler });
    const { result } = renderHook(() => useAuthLook());

    await act(() => vi.advanceTimersByTimeAsync(AUTH_LOOK_TIMEOUT_MS));
    held.send(answer('tet'));
    await act(() => vi.advanceTimersByTimeAsync(AUTH_LOOK_TIMEOUT_MS));

    expect(result.current).toBeNull();
  });

  it('keeps the default look when the art of the live look fails to load', async () => {
    vi.spyOn(seasonLoaders, 'tet').mockRejectedValue(new Error('chunk'));
    const { result } = await settledLook(answer('tet'));
    expect(result.current).toBeNull();
  });

  it('starts from the remembered look before the answer arrives', async () => {
    storeLook('christmas');
    stubApi({ [PATH]: heldReply().handler });
    const { result } = renderHook(() => useAuthLook());

    expect(result.current?.look).toBe('christmas');
    await waitFor(() => expect(result.current?.art).toBe(christmasArt));
  });

  it('does not start from a look whose end has passed', () => {
    storeLook('christmas', PAST);
    stubApi({ [PATH]: heldReply().handler });
    const { result } = renderHook(() => useAuthLook());
    expect(result.current).toBeNull();
  });

  it('lets the server answer win over the remembered look', async () => {
    storeLook('christmas');
    const { result } = await settledLook(answer('default', null));
    expect(result.current).toBeNull();
    expect(window.localStorage.getItem(AUTH_LOOK_KEY)).toBeNull();
  });

  it('reads once per page load and does not change on a later mount', async () => {
    const first = await settledLook(answer('tet'));
    await waitFor(() => expect(first.result.current?.art).toBe(tetArt));
    first.unmount();

    const calls = stubApi({ [PATH]: answer('christmas') });
    const second = renderHook(() => useAuthLook());

    expect(second.result.current?.look).toBe('tet');
    expect(calls).toHaveLength(0);
  });

  it('keeps the form usable while pending and the look across auth screens', async () => {
    const held = heldReply();
    const calls = stubApi({ [PATH]: held.handler });
    const user = userEvent.setup();
    const { container } = render(
      <MemoryRouter initialEntries={['/login']}>
        <Routes>
          <Route element={<AuthLayout />}>
            <Route
              path="/login"
              element={
                <>
                  <input aria-label="email" />
                  <Link to="/register">register</Link>
                </>
              }
            />
            <Route path="/register" element={<p>second screen</p>} />
          </Route>
        </Routes>
      </MemoryRouter>,
    );

    await user.type(screen.getByLabelText('email'), 'an@nodi.vn');
    held.send(answer('christmas'));
    await waitFor(() => expect(container.querySelector('svg.auth-stage__art')).not.toBeNull());
    expect(screen.getByLabelText('email')).toHaveValue('an@nodi.vn');

    await user.click(screen.getByRole('link', { name: 'register' }));

    expect(screen.getByText('second screen')).toBeInTheDocument();
    expect(container.querySelector('.auth-shell')).toHaveAttribute('data-look', 'christmas');
    expect(calls).toHaveLength(1);
  });
});
