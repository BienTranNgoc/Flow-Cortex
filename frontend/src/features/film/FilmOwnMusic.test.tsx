import { act, fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Route } from 'react-router-dom';
import en from '../../locales/en/film.json';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
import { FakeXhr } from '../../test/fakeXhr';
import { FilmStartPage } from './FilmStartPage';

const FILMS = 'POST /api/v1/films';
const CREATED = { status: 201, body: { id: 'f1' } };
const { rights: RIGHTS, wait: WAIT } = en.music;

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
  renderRoute(
    '/films',
    '/films?story=Lamp',
    <FilmStartPage />,
    <Route path="/films/:id" element={<p>film page</p>} />,
  );
  const input = screen.getByLabelText('Your own music', { selector: 'input' });
  return { calls, input, user: userEvent.setup({ applyAccept: false }) };
}

const song = (name = 'My Secret Song.MP3') => new File(['ID3'], name, { type: 'audio/mpeg' });
const start = () => screen.getByRole('button', { name: /Make the storyboard/ });
const removal = () => screen.getByRole('button', { name: 'Remove My Secret Song.MP3' });
const starts = (calls: { method: string; path: string; body: unknown }[]) =>
  calls
    .filter((call) => call.method === 'POST' && call.path === '/api/v1/films')
    .map((call) => call.body as Record<string, unknown>);

/** Ends the upload under way, once `count` were begun. */
async function uploaded(count: number, status = 200) {
  await waitFor(() => expect(FakeXhr.instances).toHaveLength(count));
  act(() => FakeXhr.instances[count - 1]?.respond(status));
}

