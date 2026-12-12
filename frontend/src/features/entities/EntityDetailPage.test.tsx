import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import i18n from '../../lib/i18n';
import { stubModalDialog } from '../../test/modalDialog';
import { EntityDetailPage } from './EntityDetailPage';
import {
  callsTo,
  entityItem,
  entityPart,
  entityRestoreBody,
  entityRun,
  entityRunsBody,
  entityVersion,
  entityVersionDetailBody,
  entityVersionsBody,
  failure,
  noContent,
  ok,
  renderAt,
  stubEntityApi,
} from './entityFixtures';

const LINK = { url: 'https://cdn.example/part-1.png?sig=1', expiresAt: '2030-01-01T00:00:00Z' };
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

function show(id = 'e1') {
  return renderAt(
    `/entities/${id}`,
    <EntityDetailPage />,
    '/entities/:entityId',
    <>
      <Route path="/entities" element={<p>entities-list</p>} />
      <Route path="/entities/:entityId/edit" element={<p>edit-page</p>} />
      <Route path="/assets/:assetId" element={<p>asset-detail</p>} />
      <Route path="/workflows/:workflowId/runs/:runId" element={<p>workflow-run</p>} />
      <Route path="/runs/:runId" element={<p>plain-run</p>} />
    </>,
  );
}

