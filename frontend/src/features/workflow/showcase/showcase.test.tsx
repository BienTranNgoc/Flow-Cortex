import type { ShowcaseResponse, WorkflowResponse } from '@flow-cortex/api-client';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, settled, stubApi, type Handler } from '../../../test/fakeApi';
import { stubModalDialog } from '../../../test/modalDialog';
import { CardCover, CardSample } from './CardShowcase';
import { PinSampleControl } from './PinSampleControl';
import { WorkflowShowcase } from './WorkflowShowcase';
import { useShowcases } from './useShowcase';

const WORKFLOW: WorkflowResponse = {
  id: 'w1',
  name: 'Captions',
  visibility: 'public',
  available: true,
  allowFork: false,
  generateInsight: false,
  owned: true,
  bookmarked: false,
  forkCount: 0,
  startInput: 'text',
  inputFields: [],
  steps: [],
};
const SHOWCASE = '/api/v1/workflows/w1/showcase';
const COVER = '/api/v1/workflows/w1/cover';
const SAMPLE = '/api/v1/workflows/w1/sample';
const EMPTY: ShowcaseResponse = { workflowId: 'w1', coverUrl: null, coverAssetId: null };
const FULL: ShowcaseResponse = {
  workflowId: 'w1',
  coverUrl: 'https://files/cover.png',
  coverAssetId: 'a1',
  sample: { runId: 'r1', text: 'A finished caption', files: [] },
};
const PREVIEW = '/api/v1/workflows/w1/sample/preview';
const ok = (body: unknown) => ({ status: 200, body });
const preview = (text: string, contentHash: string) => ({
  contentHash,
  sample: { runId: null, text, files: [] },
});

function open(routes: Record<string, Handler>, workflow = WORKFLOW) {
  const calls = stubApi(routes);
  const { queryClient } = renderRoute(
    '/workflows/:id',
    '/workflows/w1',
    <WorkflowShowcase workflow={workflow} adVideo={false} />,
  );
  return { calls, queryClient, user: userEvent.setup() };
}