describe('own music of a new film', () => {
  beforeEach(() => {
    FakeXhr.instances.length = 0;
    vi.stubGlobal('XMLHttpRequest', FakeXhr);
  });
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it('starts once the music is uploaded, says what right it needs and never sends its name', async () => {
    const { calls, input, user } = open();
    await user.upload(input, song());

    expect(screen.getByText(RIGHTS)).toBeInTheDocument();
    expect(screen.getByText(WAIT)).toBeInTheDocument();
    expect(start()).toHaveAttribute('aria-disabled', 'true');
    await user.click(start());
    expect(starts(calls)).toEqual([]);
    await uploaded(1);
    expect(await screen.findByText('My Secret Song.MP3')).toBeInTheDocument();
    await user.click(start());

    expect(await screen.findByText('film page')).toBeInTheDocument();
    expect(starts(calls)).toEqual([expect.objectContaining({ story: 'Lamp', music: 'up1' })]);
    expect(calls.find((call) => call.path === '/api/v1/uploads')?.body).toEqual({
      fileName: 'music.mp3',
      size: 3,
    });
    expect(JSON.stringify(calls)).not.toContain('Secret');
  });

  it('sends no field for music when none was picked', async () => {
    const { calls, user } = open();
    // Neither the music nor a note to the writer shows: the story is the only field.
    expect(screen.queryByText(RIGHTS)).not.toBeInTheDocument();
    expect(screen.getAllByRole('textbox')).toHaveLength(1);
    await user.click(start());

    expect(await screen.findByText('film page')).toBeInTheDocument();
    expect(starts(calls)).toHaveLength(1);
    expect(starts(calls)[0]).not.toHaveProperty('music');
  });

  it('counts the field for music in the length of what is sent', async () => {
    const { calls, input, user } = open();
    await user.upload(input, song());
    await uploaded(1);
    await waitFor(() => expect(start()).toHaveAttribute('aria-disabled', 'false'));
    const others = JSON.stringify({
      requestKey: 'k'.repeat(36),
      story: '',
      style: '3d',
      frame: '16:9',
      pictures: [],
      characters: [],
      realPeople: null,
      note: null,
      wishedSecondsMin: null,
      wishedSecondsMax: null,
      ceilingCredits: 300,
    });
    // Without the music this story would just fit.
    const story = 'a'.repeat(50_000 - others.length);
    fireEvent.change(screen.getByLabelText('Story'), { target: { value: story } });

    await user.click(start());

    const over = ',"music":"up1"'.length;
    expect(await screen.findByRole('alert')).toHaveTextContent(`Cut ${over} characters.`);
    expect(starts(calls)).toEqual([]);
  });

  it('says nothing when the music is removed while it uploads, and stops the upload', async () => {
    const { input, user } = open();
    await user.upload(input, song());
    await waitFor(() => expect(FakeXhr.instances).toHaveLength(1));
    const abort = vi.spyOn(FakeXhr.instances[0] as FakeXhr, 'abort');

    await user.click(removal());

    expect(abort).toHaveBeenCalledOnce();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(screen.queryByText(RIGHTS)).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Your own music' })).toHaveFocus();
    expect(start()).toHaveAttribute('aria-disabled', 'false');
  });

  it('refuses another kind of file and lets one go that the store refuses', async () => {
    const { input, user } = open();
    await user.upload(input, song('words.txt'));
    expect(screen.getByRole('alert')).toHaveTextContent('Only MP3, WAV or M4A files');
    expect(FakeXhr.instances).toHaveLength(0);

    await user.upload(input, song());
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    await uploaded(1, 403);

    expect(await screen.findByRole('alert')).toHaveTextContent('“My Secret Song.MP3” could not be');
    expect(start()).toHaveAttribute('aria-disabled', 'false');
  });

  it('plays the file picked last', async () => {
    const { calls, input, user } = open();
    await user.upload(input, song());
    await uploaded(1);
    await user.upload(input, song('other.wav'));
    await uploaded(2);
    expect(await screen.findByText('other.wav')).toBeInTheDocument();
    await user.click(start());

    expect(await screen.findByText('film page')).toBeInTheDocument();
    expect(starts(calls)).toEqual([expect.objectContaining({ music: 'up2' })]);
  });

  it('lets nothing be taken back while the press waits for the price', async () => {
    let answer: () => void = () => undefined;
    const price = new Promise<void>((resolve) => (answer = resolve));
    const { calls, input, user } = open({
      'GET /api/v1/films/estimate': async () => {
        await price;
        return {
          status: 200,
          body: { expectedCredits: 130, highestCredits: 300, shootSecondCredits: 9 },
        };
      },
    });
    await user.upload(input, song());
    await uploaded(1);
    await waitFor(() => expect(start()).toHaveAttribute('aria-disabled', 'false'));
    expect(removal()).toBeEnabled();
    await user.click(start());

    expect(removal()).toBeDisabled();
    expect(input).toBeDisabled();
    expect(starts(calls)).toEqual([]);
    act(() => answer());

    expect(await screen.findByText('film page')).toBeInTheDocument();
    expect(starts(calls)).toEqual([expect.objectContaining({ music: 'up1', ceilingCredits: 300 })]);
  });

  it('makes no film of music that was taken back after a lost answer', async () => {
    const lost = { status: 502 };
    const none = { status: 422, body: { status: 422, detail: 'Tell a story.' } };
    const queue = [lost, lost, none, CREATED];
    const { calls, input, user } = open({ [FILMS]: () => queue.shift() ?? CREATED });
    await user.upload(input, song());
    await uploaded(1);
    await waitFor(() => expect(start()).toHaveAttribute('aria-disabled', 'false'));
    await user.click(start());
    await screen.findByRole('alert');

    await user.click(removal());
    await user.click(start());

    expect(await screen.findByText('film page')).toBeInTheDocument();
    const [first, , asked, last] = starts(calls);
    expect(first).toMatchObject({ story: 'Lamp', music: 'up1' });
    expect(asked).toMatchObject({ story: '' });
    expect(asked).not.toHaveProperty('music');
    expect(asked?.requestKey).toBe(first?.requestKey);
    expect(last).toMatchObject({ story: 'Lamp' });
    expect(last).not.toHaveProperty('music');
    expect(last?.requestKey).not.toBe(first?.requestKey);
  });
});
