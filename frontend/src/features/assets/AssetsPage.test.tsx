import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { stubModalDialog } from '../../test/modalDialog';
import { AssetsPage } from './AssetsPage';
import {
  assetItem,
  callsTo,
  failure,
  groupsBody,
  listBody,
  ok,
  renderAt,
  stubAssetApi,
  uploadedDocument,
  USAGE,
} from './assetFixtures';

vi.mock('./assetDownload', () => ({ startDownload: vi.fn() }));

const LIST = '/api/v1/assets';
let restoreDialog: () => void;

beforeEach(() => {
  restoreDialog = stubModalDialog();
});

afterEach(() => {
  restoreDialog();
  vi.unstubAllGlobals();
});

const location = () => screen.getByTestId('location').textContent;

function show(url = '/assets') {
  return renderAt(url, <AssetsPage />);
}

describe('AssetsPage states', () => {
  it('shows skeletons in a busy region while the list loads', () => {
    stubAssetApi({ [`GET ${LIST}`]: () => new Promise(() => undefined) });
    const { container } = show();

    expect(container.querySelector('[aria-busy="true"]')).toBeInTheDocument();
    expect(screen.getAllByText('Loading your Library').length).toBeGreaterThan(0);
  });

  it('shows an error block whose Retry sends the same request again', async () => {
    let reads = 0;
    const calls = stubAssetApi({
      [`GET ${LIST}`]: () => {
        reads += 1;
        return reads === 1 ? failure(500) : ok(listBody([assetItem(1)]));
      },
    });
    const user = userEvent.setup();
    show('/assets?kind=image');

    expect(await screen.findByText('Could not load your Library. Try again.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Retry' }));

    expect(await screen.findByRole('link', { name: 'Asset 1' })).toBeInTheDocument();
    const [first, second] = callsTo(calls, 'GET', LIST);
    expect(second?.url.search).toBe(first?.url.search);
  });

  it('tells "no assets yet" apart from "no match" and Clear filters resets the URL', async () => {
    stubAssetApi({ [`GET ${LIST}`]: ok(listBody([])) });
    const user = userEvent.setup();
    show('/assets?kind=video&q=cat');

    expect(await screen.findByText('No assets match these filters.')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Clear filters' }));

    expect(await screen.findByRole('heading', { name: 'No files yet' })).toBeInTheDocument();
    expect(location()).toBe('/assets');
    // An empty library offers the upload alone: no filters, no second Upload button.
    expect(screen.queryByLabelText('Search')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Upload' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Upload your first file' })).toBeInTheDocument();
  });

  it.each([
    ['kind=document', 'kind', 'document', /^Document/],
    ['source=library', 'source', 'library', undefined],
  ])('asks for %s and shows it as chosen', async (query, key, value, button) => {
    const calls = stubAssetApi({
      [`GET ${LIST}`]: ok(listBody([uploadedDocument(1)])),
    });
    show(`/assets?${query}`);

    expect(await screen.findByRole('link', { name: 'Asset 1' })).toBeInTheDocument();
    expect(callsTo(calls, 'GET', LIST)[0]?.url.searchParams.get(key)).toBe(value);
    if (button) {
      expect(screen.getByRole('button', { name: button })).toHaveAttribute('aria-pressed', 'true');
    } else {
      expect(screen.getByLabelText('Source')).toHaveValue('library');
    }
  });

  it('shows an error block with Retry for the usage and keeps the rest working', async () => {
    let reads = 0;
    stubAssetApi({
      [`GET ${LIST}`]: ok(listBody([assetItem(1)])),
      'GET /api/v1/assets/usage': () => {
        reads += 1;
        return reads === 1 ? failure(500) : ok(USAGE);
      },
    });
    const user = userEvent.setup();
    show();

    expect(await screen.findByText('Could not load storage use.')).toBeInTheDocument();
    expect(await screen.findByRole('link', { name: 'Asset 1' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Retry' }));
    expect(await screen.findByText('0 B of 5 GB used')).toBeInTheDocument();
  });
});

describe('AssetsPage tiles', () => {
  it('draws the thumbnail the server sends', async () => {
    const image = assetItem(1, { thumbnailUrl: 'http://localhost/thumb.png' });
    stubAssetApi({ [`GET ${LIST}`]: ok(listBody([image])) });
    const { container } = show();

    await screen.findByRole('link', { name: 'Asset 1' });
    expect(container.querySelector('.assets-tile__thumb img')).toHaveAttribute(
      'src',
      'http://localhost/thumb.png',
    );
  });

  it('draws the kind icon, not an image, when the server sends a null thumbnail', async () => {
    const video = assetItem(1, {
      kind: 'video',
      mimeType: 'video/mp4',
      // The API sends null for a video although the generated type has no null.
      thumbnailUrl: null as unknown as string,
    });
    stubAssetApi({ [`GET ${LIST}`]: ok(listBody([video])) });
    const { container } = show();

    await screen.findByRole('link', { name: 'Asset 1' });
    const thumb = container.querySelector('.assets-tile__thumb');
    expect(thumb?.querySelector('img')).toBeNull();
    expect(thumb?.querySelector('svg')).not.toBeNull();
  });
});

describe('AssetsPage filters and paging', () => {
  it('writes the kind to the URL and sends it with the request', async () => {
    const calls = stubAssetApi({ [`GET ${LIST}`]: ok(listBody([assetItem(1)])) });
    const user = userEvent.setup();
    show();
    await screen.findByRole('link', { name: 'Asset 1' });

    await user.click(screen.getByRole('button', { name: /^Video/ }));

    await waitFor(() => expect(location()).toBe('/assets?kind=video'));
    await waitFor(() =>
      expect(callsTo(calls, 'GET', LIST).at(-1)?.url.searchParams.get('kind')).toBe('video'),
    );
    expect(screen.getByRole('button', { name: /^Video/ })).toHaveAttribute('aria-pressed', 'true');
  });

  it('shows the kind and favourite counts from the answer', async () => {
    stubAssetApi({
      [`GET ${LIST}`]: ok(
        listBody([assetItem(1)], {
          counts: { all: 9, video: 4, image: 5, audio: 0, document: 0, favorite: 3 },
        }),
      ),
    });
    show();

    expect(await screen.findByRole('button', { name: 'Video (4)' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'All (9)' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Favorites (3)' })).toBeInTheDocument();
  });

  it('restores filters from the URL on load', async () => {
    const calls = stubAssetApi({ [`GET ${LIST}`]: ok(listBody([assetItem(1)])) });
    show('/assets?source=upload&time=30d&sort=size_desc&favorite=true&tag=promo');
    await screen.findByRole('link', { name: 'Asset 1' });

    const params = callsTo(calls, 'GET', LIST)[0]?.url.searchParams;
    expect(params?.get('source')).toBe('upload');
    expect(params?.get('time')).toBe('30d');
    expect(params?.get('sort')).toBe('size_desc');
    expect(params?.get('favorite')).toBe('true');
    expect(params?.get('tag')).toBe('promo');
    expect(screen.getByLabelText('Sort')).toHaveValue('size_desc');
  });

  it('stops the search at 200 characters and never sends a longer q', async () => {
    const calls = stubAssetApi({ [`GET ${LIST}`]: ok(listBody([assetItem(1)])) });
    const user = userEvent.setup();
    show();
    await screen.findByRole('link', { name: 'Asset 1' });
    const box = screen.getByLabelText('Search');

    expect(box).toHaveAttribute('maxlength', '200');
    await user.click(box);
    await user.paste('z'.repeat(230));
    await waitFor(() => expect(location()).toContain('q='));

    expect(box).toHaveValue('z'.repeat(200));
    const sent = callsTo(calls, 'GET', LIST).map((call) => call.url.searchParams.get('q') ?? '');
    expect(Math.max(...sent.map((q) => q.length))).toBeLessThanOrEqual(200);
  });

  it('appends the next page with the cursor and the mark of page 1, and drops the button at the end', async () => {
    const calls = stubAssetApi({
      [`GET ${LIST}`]: ({ url }) =>
        url.searchParams.get('cursor') === 'C2'
          ? ok(listBody([assetItem(3)], { total: 3, mark: 'M2' }))
          : ok(listBody([assetItem(1), assetItem(2)], { total: 3, nextCursor: 'C2', mark: 'M1' })),
    });
    const user = userEvent.setup();
    show();

    await user.click(await screen.findByRole('button', { name: /^Load more/ }));

    expect(await screen.findByRole('link', { name: 'Asset 3' })).toBeInTheDocument();
    expect(
      screen.getAllByRole('link', { name: /^Asset \d$/ }).map((link) => link.textContent),
    ).toEqual(['Asset 1', 'Asset 2', 'Asset 3']);
    const second = callsTo(calls, 'GET', LIST)[1]?.url.searchParams;
    expect(second?.get('cursor')).toBe('C2');
    expect(second?.get('mark')).toBe('M1');
    expect(screen.queryByRole('button', { name: /^Load more/ })).not.toBeInTheDocument();
  });

  it('shows the grouped view and opens the flat view of one group with See all', async () => {
    const group = {
      key: 'workflow:w1',
      title: 'Promo',
      count: 6,
      runCount: 2,
      latestAt: '2026-12-01T10:00:00Z',
      items: [assetItem(1), assetItem(2)],
    };
    const calls = stubAssetApi({
      'GET /api/v1/assets/groups': ok(
        groupsBody([
          group,
          { key: 'upload', count: 6, runCount: 0, latestAt: group.latestAt, items: group.items },
        ]),
      ),
      [`GET ${LIST}`]: ok(listBody([assetItem(1)])),
    });
    const user = userEvent.setup();
    show('/assets?view=grouped');

    expect(await screen.findByRole('heading', { name: 'Promo' })).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'Uploads and run inputs' })).toBeInTheDocument();
    expect(screen.getAllByText('6 assets')).toHaveLength(2);
    expect(callsTo(calls, 'GET', '/api/v1/assets/groups')[0]?.url.searchParams.get('groupBy')).toBe(
      'workflow',
    );

    await user.click(screen.getByRole('button', { name: 'See all assets of Promo' }));

    await waitFor(() => expect(location()).toBe('/assets?group=workflow%3Aw1'));
    await waitFor(() =>
      expect(callsTo(calls, 'GET', LIST).at(-1)?.url.searchParams.get('group')).toBe('workflow:w1'),
    );
    expect(await screen.findByText('Group: Promo')).toBeInTheDocument();
  });
});

describe('AssetsPage single actions', () => {
  it('puts the favourite mark back and announces an error when the request fails', async () => {
    stubAssetApi({
      [`GET ${LIST}`]: ok(listBody([assetItem(1)])),
      'PATCH /api/v1/assets/a1': failure(500),
    });
    const user = userEvent.setup();
    show();

    const star = await screen.findByRole('button', { name: 'Add Asset 1 to favorites' });
    await user.click(star);

    expect(await screen.findByRole('alert')).toHaveTextContent('Could not update the favorite');
    await waitFor(() =>
      expect(screen.getByRole('button', { name: 'Add Asset 1 to favorites' })).toHaveAttribute(
        'aria-pressed',
        'false',
      ),
    );
  });

  it('refuses an empty or over-long title inline and sends no request', async () => {
    const calls = stubAssetApi({ [`GET ${LIST}`]: ok(listBody([assetItem(1)])) });
    const user = userEvent.setup();
    show();

    await user.click(await screen.findByRole('button', { name: 'Actions for Asset 1' }));
    await user.click(screen.getByRole('menuitem', { name: 'Rename' }));
    const dialog = screen.getByRole('dialog', { name: 'Rename asset' });
    const input = within(dialog).getByLabelText('Title');

    await user.clear(input);
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    expect(within(dialog).getByRole('alert')).toHaveTextContent('Enter a title.');

    await user.click(input);
    await user.paste('t'.repeat(201));
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));
    expect(within(dialog).getByRole('alert')).toHaveTextContent('at most 200 characters');
    expect(callsTo(calls, 'PATCH', '/api/v1/assets/a1')).toHaveLength(0);
  });

  it('renames through the dialog and returns focus to the actions button', async () => {
    const calls = stubAssetApi({
      [`GET ${LIST}`]: ok(listBody([assetItem(1)])),
      'PATCH /api/v1/assets/a1': ok(assetItem(1, { title: 'Intro' })),
    });
    const user = userEvent.setup();
    show();

    await user.click(await screen.findByRole('button', { name: 'Actions for Asset 1' }));
    await user.click(screen.getByRole('menuitem', { name: 'Rename' }));
    const dialog = screen.getByRole('dialog', { name: 'Rename asset' });
    const input = within(dialog).getByLabelText('Title');
    await user.clear(input);
    await user.type(input, '  Intro  ');
    await user.click(within(dialog).getByRole('button', { name: 'Save' }));

    await waitFor(() =>
      expect(callsTo(calls, 'PATCH', '/api/v1/assets/a1')[0]?.body).toEqual({ title: 'Intro' }),
    );
    expect(await screen.findByText('Renamed to "Intro".')).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(screen.getByRole('button', { name: 'Actions for Asset 1' })).toHaveFocus();
  });

  it('removes duplicate tags by folded case and sends the full tag list', async () => {
    const calls = stubAssetApi({
      [`GET ${LIST}`]: ok(listBody([assetItem(1, { tags: ['Promo'] })])),
      'PATCH /api/v1/assets/a1': ok(assetItem(1, { tags: ['Promo', 'intro'] })),
    });
    const user = userEvent.setup();
    show();

    await user.click(await screen.findByRole('button', { name: 'Actions for Asset 1' }));
    await user.click(screen.getByRole('menuitem', { name: 'Edit tags' }));
    const dialog = screen.getByRole('dialog', { name: 'Edit tags' });
    const input = within(dialog).getByLabelText('New tag');
    await user.type(input, 'promo{Enter}');
    await user.type(input, 'intro{Enter}');
    await user.click(within(dialog).getByRole('button', { name: 'Save tags' }));

    await waitFor(() =>
      expect(callsTo(calls, 'PATCH', '/api/v1/assets/a1')[0]?.body).toEqual({
        tags: ['Promo', 'intro'],
      }),
    );
  });

  it('adds text typed but not added yet when Save is pressed', async () => {
    const calls = stubAssetApi({
      [`GET ${LIST}`]: ok(listBody([assetItem(1, { tags: ['Promo'] })])),
      'PATCH /api/v1/assets/a1': ok(assetItem(1, { tags: ['Promo', 'Intro'] })),
    });
    const user = userEvent.setup();
    show();

    await user.click(await screen.findByRole('button', { name: 'Actions for Asset 1' }));
    await user.click(screen.getByRole('menuitem', { name: 'Edit tags' }));
    const dialog = screen.getByRole('dialog', { name: 'Edit tags' });
    await user.type(within(dialog).getByLabelText('New tag'), ' Intro ');
    await user.click(within(dialog).getByRole('button', { name: 'Save tags' }));

    await waitFor(() =>
      expect(callsTo(calls, 'PATCH', '/api/v1/assets/a1')[0]?.body).toEqual({
        tags: ['Promo', 'Intro'],
      }),
    );
  });

  it('refuses a pending tag that is too long on Save and sends nothing', async () => {
    const calls = stubAssetApi({
      [`GET ${LIST}`]: ok(listBody([assetItem(1)])),
    });
    const user = userEvent.setup();
    show();

    await user.click(await screen.findByRole('button', { name: 'Actions for Asset 1' }));
    await user.click(screen.getByRole('menuitem', { name: 'Edit tags' }));
    const dialog = screen.getByRole('dialog', { name: 'Edit tags' });
    await user.type(within(dialog).getByLabelText('New tag'), 'x'.repeat(41));
    await user.click(within(dialog).getByRole('button', { name: 'Save tags' }));

    expect(await within(dialog).findByRole('alert')).toHaveTextContent('at most 40 characters');
    expect(callsTo(calls, 'PATCH', '/api/v1/assets/a1')).toHaveLength(0);
  });

  it('lists the entities that use an asset and moves it anyway with force', async () => {
    const calls = stubAssetApi({
      [`GET ${LIST}`]: ok(listBody([assetItem(1)])),
      'DELETE /api/v1/assets/a1': ({ url }) =>
        url.searchParams.get('force') === 'true'
          ? { status: 204 }
          : failure(409, {
              code: 'asset.inUse',
              usage: { entities: [{ id: 'e1', handle: 'hero', name: 'Hero entity' }] },
            }),
    });
    const user = userEvent.setup();
    show();

    await user.click(await screen.findByRole('button', { name: 'Actions for Asset 1' }));
    await user.click(screen.getByRole('menuitem', { name: 'Move to Trash' }));
    await user.click(
      within(screen.getByRole('dialog')).getByRole('button', { name: 'Move to Trash' }),
    );

    const inUse = await screen.findByRole('dialog', { name: 'This asset is in use' });
    expect(within(inUse).getByText('Hero entity')).toBeInTheDocument();
    await user.click(within(inUse).getByRole('button', { name: 'Move to Trash anyway' }));

    await waitFor(() => expect(callsTo(calls, 'DELETE', '/api/v1/assets/a1')).toHaveLength(2));
    expect(callsTo(calls, 'DELETE', '/api/v1/assets/a1')[1]?.url.search).toBe('?force=true');
    expect(await screen.findByText('"Asset 1" moved to the Trash.')).toBeInTheDocument();
  });

  it('keeps the asset and shows an error when the Trash fails for another reason', async () => {
    stubAssetApi({
      [`GET ${LIST}`]: ok(listBody([assetItem(1)])),
      'DELETE /api/v1/assets/a1': failure(500),
    });
    const user = userEvent.setup();
    show();

    await user.click(await screen.findByRole('button', { name: 'Actions for Asset 1' }));
    await user.click(screen.getByRole('menuitem', { name: 'Move to Trash' }));
    const dialog = screen.getByRole('dialog');
    await user.click(within(dialog).getByRole('button', { name: 'Move to Trash' }));

    expect(await within(dialog).findByRole('alert')).toHaveTextContent('stays in the Library');
    expect(screen.getByRole('link', { name: 'Asset 1' })).toBeInTheDocument();
  });

  it.each([
    [410, 'The file is no longer available.'],
    [503, 'Storage is unavailable, try again.'],
  ])('shows the %s answer of a download link as its own message', async (status, message) => {
    stubAssetApi({
      [`GET ${LIST}`]: ok(listBody([assetItem(1)])),
      'GET /api/v1/assets/a1/download-url': failure(status),
    });
    const user = userEvent.setup();
    show();

    await user.click(await screen.findByRole('button', { name: 'Actions for Asset 1' }));
    await user.click(screen.getByRole('menuitem', { name: 'Download' }));

    expect(await screen.findByRole('alert')).toHaveTextContent(message);
  });

  it('starts the download with the signed link', async () => {
    const { startDownload } = await import('./assetDownload');
    stubAssetApi({
      [`GET ${LIST}`]: ok(listBody([assetItem(1)])),
      'GET /api/v1/assets/a1/download-url': ok({
        url: 'https://files/a1',
        expiresAt: '2030-01-01T00:00:00Z',
      }),
    });
    const user = userEvent.setup();
    show();

    await user.click(await screen.findByRole('button', { name: 'Actions for Asset 1' }));
    await user.click(screen.getByRole('menuitem', { name: 'Download' }));

    await waitFor(() => expect(startDownload).toHaveBeenCalledWith('https://files/a1', 'Asset 1'));
  });
});

