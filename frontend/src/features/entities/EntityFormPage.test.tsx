import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Link, Route } from 'react-router-dom';
import i18n from '../../lib/i18n';
import { stubModalDialog } from '../../test/modalDialog';
import { EntityFormPage } from './EntityFormPage';
import { entityKeys } from './entitiesApi';
import {
  callsTo,
  entityItem,
  failure,
  ok,
  renderAt,
  stubEntityApi,
} from './entityFixtures';

let restoreDialog: () => void;

beforeEach(() => {
  restoreDialog = stubModalDialog();
});

afterEach(async () => {
  restoreDialog();
  vi.unstubAllGlobals();
  await act(async () => {
    await i18n.changeLanguage('en');
  });
});

const currentLocation = () => screen.getByTestId('location').textContent;

function assetPage(
  items: Array<{ id: string; kind: 'image' | 'audio'; title: string; mimeType: string }>,
  nextCursor?: string,
) {
  return {
    items: items.map((entry) => ({
      ...entry,
      source: 'upload',
      bytes: 1024,
      createdAt: '2026-12-01T10:00:00Z',
      runId: 'run-1',
      favorite: false,
      tags: [],
      missing: false,
    })),
    meta: {
      total: items.length,
      counts: { all: items.length, video: 0, image: items.length, audio: 0, favorite: 0 },
      mark: '2026-12-01T10:00:00Z',
      ...(nextCursor ? { nextCursor } : {}),
    },
  };
}

function showCreate() {
  return renderAt(
    '/entities/new',
    <>
      <Link to="/assets">Nav Assets</Link>
      <EntityFormPage mode="create" />
    </>,
    '/entities/new',
    <>
      <Route path="/entities" element={<p>entities-list</p>} />
      <Route path="/entities/:entityId" element={<p>entity-detail</p>} />
      <Route path="/assets" element={<p>assets-page</p>} />
    </>,
  );
}

function showEdit(id = 'e1') {
  return renderAt(
    `/entities/${id}/edit`,
    <>
      <Link to="/assets">Nav Assets</Link>
      <EntityFormPage mode="edit" />
    </>,
    '/entities/:entityId/edit',
    <>
      <Route path="/entities" element={<p>entities-list</p>} />
      <Route path="/entities/:entityId" element={<p>entity-detail</p>} />
      <Route path="/assets" element={<p>assets-page</p>} />
    </>,
  );
}

