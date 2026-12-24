import { setToken, type AdminAuthLook, type AuthLookPeriod } from '@flow-cortex/api-client';
import { act, fireEvent, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { reachableItems } from '../../app/shell/nav';
import { stubDialogElement } from '../../test/dialog';
import { ADMIN_ME, renderRoute, staffMe, stubApi, type Handler } from '../../test/fakeApi';
import { AuthLookPage } from './AuthLookPage';
import { readDraft, saveDraft } from './draft';
import { previewImage, type PreviewLook, type PreviewSize } from './previews';

const ME = '/api/v1/auth/me';
const SCHEDULE = '/api/v1/admin/auth-look';
const HISTORY = `${SCHEDULE}/history`;
const PERIODS = `${SCHEDULE}/periods`;

// 16:00 on 23/12/2026 in Vietnam.
const SERVER_TIME = '2026-12-23T09:00:00Z';

const XMAS: AuthLookPeriod = {
  id: 'p1',
  look: 'christmas',
  startsAt: '2026-12-23T08:30:00Z',
  endsAt: '2027-01-01T17:00:00Z',
  state: 'LIVE',
  version: 1,
  updatedBy: 'master@nodi.vn',
  updatedAt: '2026-12-23T08:30:00Z',
};
const TET: AuthLookPeriod = {
  ...XMAS,
  id: 'p2',
  look: 'tet',
  startsAt: '2027-01-24T17:00:00Z',
  endsAt: '2027-02-12T17:00:00Z',
  state: 'UPCOMING',
};

const EMPTY: AdminAuthLook = {
  serverTime: SERVER_TIME,
  live: null,
  next: null,
  periods: [],
  loginUrl: 'https://nodi.example/login',
};
const FULL: AdminAuthLook = { ...EMPTY, live: XMAS, next: TET, periods: [XMAS, TET] };

const NO_HISTORY = { items: [], page: 0, size: 20, total: 0 };
const VIEWER = staffMe('OPERATION_MANAGER', ['platform.setting.view']);

function api(view: AdminAuthLook, routes: Record<string, Handler> = {}, me: object = ADMIN_ME) {
  return stubApi({
    [`GET ${ME}`]: { status: 200, body: me },
    [`GET ${SCHEDULE}`]: { status: 200, body: view },
    [`GET ${HISTORY}`]: { status: 200, body: NO_HISTORY },
    ...routes,
  });
}

function renderPage() {
  return renderRoute('/auth-look', '/auth-look', <AuthLookPage />);
}

const button = (name: string) => screen.getByRole('button', { name });

beforeEach(() => {
  vi.stubEnv('TZ', 'Asia/Tokyo');
  setToken('admin-token-auth-look', true);
});
afterEach(() => {
  setToken(null);
  window.sessionStorage.clear();
  vi.unstubAllGlobals();
  vi.unstubAllEnvs();
});

describe('AuthLookPage', () => {
  stubDialogElement();

  it('is reachable only with the view key', () => {
    expect(reachableItems(VIEWER).map((item) => item.path)).toContain('/auth-look');
    const noAccess = staffMe('CUSTOMER_SUPPORT', ['support.ticket.view']);
    expect(reachableItems(noAccess).map((item) => item.path)).not.toContain('/auth-look');
  });

  it('has a preview picture for every look and size', () => {
    for (const look of ['default', 'christmas', 'tet'] as PreviewLook[]) {
      for (const size of ['desktop', 'phone'] as PreviewSize[]) {
        expect(previewImage(look, size)).toBeDefined();
      }
    }
  });

  it('shows the empty schedule with the three looks', async () => {
    api(EMPTY);
    renderPage();

    expect(await screen.findByText('nothing scheduled')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Christmas' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Tết' })).toBeInTheDocument();
    expect(screen.getByText(/^Nothing scheduled\./)).toBeInTheDocument();
    expect(await screen.findByText('No changes yet.')).toBeInTheDocument();
  });

  it('shows the live and coming periods in Vietnam time with their state in words', async () => {
    api(FULL);
    renderPage();

    expect(await screen.findByText('Christmas, until 01/02/2027, 00:00')).toBeInTheDocument();
    expect(screen.getByText('Default, from 01/02/2027, 00:00')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open as a visitor' })).toHaveAttribute(
      'href',
      'https://nodi.example/login',
    );
    const table = within(screen.getByRole('region', { name: 'Periods' }));
    expect(table.getByText('Coming')).toBeInTheDocument();
    expect(table.getByText('Showing now')).toBeInTheDocument();
    expect(button('Turn on Christmas now')).toBeDisabled();
  });

  it('gives a view-only admin no control that changes anything', async () => {
    api(FULL, {}, VIEWER);
    renderPage();

    expect(await screen.findByRole('button', { name: 'Preview Tết' })).toBeInTheDocument();
    expect(screen.getByText('You can view the looks but not change them.')).toBeInTheDocument();
    for (const name of [
      /turn on/i,
      /schedule/i,
      /change the end/i,
      /delete/i,
      /back to default/i,
    ]) {
      expect(screen.queryByRole('button', { name })).not.toBeInTheDocument();
    }
  });

  it('does not claim a default look when the read fails, and retries', async () => {
    let fail = true;
    api(EMPTY, {
      [`GET ${SCHEDULE}`]: () =>
        fail ? { status: 500, body: { status: 500 } } : { status: 200, body: EMPTY },
    });
    const user = userEvent.setup();
    renderPage();

    expect(await screen.findByText('Could not load the current look')).toBeInTheDocument();
    expect(screen.queryByText('Showing now:')).not.toBeInTheDocument();
    fail = false;
    await user.click(button('Retry'));
    expect(await screen.findByText('Showing now:')).toBeInTheDocument();
  });

  it('turns Tết on over a live Christmas only through the warned dialog', async () => {
    const calls = api(FULL, { [`POST ${PERIODS}`]: { status: 200, body: EMPTY } });
    const user = userEvent.setup();
    renderPage();

    await user.click(await screen.findByRole('button', { name: 'Turn on Tết now' }));
    expect(screen.getByText(/^Christmas is showing and will end/)).toBeInTheDocument();
    expect(screen.getByText(/shows from now until the end of 02\/12\/2027/)).toBeInTheDocument();
    await user.click(button('Cancel'));
    expect(calls.some((call) => call.method === 'POST')).toBe(false);

    await user.click(button('Turn on Tết now'));
    await user.click(button('Save'));
    expect(await screen.findByText(/^Saved\. Tết is showing/)).toBeInTheDocument();
    expect(calls.find((call) => call.method === 'POST')?.body).toEqual({
      look: 'tet',
      startsAt: null,
      endsAt: '2027-02-12T17:00:00.000Z',
      replaceLive: true,
    });
  });

  it('sends nothing on Enter, pressed twice or held, while a live look would end', async () => {
    const calls = api(FULL, { [`POST ${PERIODS}`]: { status: 200, body: EMPTY } });
    const user = userEvent.setup();
    renderPage();

    await user.click(await screen.findByRole('button', { name: 'Turn on Tết now' }));
    await user.click(screen.getByLabelText('End'));
    await user.keyboard('{Enter}{Enter}');
    await user.keyboard('{Enter>5/}');

    expect(screen.getByText(/^Christmas is showing and will end/)).toBeInTheDocument();
    expect(calls.some((call) => call.method === 'POST')).toBe(false);
  });

  it('sends one request for a form submitted twice', async () => {
    const calls = api(FULL, { [`POST ${PERIODS}`]: { status: 200, body: EMPTY } });
    const user = userEvent.setup();
    renderPage();

    await user.click(await screen.findByRole('button', { name: 'Turn on Tết now' }));
    const form = button('Save').closest('form')!;
    act(() => {
      fireEvent.submit(form);
      fireEvent.submit(form);
    });

    expect(await screen.findByText(/^Saved\./)).toBeInTheDocument();
    expect(calls.filter((call) => call.method === 'POST')).toHaveLength(1);
  });

  it('keeps the entered values and sends nothing when a time is wrong', async () => {
    const calls = api(EMPTY);
    const user = userEvent.setup();
    renderPage();

    await user.click(await screen.findByRole('button', { name: 'Schedule Christmas' }));
    fireEvent.change(screen.getByLabelText('End'), { target: { value: '' } });
    await user.click(button('Save'));

    expect(await screen.findByRole('alert')).toHaveTextContent('An end time is required');
    expect(screen.getByLabelText('Start')).toHaveValue('2026-12-24T00:00');
    expect(calls.some((call) => call.method === 'POST')).toBe(false);
  });

  it('names the other period on an overlap', async () => {
    api(FULL, {
      [`POST ${PERIODS}`]: {
        status: 409,
        body: { status: 409, code: 'auth_look_overlap', period: XMAS },
      },
    });
    const user = userEvent.setup();
    renderPage();

    await user.click(await screen.findByRole('button', { name: 'Schedule Tết' }));
    await user.click(button('Save'));

    expect(await screen.findByText(/^Overlaps Christmas \(until/)).toBeInTheDocument();
  });

  it('shows who changed a stale period and takes the new values', async () => {
    const newer = { ...XMAS, version: 2, endsAt: '2026-12-26T17:00:00Z' };
    const calls = api(FULL, {
      [`PUT ${PERIODS}/p1`]: {
        status: 409,
        body: { status: 409, code: 'auth_look_stale', period: newer },
      },
    });
    const user = userEvent.setup();
    renderPage();

    await user.click(await screen.findByRole('button', { name: 'Change the end of Christmas' }));
    await user.click(button('Save'));
    expect(await screen.findByRole('alert')).toHaveTextContent(
      'master@nodi.vn changed this period',
    );
    expect(button('Save')).toBeDisabled();

    await user.click(button('Load the new values'));
    expect(screen.getByLabelText('End')).toHaveValue('2026-12-27T00:00');
    await user.click(button('Save'));
    const puts = () => calls.filter((call) => call.method === 'PUT');
    await vi.waitFor(() => expect(puts()).toHaveLength(2));
    expect(puts()[1]?.body).toEqual({ endsAt: '2026-12-26T17:00:00.000Z', version: 2 });
  });

  it('does not say saved when the connection is lost', async () => {
    api(EMPTY, {
      [`POST ${PERIODS}`]: () => Promise.reject(new TypeError('Failed to fetch')),
    });
    const user = userEvent.setup();
    renderPage();

    await user.click(await screen.findByRole('button', { name: 'Turn on Christmas now' }));
    await user.click(button('Save'));

    expect(await screen.findByRole('alert')).toHaveTextContent('The save is not confirmed.');
    expect(button('Reload the status')).toBeInTheDocument();
    expect(screen.queryByText(/^Saved\./)).not.toBeInTheDocument();
  });

  it('keeps the entered times when the session ends during a save', async () => {
    api(EMPTY, {
      [`POST ${PERIODS}`]: { status: 401, body: { status: 401 } },
      'POST /api/v1/auth/refresh': { status: 401, body: { status: 401 } },
    });
    const user = userEvent.setup();
    renderPage();

    await user.click(await screen.findByRole('button', { name: 'Turn on Christmas now' }));
    await user.click(button('Save'));

    await vi.waitFor(() =>
      expect(readDraft()).toMatchObject({ mode: 'now', end: '2027-01-02T00:00' }),
    );
  });

  it('reopens a cut-off form as not saved', async () => {
    saveDraft({ mode: 'now', look: 'christmas', start: '', end: '2026-12-28T00:00' });
    api(EMPTY);
    renderPage();

    expect(await screen.findByRole('alert')).toHaveTextContent('Your session had ended.');
    expect(screen.getByLabelText('End')).toHaveValue('2026-12-28T00:00');
    expect(screen.getByText(/shows from now until the end of 12\/27\/2026/)).toBeInTheDocument();
    expect(readDraft()).toBeNull();

    fireEvent.change(screen.getByLabelText('End'), { target: { value: '2026-12-29T00:00' } });
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('changes nothing when back to default is cancelled', async () => {
    const calls = api(FULL, { [`POST ${PERIODS}/p1/end`]: { status: 200, body: EMPTY } });
    const user = userEvent.setup();
    renderPage();

    await user.click(await screen.findByRole('button', { name: 'Back to default now' }));
    await user.click(button('Cancel'));
    expect(calls.some((call) => call.method === 'POST')).toBe(false);

    await user.click(button('Back to default now'));
    await user.click(button('Stop Christmas'));
    expect(await screen.findByText('Saved. The default look is showing.')).toBeInTheDocument();
    expect(calls.find((call) => call.method === 'POST')?.body).toEqual({ version: 1 });
  });

  it('deletes a coming period with the version the admin saw', async () => {
    const calls = api(FULL, { [`DELETE ${PERIODS}/p2`]: { status: 200, body: EMPTY } });
    const user = userEvent.setup();
    renderPage();

    await user.click(await screen.findByRole('button', { name: 'Delete the Tết period' }));
    await user.click(button('Delete'));

    expect(await screen.findByText('Period deleted.')).toBeInTheDocument();
    expect(calls.find((call) => call.method === 'DELETE')?.query.get('version')).toBe('1');
  });

  it('labels a preview as not visible to visitors', async () => {
    const calls = api(EMPTY);
    const user = userEvent.setup();
    renderPage();

    await user.click(await screen.findByRole('button', { name: 'Preview Tết' }));
    expect(screen.getByText('Preview, not visible to visitors')).toBeInTheDocument();
    await user.click(button('Phone'));
    expect(
      screen.getByRole('img', { name: 'The sign-in page in the Tết look, Phone size' }),
    ).toHaveAttribute('width', '375');
    expect(calls.every((call) => call.method === 'GET')).toBe(true);
  });

  it('does not say a replaced look gave way to the default', async () => {
    const before = { look: 'christmas', startsAt: XMAS.startsAt, endsAt: XMAS.endsAt };
    api(EMPTY, {
      [`GET ${HISTORY}`]: {
        status: 200,
        body: {
          items: [
            {
              previousValue: before,
              newValue: { ...before, endsAt: SERVER_TIME },
              changedBy: 'trang@nodi.vn',
              changedAt: SERVER_TIME,
            },
          ],
          page: 0,
          size: 20,
          total: 1,
        },
      },
    });
    renderPage();

    const row = (await screen.findByText('trang@nodi.vn')).closest('tr')!;
    expect(row).toHaveTextContent('Ended Christmas now');
    expect(row).toHaveTextContent('Christmas until 12/23/2026, 16:00');
    expect(row).not.toHaveTextContent('Default');
  });

  it('writes one history line for a changed end', async () => {
    const values = { look: 'christmas', startsAt: XMAS.startsAt, endsAt: XMAS.endsAt };
    api(EMPTY, {
      [`GET ${HISTORY}`]: {
        status: 200,
        body: {
          items: [
            {
              previousValue: values,
              newValue: { ...values, endsAt: '2026-12-26T17:00:00Z' },
              changedBy: 'trang@nodi.vn',
              changedAt: SERVER_TIME,
            },
          ],
          page: 0,
          size: 20,
          total: 1,
        },
      },
    });
    renderPage();

    const row = (await screen.findByText('trang@nodi.vn')).closest('tr')!;
    expect(row).toHaveTextContent('Changed the end of Christmas');
    expect(row).toHaveTextContent('01/02/2027, 00:00');
    expect(row).toHaveTextContent('12/27/2026, 00:00');
  });
});