describe('EntityDetailPage overview and media resilience', () => {
  it('renders fields, tags, category and retries expired signed URL once before showing fallback UI', async () => {
    const entity = entityItem(1, {
      id: 'e1',
      name: 'Velvet Brand',
      handle: 'velvet-brand',
      categoryLabel: 'Beauty',
      tags: ['luxury', 'vietnam'],
      fields: { voice: 'Calm and confident', colors: ['#112233'] },
      parts: [entityPart(1)],
    });
    const calls = stubEntityApi({
      'GET /api/v1/entities/e1': ok(entity),
      'GET /api/v1/entities/e1/runs': ok(entityRunsBody([])),
      'GET /api/v1/assets/asset-1/view-url': ok(LINK),
    });
    const { container } = show();

    expect(await screen.findByRole('heading', { name: 'Velvet Brand' })).toBeInTheDocument();
    expect(screen.getByText('Beauty')).toBeInTheDocument();
    expect(screen.getByText('luxury')).toBeInTheDocument();
    expect(screen.getByText('Calm and confident')).toBeInTheDocument();

    const img = await screen.findByRole('img', { name: 'Image 1.png' });
    expect(img).toHaveAttribute('src', LINK.url);

    // First error refreshes signed link once
    fireEvent.error(img);
    await waitFor(() =>
      expect(callsTo(calls, 'GET', '/api/v1/assets/asset-1/view-url')).toHaveLength(2),
    );

    // Second error renders clean fallback without broken <img>
    fireEvent.error(await screen.findByRole('img', { name: 'Image 1.png' }));
    expect(await screen.findByText('Asset unavailable')).toBeInTheDocument();
    expect(container.querySelector('img')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Retry' })).toBeInTheDocument();
  });

  it('shows fallback UI immediately when one-time media link refresh returns 404', async () => {
    let linkCalls = 0;
    stubEntityApi({
      'GET /api/v1/entities/e1': ok(entityItem(1, { id: 'e1', parts: [entityPart(1)] })),
      'GET /api/v1/entities/e1/runs': ok(entityRunsBody([])),
      'GET /api/v1/assets/asset-1/view-url': () => {
        linkCalls += 1;
        return linkCalls === 1 ? ok(LINK) : failure(404, { detail: 'Asset missing' });
      },
    });
    const { container } = show();

    const img = await screen.findByRole('img', { name: 'Image 1.png' });
    fireEvent.error(img);

    expect(await screen.findByText('Asset unavailable')).toBeInTheDocument();
    expect(container.querySelector('img')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Retry' })).toBeInTheDocument();
  });

  it('shows 404 not-found state with link back to /entities', async () => {
    stubEntityApi({ 'GET /api/v1/entities/missing': failure(404) });
    show('missing');

    expect(await screen.findByRole('heading', { name: 'Entity not found' })).toBeInTheDocument();
    expect(
      screen.getByText('This entity does not exist or you cannot open it.'),
    ).toBeInTheDocument();
    const backLinks = screen.getAllByRole('link', { name: 'Back to entities' });
    expect(backLinks.length).toBeGreaterThan(0);
    for (const link of backLinks) expect(link).toHaveAttribute('href', '/entities');
  });
});

describe('EntityDetailPage versions tab and restore', () => {
  it('lists versions, previews older snapshot read-only without mutating live, restores with baseVersion and shows droppedParts warning', async () => {
    let live = entityItem(1, { id: 'e1', name: 'Live v4', version: 4, parts: [] });
    const v2Snapshot = entityItem(1, {
      id: 'e1',
      name: 'Snapshot v2',
      version: 2,
      fields: { voice: 'Old Voice' },
      parts: [],
    });
    const versions = [
      entityVersion(4, {
        current: true,
        usedInRuns: 2,
        changes: [
          { code: 'tagsChanged', added: ['summer'], removed: ['winter'] },
          { code: 'renamed' },
        ],
      }),
      entityVersion(2, {
        current: false,
        usedInRuns: 1,
        changes: [{ code: 'restored', from: 1 }],
      }),
    ];

    const calls = stubEntityApi({
      'GET /api/v1/entities/e1': () => ok(live),
      'GET /api/v1/entities/e1/runs': ok(entityRunsBody([])),
      'GET /api/v1/entities/e1/versions': ok(entityVersionsBody(versions)),
      'GET /api/v1/entities/e1/versions/2': ok(
        entityVersionDetailBody(v2Snapshot, { version: 2, current: false }),
      ),
      'POST /api/v1/entities/e1/versions/2/restore': () => {
        live = { ...v2Snapshot, version: 5 };
        return ok(
          entityRestoreBody(live, {
            droppedParts: [{ assetId: 'gone-1', role: 'logo', label: 'Legacy Mark' }],
          }),
        );
      },
    });
    const user = userEvent.setup();
    show();

    await screen.findByRole('heading', { name: 'Live v4' });
    await user.click(screen.getByRole('tab', { name: 'Versions' }));

    expect(await screen.findByText('Current')).toBeInTheDocument();
    expect(screen.getByText('Used in 2 runs')).toBeInTheDocument();
    expect(screen.getByText(/Restored from v1/)).toBeInTheDocument();
    expect(screen.getByText(/Added: summer/)).toBeInTheDocument();
    expect(screen.getByText(/Removed: winter/)).toBeInTheDocument();

    // Only 1 Restore button (v2), never on current version v4
    const restoreButtons = screen.getAllByRole('button', { name: 'Restore' });
    expect(restoreButtons).toHaveLength(1);

    // Inspect v2 read-only without mutating live heading
    const viewButtons = screen.getAllByRole('button', { name: 'View snapshot' });
    await user.click(viewButtons[1]!);
    expect(await screen.findByText('Viewing read-only snapshot v2.')).toBeInTheDocument();
    expect(screen.getByText('Old Voice')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Live v4' })).toBeInTheDocument();
    expect(callsTo(calls, 'POST', '/api/v1/entities/e1/versions/2/restore')).toHaveLength(0);

    // Confirm Restore
    await user.click(restoreButtons[0]!);
    const dialog = screen.getByRole('dialog', { name: 'Restore version v2?' });
    expect(
      within(dialog).getByText(
        'Replaces current live version v4 and creates a new version from v2.',
      ),
    ).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Restore version' }));

    await waitFor(() =>
      expect(callsTo(calls, 'POST', '/api/v1/entities/e1/versions/2/restore')).toHaveLength(1),
    );
    expect(callsTo(calls, 'POST', '/api/v1/entities/e1/versions/2/restore')[0]?.body).toEqual({
      baseVersion: 4,
    });
    expect(
      await screen.findByText('Some assets were skipped during restore'),
    ).toBeInTheDocument();
    expect(screen.getByText(/Legacy Mark/)).toBeInTheDocument();
  });

  it('shows server handle conflict message without Reload latest button on Vietnamese restore 409', async () => {
    const viHandleMessage = 'Mã định danh này đã được thực thể khác dùng.';
    stubEntityApi({
      'GET /api/v1/entities/e1': ok(entityItem(1, { id: 'e1', version: 2, parts: [] })),
      'GET /api/v1/entities/e1/runs': ok(entityRunsBody([])),
      'GET /api/v1/entities/e1/versions': ok(
        entityVersionsBody([
          entityVersion(2, { current: true }),
          entityVersion(1, { current: false }),
        ]),
      ),
      'POST /api/v1/entities/e1/versions/1/restore': failure(409, { detail: viHandleMessage }),
    });
    await act(async () => {
      await i18n.changeLanguage('vi');
    });
    const user = userEvent.setup();
    show();

    await screen.findByRole('heading', { name: 'Brand 1' });
    await user.click(screen.getByRole('tab', { name: 'Phiên bản' }));
    await user.click(await screen.findByRole('button', { name: 'Khôi phục' }));

    const dialog = screen.getByRole('dialog');
    await user.click(within(dialog).getByRole('button', { name: 'Khôi phục phiên bản' }));

    expect(await within(dialog).findByText(viHandleMessage)).toBeInTheDocument();
    expect(within(dialog).queryByRole('button', { name: 'Tải bản mới nhất' })).not.toBeInTheDocument();
  });
});

describe('EntityDetailPage runs tab, trash dialog and i18n', () => {
  it('lists completed runs with workflow and plain run links, and shows empty state when 0 runs', async () => {
    const entity = entityItem(1, { id: 'e1', parts: [] });
    stubEntityApi({
      'GET /api/v1/entities/e1': ok(entity),
      'GET /api/v1/entities/e1/runs': ok(
        entityRunsBody([
          entityRun(1, { runId: 'r1', workflowId: 'wf-1', workflowName: 'Ad Launch', version: 3 }),
          { runId: 'r2', version: 1, completedAt: '2026-12-03T10:00:00Z' },
        ]),
      ),
    });
    const user = userEvent.setup();
    show();

    await screen.findByRole('heading', { name: 'Brand 1' });
    await user.click(screen.getByRole('tab', { name: 'Runs' }));

    expect(await screen.findByText('Ad Launch')).toBeInTheDocument();
    const runLinks = screen.getAllByRole('link', { name: 'Open run' });
    expect(runLinks[0]).toHaveAttribute('href', '/workflows/wf-1/runs/r1');
    expect(runLinks[1]).toHaveAttribute('href', '/runs/r2');
  });

  it('shows empty runs message when entity has 0 runs', async () => {
    stubEntityApi({
      'GET /api/v1/entities/e1': ok(entityItem(1, { id: 'e1', parts: [] })),
      'GET /api/v1/entities/e1/runs': ok(entityRunsBody([])),
    });
    const user = userEvent.setup();
    show();

    await screen.findByRole('heading', { name: 'Brand 1' });
    await user.click(screen.getByRole('tab', { name: 'Runs' }));

    expect(
      await screen.findByText('No completed runs have used this entity yet.'),
    ).toBeInTheDocument();
  });

  it('shows linked runs warning in Trash dialog, closes on Escape/Cancel, and deletes on Confirm', async () => {
    const calls = stubEntityApi({
      'GET /api/v1/entities/e1': ok(entityItem(1, { id: 'e1', name: 'Hero Brand', parts: [] })),
      'GET /api/v1/entities/e1/runs': ok(
        entityRunsBody([entityRun(1), entityRun(2), entityRun(3)], { total: 3 }),
      ),
      'DELETE /api/v1/entities/e1': noContent(),
    });
    const user = userEvent.setup();
    show();

    await screen.findByRole('heading', { name: 'Hero Brand' });
    // Wait for runs total to load before opening dialog
    await waitFor(() =>
      expect(callsTo(calls, 'GET', '/api/v1/entities/e1/runs')).toHaveLength(1),
    );

    await user.click(screen.getByRole('button', { name: 'Move to Trash' }));
    const dialog = screen.getByRole('dialog', { name: 'Move entity to Trash?' });
    expect(within(dialog).getByText(/Used in 3 runs/i)).toBeInTheDocument();
    expect(within(dialog).getByText(/can be restored/i)).toBeInTheDocument();

    // Escape closes modal cleanly
    await user.keyboard('{Escape}');
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(callsTo(calls, 'DELETE', '/api/v1/entities/e1')).toHaveLength(0);

    // Reopen and Cancel leaves intact
    await user.click(screen.getByRole('button', { name: 'Move to Trash' }));
    await user.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Cancel' }));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();

    // Reopen and Confirm deletes and returns to /entities
    await user.click(screen.getByRole('button', { name: 'Move to Trash' }));
    await user.click(
      within(screen.getByRole('dialog')).getByRole('button', { name: 'Move to Trash' }),
    );

    expect(await screen.findByText('entities-list')).toBeInTheDocument();
    expect(currentLocation()).toBe('/entities');
    expect(callsTo(calls, 'DELETE', '/api/v1/entities/e1')).toHaveLength(1);
  });

  it('switches detail labels between en and vi without raw keys', async () => {
    stubEntityApi({
      'GET /api/v1/entities/e1': ok(entityItem(1, { id: 'e1', parts: [] })),
      'GET /api/v1/entities/e1/runs': ok(entityRunsBody([])),
    });
    const { container } = show();

    expect(await screen.findByRole('tab', { name: 'Overview' })).toBeInTheDocument();
    expect(container.textContent).not.toMatch(/\bentities\.[a-z]+/i);

    await act(async () => {
      await i18n.changeLanguage('vi');
    });

    expect(await screen.findByRole('tab', { name: 'Tổng quan' })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: 'Phiên bản' })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: 'Lượt chạy' })).toBeInTheDocument();
    expect(container.textContent).not.toMatch(/\bentities\.[a-z]+/i);
  });

  it('supports ArrowRight/ArrowLeft/End/Home keyboard navigation on detail tabs and restores focus after Escape on Trash dialog', async () => {
    stubEntityApi({
      'GET /api/v1/entities/e1': ok(entityItem(1, { id: 'e1', parts: [] })),
      'GET /api/v1/entities/e1/runs': ok(entityRunsBody([])),
      'GET /api/v1/entities/e1/versions': ok(entityVersionsBody([entityVersion(1)])),
    });
    const user = userEvent.setup();
    show();

    const overviewTab = await screen.findByRole('tab', { name: 'Overview' });
    const versionsTab = screen.getByRole('tab', { name: 'Versions' });
    const runsTab = screen.getByRole('tab', { name: 'Runs' });

    overviewTab.focus();
    await user.keyboard('{ArrowRight}');
    expect(versionsTab).toHaveAttribute('aria-selected', 'true');
    expect(versionsTab).toHaveFocus();

    await user.keyboard('{ArrowRight}');
    expect(runsTab).toHaveAttribute('aria-selected', 'true');
    expect(runsTab).toHaveFocus();

    await user.keyboard('{ArrowLeft}');
    expect(versionsTab).toHaveAttribute('aria-selected', 'true');
    expect(versionsTab).toHaveFocus();

    await user.keyboard('{End}');
    expect(runsTab).toHaveAttribute('aria-selected', 'true');
    expect(runsTab).toHaveFocus();

    await user.keyboard('{Home}');
    expect(overviewTab).toHaveAttribute('aria-selected', 'true');
    expect(overviewTab).toHaveFocus();

    const trashBtn = screen.getByRole('button', { name: 'Move to Trash' });
    await user.click(trashBtn);
    expect(screen.getByRole('dialog', { name: 'Move entity to Trash?' })).toBeInTheDocument();

    await user.keyboard('{Escape}');
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(trashBtn).toHaveFocus();
  });
});