describe('EntityFormPage create flow and AssetPicker', () => {
  it('creates a Brand with shared, kind-specific fields, image asset picker and guards against double-click submit', async () => {
    const deferred: { release?: () => void } = {};
    const calls = stubEntityApi({
      'GET /api/v1/assets': (call) => {
        const kind = call.url.searchParams.get('kind');
        if (kind === 'image') {
          return ok(
            assetPage([
              { id: 'img-1', kind: 'image', title: 'Primary Logo.png', mimeType: 'image/png' },
            ]),
          );
        }
        return ok(assetPage([]));
      },
      'GET /api/v1/assets/img-1/view-url': ok({
        url: 'https://cdn.example/logo.png',
        expiresAt: '2030-01-01T00:00:00Z',
      }),
      'POST /api/v1/entities': () =>
        new Promise((resolve) => {
          deferred.release = () =>
            resolve(ok(entityItem(9, { id: 'e9', name: 'Solstice Beauty' }), 201));
        }),
    });
    const user = userEvent.setup();
    showCreate();

    await user.type(screen.getByLabelText('Name'), 'Solstice Beauty');
    await user.type(screen.getByLabelText('Handle'), 'solstice-beauty');
    await user.type(screen.getByLabelText('Category'), 'Skincare');
    await user.type(screen.getByLabelText('Tags'), 'organic');
    await user.click(screen.getByRole('button', { name: 'Add tag' }));

    await user.type(screen.getByLabelText('Brand voice'), 'Warm and clear');
    await user.type(screen.getByLabelText('Brand colors entry'), '#112233');
    await user.click(screen.getByRole('button', { name: 'Add color' }));
    await user.type(screen.getByLabelText('Do entry'), 'Use real customer stories');
    await user.click(screen.getAllByRole('button', { name: 'Add item' })[0]!);
    await user.type(screen.getByLabelText("Don't entry"), 'Avoid hype words');
    await user.click(screen.getAllByRole('button', { name: 'Add item' })[1]!);

    await user.click(screen.getByRole('button', { name: 'Add part' }));
    const picker = screen.getByRole('dialog', { name: 'Choose an asset' });
    expect(within(picker).getByText('Showing image assets.')).toBeInTheDocument();
    await user.click(await within(picker).findByRole('button', { name: /Primary Logo\.png/ }));
    expect(callsTo(calls, 'GET', '/api/v1/assets')[0]?.url.searchParams.get('kind')).toBe('image');

    const submit = screen.getByRole('button', { name: 'Create entity' });
    await user.dblClick(submit);

    await waitFor(() => expect(callsTo(calls, 'POST', '/api/v1/entities')).toHaveLength(1));
    expect(submit).toBeDisabled();

    deferred.release?.();
    expect(await screen.findByText('entity-detail')).toBeInTheDocument();
    expect(currentLocation()).toBe('/entities/e9');

    const posted = callsTo(calls, 'POST', '/api/v1/entities')[0]?.body as Record<string, unknown>;
    expect(posted).toMatchObject({
      kind: 'brand',
      name: 'Solstice Beauty',
      handle: 'solstice-beauty',
      categoryLabel: 'Skincare',
      tags: ['organic'],
      fields: {
        voice: 'Warm and clear',
        colors: ['#112233'],
        do: ['Use real customer stories'],
        dont: ['Avoid hype words'],
      },
      parts: [{ assetId: 'img-1', role: 'logo' }],
    });
  });

  it('requests audio assets for voice_sample and shows link to /assets when picker is empty', async () => {
    const calls = stubEntityApi({
      'GET /api/v1/assets': ok(assetPage([])),
    });
    const user = userEvent.setup();
    showCreate();

    await user.click(screen.getByRole('button', { name: 'Voice' }));
    await user.click(screen.getByRole('button', { name: 'Add part' }));

    const picker = screen.getByRole('dialog', { name: 'Choose an asset' });
    expect(within(picker).getByText('Showing audio assets.')).toBeInTheDocument();
    expect(await within(picker).findByText('No matching assets found.')).toBeInTheDocument();
    expect(within(picker).getByRole('link', { name: 'Go to Library' })).toHaveAttribute(
      'href',
      '/assets',
    );
    expect(callsTo(calls, 'GET', '/api/v1/assets')[0]?.url.searchParams.get('kind')).toBe('audio');
  });

  it('switches kind immediately when clean, and warns while preserving shared fields when kind data exists', async () => {
    stubEntityApi();
    const user = userEvent.setup();
    showCreate();

    await user.type(screen.getByLabelText('Name'), 'Shared Name');
    await user.type(screen.getByLabelText('Handle'), 'shared-handle');
    await user.type(screen.getByLabelText('Category'), 'Core');
    await user.type(screen.getByLabelText('Tags'), 'featured');
    await user.click(screen.getByRole('button', { name: 'Add tag' }));

    // Clean kind switch (no kind-specific data yet) -> no dialog
    await user.click(screen.getByRole('button', { name: 'Product' }));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.getByLabelText('Full product name')).toBeInTheDocument();

    // Populate kind-specific field -> switching asks for confirmation
    await user.type(screen.getByLabelText('Full product name'), 'Serum X');
    await user.click(screen.getByRole('button', { name: 'Character' }));

    const dialog = screen.getByRole('dialog', { name: 'Switch entity kind?' });
    await user.click(within(dialog).getByRole('button', { name: 'Switch kind' }));

    expect(screen.getByLabelText('Appearance & persona')).toBeInTheDocument();
    expect(screen.getByLabelText('Name')).toHaveValue('Shared Name');
    expect(screen.getByLabelText('Handle')).toHaveValue('shared-handle');
    expect(screen.getByLabelText('Category')).toHaveValue('Core');
    expect(screen.getByText('featured')).toBeInTheDocument();
  });
});

