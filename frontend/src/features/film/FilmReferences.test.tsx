import { act, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { Route } from 'react-router-dom';
import en from '../../locales/en/film.json';
import viTexts from '../../locales/vi/film.json';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
import { FakeXhr } from '../../test/fakeXhr';
import { FilmStartPage } from './FilmStartPage';
import { shrinkPicture } from './shrinkPicture';

const FILMS = 'POST /api/v1/films';
const CREATED = { status: 201, body: { id: 'f1' } };
const { confirmation: CONFIRMATION, need: NEED } = en.references;

function open(routes: Record<string, Handler> = {}) {
  let uploads = 0;
  const calls = stubApi({
    'GET /api/v1/films/estimate': {
      status: 200,
      body: { expectedCredits: 130, highestCredits: 300, shootSecondCredits: 9 },
    },
    'POST /api/v1/uploads': () => ({
      status: 201,
      body: { uploadId: `up${++uploads}`, url: 'https://files.test/put', headers: {} },
    }),
    [FILMS]: CREATED,
    ...routes,
  });
  const { container } = renderRoute(
    '/films',
    '/films?story=Lamp',
    <FilmStartPage />,
    <Route path="/films/:id" element={<p>film page</p>} />,
  );
  const input = container.querySelector('input[type="file"]') as HTMLInputElement;
  return { calls, input, user: userEvent.setup() };
}

const image = () => new File(['x'], 'my secret name.png', { type: 'image/png' });
const start = () => screen.getByRole('button', { name: /Make the storyboard/ });
const starts = (calls: { method: string; path: string; body: unknown }[]) =>
  calls
    .filter((call) => call.method === 'POST' && call.path === '/api/v1/films')
    .map((call) => call.body as Record<string, unknown>);

/** Ends every upload under way, once `count` were begun. */
async function uploaded(count: number, status = 200) {
  await waitFor(() => expect(FakeXhr.instances).toHaveLength(count));
  act(() => {
    FakeXhr.instances.filter((xhr) => xhr.status === 0).forEach((xhr) => xhr.respond(status));
  });
}

describe('reference pictures of a new film', () => {
  const drawn = { fillStyle: '', fillRect: vi.fn(), drawImage: vi.fn() };
  let sizes: number[][] = [];

  beforeEach(() => {
    sizes = [];
    FakeXhr.instances.length = 0;
    vi.stubGlobal('XMLHttpRequest', FakeXhr);
    vi.stubGlobal(
      'createImageBitmap',
      vi.fn(async () => ({ width: 4000, height: 2000, close: () => undefined })),
    );
    URL.createObjectURL = vi.fn(() => 'blob:preview');
    URL.revokeObjectURL = vi.fn();
    vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(drawn as never);
    vi.spyOn(HTMLCanvasElement.prototype, 'toBlob').mockImplementation(function (
      this: HTMLCanvasElement,
      done: BlobCallback,
    ) {
      sizes.push([this.width, this.height]);
      done(new Blob(['jpeg']));
    });
  });
  afterEach(() => {
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  it('shrinks a picture to 1,536 px and gives it a name of its own', async () => {
    const small = await shrinkPicture(image());

    expect(sizes).toEqual([[1536, 768]]);
    expect(small.name).toBe('picture.jpg');
    expect(small.type).toBe('image/jpeg');
  });

  it('starts only once the upload is done, the question answered and the use confirmed', async () => {
    const { calls, input, user } = open();
    await user.upload(input, image());
    expect(start()).toHaveAttribute('aria-disabled', 'true');
    expect(screen.getByText(NEED.upload)).toBeInTheDocument();
    await uploaded(1);

    expect(await screen.findByText(NEED.answer)).toBeInTheDocument();
    await user.click(start());
    await user.click(screen.getByRole('radio', { name: 'Yes' }));
    expect(screen.getByText(NEED.people)).toBeInTheDocument();
    await user.click(screen.getByRole('checkbox', { name: 'Picture 1' }));
    expect(screen.getByText(NEED.confirmation)).toBeInTheDocument();
    await user.click(start());
    expect(starts(calls)).toEqual([]);
    await user.click(screen.getByRole('checkbox', { name: CONFIRMATION }));
    await user.click(start());

    expect(await screen.findByText('film page')).toBeInTheDocument();
    expect(starts(calls)).toEqual([
      expect.objectContaining({
        pictures: ['up1'],
        realPeople: {
          shown: true,
          pictures: ['up1'],
          confirmation: CONFIRMATION,
          language: 'en',
        },
      }),
    ]);
    expect(JSON.stringify(calls)).not.toContain('secret');
  });

  it('takes the answer back when a picture is added', async () => {
    const { input, user } = open();
    await user.upload(input, image());
    await uploaded(1);
    await user.click(screen.getByRole('radio', { name: 'No' }));
    await waitFor(() => expect(start()).toHaveAttribute('aria-disabled', 'false'));

    await user.upload(input, image());
    await uploaded(2);

    expect(await screen.findByText(NEED.answer)).toBeInTheDocument();
    expect(screen.getByRole('radio', { name: 'No' })).not.toBeChecked();
    expect(start()).toHaveAttribute('aria-disabled', 'true');
  });

  it('keeps six pictures, and lets one go that the store refuses', async () => {
    const { input, user } = open();
    await user.upload(
      input,
      Array.from({ length: 7 }, () => image()),
    );

    expect(screen.getAllByRole('button', { name: /^Remove Picture/ })).toHaveLength(6);
    expect(screen.getByRole('alert')).toHaveTextContent('At most 6 reference pictures.');
    expect(screen.getByRole('button', { name: /Reference pictures/ })).toBeDisabled();
    await uploaded(6, 403);

    expect(await screen.findByText(/“my secret name.png” could not be/)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^Remove Picture/ })).not.toBeInTheDocument();
  });

  it('sends a changed set of pictures with a new key after a refused press', async () => {
    const queue = [{ status: 422, body: { status: 422, detail: 'Picture 1 is gone.' } }, CREATED];
    const { calls, input, user } = open({ [FILMS]: () => queue.shift() ?? CREATED });
    await user.upload(input, image());
    await uploaded(1);
    await user.click(screen.getByRole('radio', { name: 'No' }));
    await waitFor(() => expect(start()).toHaveAttribute('aria-disabled', 'false'));
    await user.click(start());
    expect(await screen.findByRole('alert')).toHaveTextContent('Picture 1 is gone.');

    await user.click(screen.getByRole('button', { name: 'Remove Picture 1' }));
    await user.click(start());

    expect(await screen.findByText('film page')).toBeInTheDocument();
    const [first, second] = starts(calls);
    expect(first).toMatchObject({ pictures: ['up1'], realPeople: { shown: false } });
    expect(second).toMatchObject({ pictures: [], realPeople: null });
    expect(second?.requestKey).not.toBe(first?.requestKey);
  });

  it('makes no film of a picture that was taken back after a lost answer', async () => {
    const lost = { status: 502 };
    const none = { status: 422, body: { status: 422, detail: 'Tell a story.' } };
    const queue = [lost, lost, none, CREATED];
    const { calls, input, user } = open({ [FILMS]: () => queue.shift() ?? CREATED });
    await user.upload(input, image());
    await uploaded(1);
    await user.click(screen.getByRole('radio', { name: 'No' }));
    await waitFor(() => expect(start()).toHaveAttribute('aria-disabled', 'false'));
    await user.click(start());
    await screen.findByRole('alert');

    await user.click(screen.getByRole('button', { name: 'Remove Picture 1' }));
    expect(screen.getByRole('button', { name: /Reference pictures/ })).toHaveFocus();
    await user.click(start());

    expect(await screen.findByText('film page')).toBeInTheDocument();
    const [first, , asked, last] = starts(calls);
    expect(first).toMatchObject({ story: 'Lamp', pictures: ['up1'] });
    expect(asked).toMatchObject({ story: '', pictures: [], realPeople: null });
    expect(asked?.requestKey).toBe(first?.requestKey);
    expect(last).toMatchObject({ story: 'Lamp', pictures: [] });
    expect(last?.requestKey).not.toBe(first?.requestKey);
  });

  it('says nothing of an upload that fails after its picture was removed', async () => {
    const { input, user } = open();
    await user.upload(input, image());
    await waitFor(() => expect(FakeXhr.instances).toHaveLength(1));
    await user.click(screen.getByRole('button', { name: 'Remove Picture 1' }));

    await uploaded(1, 403);

    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:preview');
  });

  it('shows the very words the server stores', () => {
    const source = readFileSync(
      resolve(
        process.cwd(),
        '../backend/modules/film/src/main/java/com/flowcortex/film/domain/PeopleConsent.java',
      ),
      'utf8',
    );

    expect(source).toContain(`VI("vi", "${viTexts.references.confirmation}")`);
    expect(source).toContain(`EN("en", "${CONFIRMATION}")`);
  });
});
