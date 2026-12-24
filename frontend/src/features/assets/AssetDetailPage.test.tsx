import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import { stubModalDialog } from '../../test/modalDialog';
import { AssetDetailPage } from './AssetDetailPage';
import {
  assetItem,
  callsTo,
  failure,
  ok,
  renderAt,
  stubAssetApi,
  uploadedDocument,
} from './assetFixtures';

vi.mock('./assetDownload', () => ({ startDownload: vi.fn() }));

const LINK = { url: 'https://files/a1?sig=1', expiresAt: '2030-01-01T00:00:00Z' };
let restoreDialog: () => void;

beforeEach(() => {
  restoreDialog = stubModalDialog();
});

afterEach(() => {
  restoreDialog();
  vi.unstubAllGlobals();
});

function show(id = 'a1') {
  return renderAt(
    `/assets/${id}`,
    <AssetDetailPage />,
    '/assets/:assetId',
    <Route path="/assets" element={<p>library</p>} />,
  );
}

describe('AssetDetailPage viewer', () => {
  it('shows an image element fed by the view link', async () => {
    stubAssetApi({
      'GET /api/v1/assets/a1': ok(assetItem(1)),
      'GET /api/v1/assets/a1/view-url': ok(LINK),
    });
    show();

    const image = await screen.findByRole('img', { name: 'Asset 1' });
    expect(image).toHaveAttribute('src', LINK.url);
  });

  it('shows a video player with controls', async () => {
    stubAssetApi({
      'GET /api/v1/assets/a1': ok(assetItem(1, { kind: 'video', mimeType: 'video/mp4' })),
      'GET /api/v1/assets/a1/view-url': ok(LINK),
    });
    const { container } = show();

    await waitFor(() => expect(container.querySelector('video')).toBeInTheDocument());
    const video = container.querySelector('video');
    expect(video).toHaveAttribute('src', LINK.url);
    expect(video).toHaveAttribute('controls');
    expect(container.querySelector('audio')).not.toBeInTheDocument();
  });

  it('shows an audio player with controls', async () => {
    stubAssetApi({
      'GET /api/v1/assets/a1': ok(assetItem(1, { kind: 'audio', mimeType: 'audio/mpeg' })),
      'GET /api/v1/assets/a1/view-url': ok(LINK),
    });
    const { container } = show();

    await waitFor(() => expect(container.querySelector('audio')).toBeInTheDocument());
    expect(container.querySelector('audio')).toHaveAttribute('controls');
    expect(container.querySelector('video')).not.toBeInTheDocument();
  });

  it('shows a document with no player, no view link and no run link', async () => {
    const calls = stubAssetApi({
      'GET /api/v1/assets/a1': ok(uploadedDocument(1)),
    });
    const { container } = show();

    expect(await screen.findByText('This file type has no preview')).toBeInTheDocument();
    expect(container.querySelector('img, video, audio')).not.toBeInTheDocument();
    expect(screen.getByText('Document')).toBeInTheDocument();
    expect(screen.getByText('Uploaded')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Download' })).toBeEnabled();
    expect(screen.queryByRole('link', { name: 'Open the run' })).not.toBeInTheDocument();
    expect(callsTo(calls, 'GET', '/api/v1/assets/a1/view-url')).toHaveLength(0);
  });

  it('asks for a fresh link once when the media fails, then shows the failure with Retry', async () => {
    const calls = stubAssetApi({
      'GET /api/v1/assets/a1': ok(assetItem(1)),
      'GET /api/v1/assets/a1/view-url': ok(LINK),
    });
    show();

    const image = await screen.findByRole('img', { name: 'Asset 1' });
    fireEvent.error(image);
    await waitFor(() =>
      expect(callsTo(calls, 'GET', '/api/v1/assets/a1/view-url')).toHaveLength(2),
    );

    fireEvent.error(await screen.findByRole('img', { name: 'Asset 1' }));
    expect(await screen.findByText('Could not load the preview.')).toBeInTheDocument();
    expect(callsTo(calls, 'GET', '/api/v1/assets/a1/view-url')).toHaveLength(2);
  });

  it.each([
    [410, 'The file is no longer available.'],
    [503, 'Storage is unavailable, try again.'],
    [500, 'Could not load the preview.'],
  ])('shows the %s answer of the view link as its own message with Retry', async (status, text) => {
    const calls = stubAssetApi({
      'GET /api/v1/assets/a1': ok(assetItem(1)),
      'GET /api/v1/assets/a1/view-url': failure(status),
    });
    const user = userEvent.setup();
    show();

    expect(await screen.findByText(text)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Retry' }));
    await waitFor(() =>
      expect(callsTo(calls, 'GET', '/api/v1/assets/a1/view-url')).toHaveLength(2),
    );
  });

  it('shows the metadata, tags and the links to the run and the workflow', async () => {
    stubAssetApi({
      'GET /api/v1/assets/a1': ok(assetItem(1, { tags: ['promo'], bytes: 1536 })),
      'GET /api/v1/assets/a1/view-url': ok(LINK),
    });
    show();

    expect(await screen.findByRole('heading', { name: 'Asset 1' })).toBeInTheDocument();
    expect(screen.getByText('image/png')).toBeInTheDocument();
    expect(screen.getByText('1.5 KB')).toBeInTheDocument();
    expect(screen.getByText('promo')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open the run' })).toHaveAttribute(
      'href',
      '/workflows/w1/runs/r1',
    );
    expect(screen.getByRole('link', { name: 'Open the workflow Promo' })).toHaveAttribute(
      'href',
      '/workflows/w1',
    );
  });
});

describe('AssetDetailPage states', () => {
  it('renders no media element and disables Download when the file is missing', async () => {
    const calls = stubAssetApi({ 'GET /api/v1/assets/a1': ok(assetItem(1, { missing: true })) });
    const { container } = show();

    expect(await screen.findByText('The file is missing')).toBeInTheDocument();
    expect(container.querySelector('img, video, audio')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Download' })).toBeDisabled();
    expect(
      screen.getByText('Download is not available because the file is missing.'),
    ).toBeInTheDocument();
    expect(callsTo(calls, 'GET', '/api/v1/assets/a1/view-url')).toHaveLength(0);
  });

  it('shows a not-found block with a link back to the library on a 404', async () => {
    stubAssetApi({ 'GET /api/v1/assets/nope': failure(404) });
    show('nope');

    expect(
      await screen.findByText('This asset does not exist or you cannot open it.'),
    ).toBeInTheDocument();
    const links = screen.getAllByRole('link', { name: 'Back to Library' });
    expect(links.length).toBeGreaterThan(0);
    for (const link of links) expect(link).toHaveAttribute('href', '/assets');
  });

  it('shows an error block with Retry on another failure', async () => {
    let reads = 0;
    stubAssetApi({
      'GET /api/v1/assets/a1': () => {
        reads += 1;
        return reads === 1 ? failure(500) : ok(assetItem(1, { missing: true }));
      },
    });
    const user = userEvent.setup();
    show();

    expect(await screen.findByText('Could not load this asset.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Retry' }));
    expect(await screen.findByRole('heading', { name: 'Asset 1' })).toBeInTheDocument();
  });

  it('shows a skeleton in a busy region while the asset loads', () => {
    stubAssetApi({ 'GET /api/v1/assets/a1': () => new Promise(() => undefined) });
    const { container } = show();

    expect(container.querySelector('[aria-busy="true"]')).toBeInTheDocument();
  });
});

describe('AssetDetailPage actions', () => {
  it('moves the asset to the Trash and goes back to the library', async () => {
    const calls = stubAssetApi({
      'GET /api/v1/assets/a1': ok(assetItem(1)),
      'GET /api/v1/assets/a1/view-url': ok(LINK),
      'DELETE /api/v1/assets/a1': { status: 204 },
    });
    const user = userEvent.setup();
    show();

    await user.click(await screen.findByRole('button', { name: 'Move to Trash' }));
    await user.click(
      within(screen.getByRole('dialog')).getByRole('button', { name: 'Move to Trash' }),
    );

    expect(await screen.findByText('library')).toBeInTheDocument();
    expect(callsTo(calls, 'DELETE', '/api/v1/assets/a1')).toHaveLength(1);
    expect(screen.getByTestId('location')).toHaveTextContent('/assets');
  });

  it('renames from the detail and shows the new title', async () => {
    let title = 'Asset 1';
    stubAssetApi({
      'GET /api/v1/assets/a1': () => ok(assetItem(1, { title })),
      'GET /api/v1/assets/a1/view-url': ok(LINK),
      'PATCH /api/v1/assets/a1': () => {
        title = 'Intro';
        return ok(assetItem(1, { title }));
      },
    });
    const user = userEvent.setup();
    show();

    await user.click(await screen.findByRole('button', { name: 'Rename' }));
    const dialog = screen.getByRole('dialog', { name: 'Rename asset' });
    const input = within(dialog).getByLabelText('Title');
    await user.clear(input);
    await user.type(input, 'Intro');
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));

    expect(await screen.findByRole('heading', { name: 'Intro' })).toBeInTheDocument();
  });

  it('toggles the favourite and rolls it back with an announced error on failure', async () => {
    stubAssetApi({
      'GET /api/v1/assets/a1': ok(assetItem(1)),
      'GET /api/v1/assets/a1/view-url': ok(LINK),
      'PATCH /api/v1/assets/a1': failure(500),
    });
    const user = userEvent.setup();
    show();

    await user.click(await screen.findByRole('button', { name: 'Add to favorites' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('Could not update the favorite');
    await waitFor(() =>
      expect(screen.getByRole('button', { name: 'Add to favorites' })).toHaveAttribute(
        'aria-pressed',
        'false',
      ),
    );
  });
});