describe('AssetsPage selection and bulk', () => {
  it('toggles a tile with Space on its checkbox and announces the count', async () => {
    stubAssetApi({ [`GET ${LIST}`]: ok(listBody([assetItem(1), assetItem(2)])) });
    const user = userEvent.setup();
    show();

    const box = await screen.findByRole('checkbox', { name: 'Select Asset 1' });
    box.focus();
    await user.keyboard(' ');

    expect(box).toBeChecked();
    const bulkActions = screen.getByRole('region', { name: 'Actions for selected assets' });
    expect(within(bulkActions).getByRole('status')).toHaveTextContent('1 asset selected');
  });

  it('selects a range with Shift-click', async () => {
    stubAssetApi({ [`GET ${LIST}`]: ok(listBody([1, 2, 3, 4].map((n) => assetItem(n)))) });
    const user = userEvent.setup();
    show();

    await user.click(await screen.findByRole('checkbox', { name: 'Select Asset 1' }));
    await user.keyboard('{Shift>}');
    await user.click(screen.getByRole('checkbox', { name: 'Select Asset 3' }));
    await user.keyboard('{/Shift}');

    expect(screen.getByText('3 assets selected')).toBeInTheDocument();
    expect(screen.getByRole('checkbox', { name: 'Select Asset 4' })).not.toBeChecked();
  });

  it('holds the selection at 200 and explains the limit', async () => {
    const items = Array.from({ length: 201 }, (_, index) => assetItem(index + 1));
    stubAssetApi({ [`GET ${LIST}`]: ok(listBody(items)) });
    const user = userEvent.setup();
    show();

    await user.click(await screen.findByRole('button', { name: 'Select all loaded' }));
    expect(screen.getByText('200 assets selected')).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent('at most 200 assets');

    await user.click(screen.getByRole('checkbox', { name: 'Select Asset 201' }));
    expect(screen.getByText('200 assets selected')).toBeInTheDocument();
    expect(screen.getByRole('checkbox', { name: 'Select Asset 201' })).not.toBeChecked();
  });

  it('returns keyboard focus to Select all loaded after clearing the selection', async () => {
    stubAssetApi({ [`GET ${LIST}`]: ok(listBody([assetItem(1)])) });
    const user = userEvent.setup();
    show();

    await user.click(await screen.findByRole('checkbox', { name: 'Select Asset 1' }));
    screen.getByRole('button', { name: 'Clear selection' }).focus();
    await user.keyboard('{Enter}');

    expect(screen.getByRole('button', { name: 'Select all loaded' })).toHaveFocus();
    expect(screen.getByRole('checkbox', { name: 'Select Asset 1' })).not.toBeChecked();
  });

  it('clears the selection when a filter changes', async () => {
    stubAssetApi({ [`GET ${LIST}`]: ok(listBody([assetItem(1)])) });
    const user = userEvent.setup();
    show();

    await user.click(await screen.findByRole('checkbox', { name: 'Select Asset 1' }));
    expect(screen.getByText('1 asset selected')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /^Video/ }));

    await waitFor(() => expect(screen.queryByText('1 asset selected')).not.toBeInTheDocument());
  });

  it('reports how many succeeded and how many were skipped, and keeps skipped items listed', async () => {
    const calls = stubAssetApi({
      [`GET ${LIST}`]: ok(listBody([assetItem(1), assetItem(2)])),
      'POST /api/v1/assets/bulk': ok({
        succeeded: ['a1'],
        skipped: [{ id: 'a2', reason: 'inUse', usage: { entities: [] } }],
      }),
    });
    const user = userEvent.setup();
    show();

    await user.click(await screen.findByRole('button', { name: 'Select all loaded' }));
    await user.click(screen.getByRole('button', { name: 'Move to Trash' }));
    await user.click(
      within(screen.getByRole('dialog')).getByRole('button', { name: 'Move to Trash' }),
    );

    expect(await screen.findByRole('alert')).toHaveTextContent(
      '1 asset updated. 1 skipped: 1 still in use.',
    );
    expect(callsTo(calls, 'POST', '/api/v1/assets/bulk')[0]?.body).toEqual({
      ids: ['a1', 'a2'],
      action: 'trash',
    });
    expect(screen.getByRole('link', { name: 'Asset 2' })).toBeInTheDocument();
  });

  it('sends a bulk tag, and refuses an empty tag inline', async () => {
    const calls = stubAssetApi({
      [`GET ${LIST}`]: ok(listBody([assetItem(1)])),
      'POST /api/v1/assets/bulk': ok({ succeeded: ['a1'], skipped: [] }),
    });
    const user = userEvent.setup();
    show();

    await user.click(await screen.findByRole('checkbox', { name: 'Select Asset 1' }));
    await user.click(screen.getByRole('button', { name: 'Edit tags' }));
    await user.click(screen.getByRole('button', { name: 'Add tag' }));
    expect(screen.getByRole('alert')).toHaveTextContent('Enter a tag.');
    expect(callsTo(calls, 'POST', '/api/v1/assets/bulk')).toHaveLength(0);

    await user.type(screen.getByLabelText('Tag to add or remove'), ' promo ');
    await user.click(screen.getByRole('button', { name: 'Add tag' }));

    await waitFor(() =>
      expect(callsTo(calls, 'POST', '/api/v1/assets/bulk')[0]?.body).toEqual({
        ids: ['a1'],
        action: 'tag',
        tag: 'promo',
      }),
    );
    expect(await screen.findByText('1 asset updated.')).toBeInTheDocument();
  });

  it('opens the actions menu with the keyboard and closes it with Escape', async () => {
    stubAssetApi({ [`GET ${LIST}`]: ok(listBody([assetItem(1, { missing: true })])) });
    const user = userEvent.setup();
    show();

    const trigger = await screen.findByRole('button', { name: 'Actions for Asset 1' });
    trigger.focus();
    await user.keyboard('{Enter}');
    expect(screen.getByRole('menuitem', { name: 'Rename' })).toHaveFocus();
    expect(screen.getByRole('menuitem', { name: 'Download' })).toHaveAttribute(
      'aria-disabled',
      'true',
    );

    fireEvent.keyDown(screen.getByRole('menu'), { key: 'Escape' });
    expect(screen.queryByRole('menu')).not.toBeInTheDocument();
    expect(trigger).toHaveFocus();
  });
});
