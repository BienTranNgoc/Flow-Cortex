import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { stubModalDialog } from '../../test/modalDialog';
import { AssetsPage } from './AssetsPage';
import { assetItem, callsTo, failure, listBody, ok, renderAt, stubAssetApi } from './assetFixtures';

vi.mock('./assetDownload', () => ({ startDownload: vi.fn() }));

const LIST = '/api/v1/assets';
const MEMORY = '/api/v1/drive/memory';
const EMPTY_HISTORY = {
  items: [],
  total: 0,
  page: 0,
  pageSize: 20,
  pinned: [],
  sizeBuckets: { lt1mb: 0, '1to50mb': 0, gt50mb: 0 },
};
let restoreDialog: () => void;

beforeEach(() => {
  restoreDialog = stubModalDialog();
});

afterEach(() => {
  restoreDialog();
  vi.unstubAllGlobals();
});

function stub(extra: Parameters<typeof stubAssetApi>[0] = {}) {
  return stubAssetApi({
    'GET /api/v1/features': ok({ drive: true }),
    [`GET ${LIST}`]: ok(listBody([assetItem(1)])),
    [`GET ${MEMORY}`]: ok(EMPTY_HISTORY),
    ...extra,
  });
}

const location = () => screen.getByTestId('location').textContent;
const tab = (name: string) => screen.getByRole('tab', { name });
const file = () => screen.findByRole('link', { name: 'Asset 1' });
const history = () => screen.findByText('No results from completed runs yet');

describe('library tabs', () => {
  it('opens on Files by default', async () => {
    const calls = stub();
    renderAt('/assets', <AssetsPage />);

    expect(await file()).toBeInTheDocument();
    expect(await screen.findByRole('tab', { name: 'Files' })).toHaveAttribute(
      'aria-selected',
      'true',
    );
    expect(tab('Result history')).toHaveAttribute('aria-selected', 'false');
    expect(callsTo(calls, 'GET', MEMORY)).toHaveLength(0);
  });

  it('opens the result history from its address', async () => {
    const calls = stub();
    renderAt('/assets?tab=history', <AssetsPage />);

    expect(await history()).toBeInTheDocument();
    expect(tab('Result history')).toHaveAttribute('aria-selected', 'true');
    expect(screen.getByText(/Hiding a result changes neither/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Upload' })).not.toBeInTheDocument();
    expect(callsTo(calls, 'GET', LIST)).toHaveLength(0);
  });

  it('treats an unknown tab as Files', async () => {
    stub();
    renderAt('/assets?tab=other', <AssetsPage />);

    expect(await file()).toBeInTheDocument();
    expect(await screen.findByRole('tab', { name: 'Files' })).toHaveAttribute(
      'aria-selected',
      'true',
    );
  });

  it('keeps the file filters across a visit to the history', async () => {
    const calls = stub();
    const user = userEvent.setup();
    renderAt('/assets?kind=image', <AssetsPage />);
    await file();

    await user.click(await screen.findByRole('tab', { name: 'Result history' }));
    await history();
    expect(location()).toBe('/assets?kind=image&tab=history');

    await user.click(tab('Files'));
    await file();
    expect(location()).toBe('/assets?kind=image');
    for (const call of callsTo(calls, 'GET', LIST)) {
      expect(call.url.searchParams.get('kind')).toBe('image');
    }
  });

  it('moves between the tabs with the arrow, Home and End keys', async () => {
    stub();
    const user = userEvent.setup();
    renderAt('/assets', <AssetsPage />);
    await file();
    (await screen.findByRole('tab', { name: 'Files' })).focus();

    for (const [key, name] of [
      ['{ArrowRight}', 'Result history'],
      ['{ArrowRight}', 'Files'],
      ['{ArrowLeft}', 'Result history'],
      ['{Home}', 'Files'],
      ['{End}', 'Result history'],
    ] as const) {
      await user.keyboard(key);
      expect(tab(name)).toHaveFocus();
      expect(tab(name)).toHaveAttribute('aria-selected', 'true');
    }
  });

  it('offers a retry when the history fails, and Files still works', async () => {
    let failing = true;
    stub({ [`GET ${MEMORY}`]: () => (failing ? failure(500) : ok(EMPTY_HISTORY)) });
    const user = userEvent.setup();
    renderAt('/assets?tab=history', <AssetsPage />);
    const retry = await screen.findByRole('button', { name: 'Retry' });

    await user.click(tab('Files'));
    expect(await file()).toBeInTheDocument();

    await user.click(tab('Result history'));
    await screen.findByRole('button', { name: 'Retry' });
    expect(retry).not.toBeInTheDocument();
    failing = false;
    await user.click(screen.getByRole('button', { name: 'Retry' }));
    expect(await history()).toBeInTheDocument();
  });

  it('lists the files without tabs while the results feature is off', async () => {
    const calls = stub({ 'GET /api/v1/features': ok({ drive: false }) });
    const { client } = renderAt('/assets?tab=history', <AssetsPage />);

    expect(await file()).toBeInTheDocument();
    await waitFor(() => expect(client.isFetching()).toBe(0));
    expect(screen.queryByRole('tablist')).not.toBeInTheDocument();
    expect(callsTo(calls, 'GET', MEMORY)).toHaveLength(0);
  });

  it('waits for the feature switches before showing a linked history', () => {
    const calls = stub({ 'GET /api/v1/features': () => new Promise(() => undefined) });
    const { container } = renderAt('/assets?tab=history', <AssetsPage />);

    expect(container.querySelector('[aria-busy="true"]')).toHaveTextContent('Loading your Library');
    expect(screen.queryByRole('tablist')).not.toBeInTheDocument();
    expect(callsTo(calls, 'GET', LIST)).toHaveLength(0);
    expect(callsTo(calls, 'GET', MEMORY)).toHaveLength(0);
  });
});