describe('workflow showcase', () => {
  let restoreDialog: () => void;
  beforeEach(() => {
    restoreDialog = stubModalDialog();
  });
  afterEach(() => {
    restoreDialog();
    vi.unstubAllGlobals();
  });

  it('shows a reader the cover and the sample without any control', async () => {
    open({ [`GET ${SHOWCASE}`]: ok(FULL) }, { ...WORKFLOW, owned: false });

    expect(await screen.findByRole('img', { name: 'Cover image' })).toHaveAttribute(
      'src',
      'https://files/cover.png',
    );
    expect(screen.getByText('A finished caption')).toBeInTheDocument();
    expect(screen.queryByRole('button')).not.toBeInTheDocument();
  });

  it.each([
    ['there is nothing to show', ok(EMPTY)],
    ['the read fails', { status: 500, body: { status: 500 } }],
  ])('shows a reader nothing when %s', async (_case, reply) => {
    const { queryClient } = open({ [`GET ${SHOWCASE}`]: reply }, { ...WORKFLOW, owned: false });
    await settled(queryClient);

    expect(screen.queryByRole('region')).not.toBeInTheDocument();
  });

  it('lets the owner choose a cover from the library images', async () => {
    const image = {
      id: 'a1',
      kind: 'image',
      title: 'Logo',
      source: 'upload',
      mimeType: 'image/png',
      bytes: 1,
      createdAt: '2026-12-20T00:00:00Z',
      favorite: false,
      tags: [],
      missing: false,
      thumbnailUrl: 'https://files/logo.png',
    };
    const { calls, user } = open({
      [`GET ${SHOWCASE}`]: ok(EMPTY),
      'GET /api/v1/assets': ok({ items: [image], meta: { nextCursor: null, mark: 'm' } }),
      [`PUT ${COVER}`]: ok(FULL),
    });

    await user.click(await screen.findByRole('button', { name: 'Choose cover image' }));
    await user.click(await screen.findByRole('button', { name: 'Logo' }));

    expect(await screen.findByText('Cover saved.')).toBeInTheDocument();
    expect(screen.getByRole('img', { name: 'Cover image' })).toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(calls.find((call) => call.method === 'PUT')?.body).toEqual({ assetId: 'a1' });
  });

  it('keeps the picker open with the reason when a cover is refused', async () => {
    const { user } = open({
      [`GET ${SHOWCASE}`]: ok(EMPTY),
      'GET /api/v1/assets': ok({
        items: [{ id: 'a1', title: 'Logo', missing: false }],
        meta: { nextCursor: null, mark: 'm' },
      }),
      [`PUT ${COVER}`]: { status: 404, body: { status: 404, detail: 'Not in your library' } },
    });

    await user.click(await screen.findByRole('button', { name: 'Choose cover image' }));
    await user.click(await screen.findByRole('button', { name: 'Logo' }));

    expect(
      await within(screen.getByRole('dialog')).findByText('Not in your library'),
    ).toBeInTheDocument();
  });

  it('lets the owner remove the cover and the sample', async () => {
    const { calls, user } = open({
      [`GET ${SHOWCASE}`]: ok(FULL),
      [`DELETE ${COVER}`]: ok({ ...FULL, coverUrl: null, coverAssetId: null }),
      [`DELETE ${SAMPLE}`]: ok(EMPTY),
    });

    await user.click(await screen.findByRole('button', { name: 'Remove cover' }));
    expect(await screen.findByText('Cover removed.')).toBeInTheDocument();
    expect(screen.queryByRole('img', { name: 'Cover image' })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Remove sample result' }));
    expect(await screen.findByText('Sample result removed.')).toBeInTheDocument();
    expect(screen.queryByText('A finished caption')).not.toBeInTheDocument();
    expect(calls.filter((call) => call.method === 'DELETE')).toHaveLength(2);
  });

  async function openPin(routes: Record<string, Handler>) {
    const calls = stubApi({
      'GET /api/v1/workflows/w1': ok(WORKFLOW),
      [`GET ${SHOWCASE}`]: ok(EMPTY),
      ...routes,
    });
    renderRoute('/r', '/r', <PinSampleControl runId="r1" workflowId="w1" />);
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Use as sample result' }));
    const dialog = await screen.findByRole('dialog');
    const confirm = () => within(dialog).getByRole('button', { name: 'Use as sample result' });
    return { calls, user, dialog, confirm };
  }

  it('pins a run of the owner only after showing what others will see', async () => {
    const { calls, user, dialog, confirm } = await openPin({
      [`GET ${PREVIEW}`]: ok(preview('A finished caption', 'h1')),
      [`PUT ${SAMPLE}`]: ok(FULL),
    });

    expect(await within(dialog).findByText('A finished caption')).toBeInTheDocument();
    expect(
      within(dialog).getByText(/Anyone who can open this workflow will see/),
    ).toBeInTheDocument();
    expect(calls.some((call) => call.method === 'PUT')).toBe(false);
    await user.click(confirm());

    expect(
      await screen.findByText('This result is the sample of the workflow.'),
    ).toBeInTheDocument();
    expect(calls.find((call) => call.method === 'PUT')?.body).toEqual({
      runId: 'r1',
      contentHash: 'h1',
    });
  });

  it('shows the new result when it changed, and confirms that one', async () => {
    let changed = false;
    const { calls, user, dialog, confirm } = await openPin({
      [`GET ${PREVIEW}`]: () =>
        ok(changed ? preview('The new caption', 'h2') : preview('The old caption', 'h1')),
      [`PUT ${SAMPLE}`]: () => {
        if (changed) return ok(FULL);
        changed = true;
        return { status: 409, body: { status: 409, detail: 'The result changed' } };
      },
    });
    await within(dialog).findByText('The old caption');
    await user.click(confirm());

    expect(await within(dialog).findByText('The new caption')).toBeInTheDocument();
    expect(within(dialog).getByRole('alert')).toHaveTextContent('The result changed');
    expect(within(dialog).queryByText('The old caption')).not.toBeInTheDocument();
    await user.click(confirm());

    await waitFor(() =>
      expect(calls.filter((call) => call.method === 'PUT').at(-1)?.body).toEqual({
        runId: 'r1',
        contentHash: 'h2',
      }),
    );
  });

  it('cannot confirm a result that has no preview', async () => {
    const { calls, user, dialog, confirm } = await openPin({
      [`GET ${PREVIEW}`]: { status: 422, body: { status: 422, detail: 'Nothing to show' } },
    });

    expect(await within(dialog).findByText('Nothing to show')).toBeInTheDocument();
    expect(confirm()).toBeDisabled();
    await user.click(within(dialog).getByRole('button', { name: 'Cancel' }));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(calls.some((call) => call.method === 'PUT')).toBe(false);
  });

  it('offers no pin on a run of a workflow someone else owns', async () => {
    const calls = stubApi({ 'GET /api/v1/workflows/w1': ok({ ...WORKFLOW, owned: false }) });
    const { queryClient } = renderRoute(
      '/r',
      '/r',
      <PinSampleControl runId="r1" workflowId="w1" />,
    );
    await settled(queryClient);

    expect(screen.queryByRole('button')).not.toBeInTheDocument();
    expect(calls.some((call) => call.path === SHOWCASE)).toBe(false);
  });
});

describe('showcase on a card', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('prefers the cover, then a sample image, and falls back when the link is dead', () => {
    const cover = (showcase: ShowcaseResponse | undefined) => (
      <CardCover
        showcase={showcase}
        fallback={<img src="/art.jpg" alt="" />}
        className="c"
        imageClassName="i"
      />
    );
    const { container, rerender } = render(cover(FULL));
    const src = () => container.querySelector('img')?.getAttribute('src');
    expect(src()).toBe('https://files/cover.png');

    fireEvent.error(container.querySelector('img')!);
    expect(src()).toBe('/art.jpg');

    rerender(
      cover({
        ...EMPTY,
        sample: { files: [{ name: 'o.png', mime: 'image/png', url: 'https://files/o.png' }] },
      }),
    );
    expect(src()).toBe('https://files/o.png');

    rerender(cover(undefined));
    expect(src()).toBe('/art.jpg');
  });

  it('shows the sample text, but only says a structured one exists', () => {
    const { rerender } = render(<CardSample showcase={FULL} />);
    expect(screen.getByText('Sample result: A finished caption')).toBeInTheDocument();

    rerender(<CardSample showcase={{ ...EMPTY, sample: { text: '{"a":1}', files: [] } }} />);
    expect(screen.getByText('Sample result available')).toBeInTheDocument();
  });

  it('asks for at most 50 workflows a call', async () => {
    const calls = stubApi({ 'GET /api/v1/workflows/showcases': ok([FULL]) });
    function Probe() {
      const found = useShowcases([
        'w1',
        undefined,
        ...Array.from({ length: 60 }, (_, index) => `x${index}`),
      ]);
      return <p>{found.get('w1')?.coverUrl}</p>;
    }
    renderRoute('/p', '/p', <Probe />);

    await waitFor(() => expect(screen.getByText('https://files/cover.png')).toBeInTheDocument());
    expect(calls).toHaveLength(2);
  });
});