describe('EntityFormPage edit mode, unsaved guard and error preservation', () => {
  it('locks kind read-only, disables Save when clean and sends categoryLabel: null when cleared', async () => {
    const existing = entityItem(1, {
      id: 'e1',
      kind: 'brand',
      version: 3,
      categoryLabel: 'Cosmetics',
      parts: [],
    });
    const calls = stubEntityApi({
      'GET /api/v1/entities/e1': ok(existing),
      'PATCH /api/v1/entities/e1': ok({ ...existing, categoryLabel: null, version: 4 }),
    });
    const user = userEvent.setup();
    showEdit('e1');

    expect(await screen.findByRole('heading', { name: 'Edit Brand 1' })).toBeInTheDocument();
    expect(screen.getByText('Kind cannot be changed after creation.')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Product' })).not.toBeInTheDocument();

    const saveBtn = screen.getByRole('button', { name: 'Save changes' });
    expect(saveBtn).toBeDisabled();

    await user.click(screen.getByRole('button', { name: 'Clear category' }));
    expect(saveBtn).toBeEnabled();

    await user.click(saveBtn);
    expect(await screen.findByText('entity-detail')).toBeInTheDocument();

    const patch = callsTo(calls, 'PATCH', '/api/v1/entities/e1')[0]?.body;
    expect(patch).toEqual({ baseVersion: 3, categoryLabel: null });
  });

  it('guards unsaved navigation on internal link click and beforeunload', async () => {
    stubEntityApi();
    const user = userEvent.setup();
    showCreate();

    await user.type(screen.getByLabelText('Name'), 'Draft Brand');

    const beforeUnloadEvent = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(beforeUnloadEvent);
    expect(beforeUnloadEvent.defaultPrevented).toBe(true);

    await user.click(screen.getByRole('link', { name: 'Nav Assets' }));
    const stayDialog = screen.getByRole('dialog', { name: 'Discard unsaved changes?' });
    await user.click(within(stayDialog).getByRole('button', { name: 'Stay' }));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(screen.getByLabelText('Name')).toHaveValue('Draft Brand');

    await user.click(screen.getByRole('link', { name: 'Nav Assets' }));
    const discardDialog = screen.getByRole('dialog', { name: 'Discard unsaved changes?' });
    await user.click(within(discardDialog).getByRole('button', { name: 'Discard changes' }));

    expect(await screen.findByText('assets-page')).toBeInTheDocument();
    expect(currentLocation()).toBe('/assets');
  });

  it('preserves edits on 500 error with Retry, 409 version conflict with Reload latest, and 400 field errors', async () => {
    const existing = entityItem(1, { id: 'e1', version: 2, parts: [] });
    let patchAttempt = 0;
    let getCount = 0;
    stubEntityApi({
      'GET /api/v1/entities/e1': () => {
        getCount += 1;
        return ok(
          getCount === 1
            ? existing
            : { ...existing, name: 'Server Fresh Name', version: 5 },
        );
      },
      'PATCH /api/v1/entities/e1': () => {
        patchAttempt += 1;
        if (patchAttempt === 1) {
          return failure(400, {
            detail: 'Validation failed',
            errors: { handle: 'Handle format rejected by server' },
          });
        }
        if (patchAttempt === 2) {
          return failure(500, { detail: 'Internal server error' });
        }
        return failure(409, { detail: 'Version conflict' });
      },
    });
    const user = userEvent.setup();
    showEdit('e1');

    const nameInput = await screen.findByLabelText('Name');
    await user.clear(nameInput);
    await user.type(nameInput, 'My Typed Name');

    // Attempt 1: 400 field error
    await user.click(screen.getByRole('button', { name: 'Save changes' }));
    expect(await screen.findByText('Handle format rejected by server')).toBeInTheDocument();
    expect(screen.getByLabelText('Name')).toHaveValue('My Typed Name');
    expect(screen.queryByText(/Saved changes/)).not.toBeInTheDocument();

    // Attempt 2: 500 server error -> keeps edits, shows alert + Retry, no Saved notice
    await user.click(screen.getByRole('button', { name: 'Save changes' }));
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Internal server error');
    expect(screen.getByLabelText('Name')).toHaveValue('My Typed Name');
    expect(screen.queryByText(/Saved changes/)).not.toBeInTheDocument();

    // Attempt 3 via Retry button: 409 conflict -> keeps edits, offers Reload latest
    await user.click(within(alert).getByRole('button', { name: 'Retry' }));
    expect(await screen.findByText('Version conflict')).toBeInTheDocument();
    expect(screen.getByLabelText('Name')).toHaveValue('My Typed Name');

    await user.click(screen.getByRole('button', { name: 'Reload latest' }));
    await waitFor(() => expect(screen.getByLabelText('Name')).toHaveValue('Server Fresh Name'));
  });

  it('keeps unsaved edits and conflict alert when Reload latest refetch fails with 500', async () => {
    const existing = entityItem(1, { id: 'e1', name: 'Original Brand', version: 2, parts: [] });
    let getCount = 0;
    stubEntityApi({
      'GET /api/v1/entities/e1': () => {
        getCount += 1;
        return getCount === 1
          ? ok(existing)
          : failure(500, { detail: 'Backend unavailable' });
      },
      'PATCH /api/v1/entities/e1': failure(409, { detail: 'Version conflict' }),
    });
    const user = userEvent.setup();
    showEdit('e1');

    const nameInput = await screen.findByLabelText('Name');
    await user.clear(nameInput);
    await user.type(nameInput, 'Unsaved Edit');
    await user.click(screen.getByRole('button', { name: 'Save changes' }));

    expect(await screen.findByText('Version conflict')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Reload latest' }));

    expect(await screen.findByText('Backend unavailable')).toBeInTheDocument();
    const alert = screen.getByRole('alert');
    expect(within(alert).getByRole('button', { name: 'Reload latest' })).toBeInTheDocument();
    expect(screen.getByLabelText('Name')).toHaveValue('Unsaved Edit');
  });

  it('shows inline handle error without Reload latest button on 409 handle conflict in Vietnamese create', async () => {
    const viConflictMessage = 'Mã định danh này đã được thực thể khác dùng.';
    stubEntityApi({
      'POST /api/v1/entities': failure(409, { detail: viConflictMessage }),
    });
    await act(async () => {
      await i18n.changeLanguage('vi');
    });
    const user = userEvent.setup();
    showCreate();

    await user.type(screen.getByLabelText('Tên'), 'Thương hiệu Mới');
    await user.type(screen.getByLabelText('Định danh'), 'da-ton-tai');
    await user.click(screen.getByRole('button', { name: 'Tạo thực thể' }));

    expect(await screen.findByText(viConflictMessage)).toBeInTheDocument();
    expect(screen.getByLabelText('Định danh')).toHaveAttribute('aria-invalid', 'true');
    expect(screen.getByLabelText('Định danh')).toHaveFocus();
    expect(screen.queryByRole('button', { name: 'Tải bản mới nhất' })).not.toBeInTheDocument();
    expect(screen.getByLabelText('Tên')).toHaveValue('Thương hiệu Mới');
    expect(screen.getByLabelText('Định danh')).toHaveValue('da-ton-tai');
  });

  it('sends original loaded baseVersion and diff even after background query updates to a newer version', async () => {
    const v2 = entityItem(1, {
      id: 'e1',
      name: 'Brand v2',
      version: 2,
      fields: { voice: 'Old voice' },
      parts: [],
    });
    const v3 = entityItem(1, {
      id: 'e1',
      name: 'Tab B Name',
      version: 3,
      fields: { voice: 'Tab B voice' },
      parts: [],
    });
    const calls = stubEntityApi({
      'GET /api/v1/entities/e1': ok(v2),
      'PATCH /api/v1/entities/e1': failure(409, { detail: 'Version conflict' }),
    });
    const user = userEvent.setup();
    const { client } = showEdit('e1');

    const nameInput = await screen.findByLabelText('Name');
    await user.clear(nameInput);
    await user.type(nameInput, 'Tab A Name');

    // Simulate a background refetch updating the TanStack Query cache to v3
    act(() => {
      client.setQueryData(entityKeys.item('e1'), v3);
    });

    await user.click(screen.getByRole('button', { name: 'Save changes' }));

    await waitFor(() => expect(callsTo(calls, 'PATCH', '/api/v1/entities/e1')).toHaveLength(1));
    expect(callsTo(calls, 'PATCH', '/api/v1/entities/e1')[0]?.body).toEqual({
      baseVersion: 2,
      name: 'Tab A Name',
    });
  });

  it('loads additional asset pages in AssetPicker when nextCursor is returned', async () => {
    const calls = stubEntityApi({
      'GET /api/v1/assets': (call) => {
        if (call.url.searchParams.get('cursor') === 'cursor-2') {
          return ok(
            assetPage([
              { id: 'img-2', kind: 'image', title: 'Second Logo.png', mimeType: 'image/png' },
            ]),
          );
        }
        return ok(
          assetPage(
            [{ id: 'img-1', kind: 'image', title: 'First Logo.png', mimeType: 'image/png' }],
            'cursor-2',
          ),
        );
      },
    });
    const user = userEvent.setup();
    showCreate();

    await user.click(screen.getByRole('button', { name: 'Add part' }));
    const picker = screen.getByRole('dialog', { name: 'Choose an asset' });
    expect(await within(picker).findByRole('button', { name: /First Logo\.png/ })).toBeInTheDocument();

    await user.click(within(picker).getByRole('button', { name: 'Load more' }));
    expect(await within(picker).findByRole('button', { name: /Second Logo\.png/ })).toBeInTheDocument();
    expect(callsTo(calls, 'GET', '/api/v1/assets')[1]?.url.searchParams.get('cursor')).toBe('cursor-2');
  });
});

// Ensure fireEvent is also exercised for native form submit edge-case checks if needed
describe('EntityFormPage client validation', () => {
  it('blocks submit when name is blank and focuses the invalid field', async () => {
    const calls = stubEntityApi();
    showCreate();

    const form = screen.getByRole('button', { name: 'Create entity' }).closest('form');
    expect(form).not.toBeNull();
    if (form) fireEvent.submit(form);

    expect(await screen.findByText('Enter a name.')).toBeInTheDocument();
    expect(screen.getByLabelText('Name')).toHaveFocus();
    expect(callsTo(calls, 'POST', '/api/v1/entities')).toHaveLength(0);
  });
});
