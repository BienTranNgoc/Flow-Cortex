import type { Film } from '@flow-cortex/api-client';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { renderRoute, stubApi } from '../../test/fakeApi';
import { FilmPage } from './FilmPage';
import { FilmPlayer } from './FilmPlayer';
import { film, FILM_PATH, NONE, scene } from './filmTestKit';

const LEVEL = 10 ** (-16 / 20);
const MUSIC = 'https://files.test/music?sig=1';

const line = (id: string, durationMs: number) => ({
  id,
  speakerId: 'c1',
  voice: 'Trúc Ly',
  words: `words of ${id}`,
  durationMs,
  sound: {
    state: 'DONE',
    url: `https://files.test/${id}.mp3`,
    failureCode: NONE,
    tries: 1,
    behind: false,
  } as const,
});

/** Line a sounds from 0.25 to 2.25 s, line b from 2.45 to 4.45 s; the scene lasts 6 s. */
const board = (over: Partial<Film> = {}) =>
  film({
    musicUrl: MUSIC,
    scenes: [scene(1, { lines: [line('a', 2000), line('b', 2000)] })],
    ...over,
  });

const sounding = new Set<HTMLMediaElement>();

/** jsdom plays nothing: an element sounds from `play` to `pause`, and a test moves its position. */
beforeEach(() => {
  sounding.clear();
  const media = HTMLMediaElement.prototype;
  vi.spyOn(media, 'paused', 'get').mockImplementation(function (this: HTMLMediaElement) {
    return !sounding.has(this);
  });
  vi.spyOn(media, 'play').mockImplementation(function (this: HTMLMediaElement) {
    sounding.add(this);
    this.dispatchEvent(new Event('play'));
    return Promise.resolve();
  });
  vi.spyOn(media, 'pause').mockImplementation(function (this: HTMLMediaElement) {
    sounding.delete(this);
  });
});

afterEach(() => {
  vi.useRealTimers();
  vi.restoreAllMocks();
});

const music = () => document.querySelector<HTMLAudioElement>('audio[loop]');
const voice = (id: string) => document.querySelector<HTMLAudioElement>(`audio[src*="/${id}.mp3"]`);
const scrub = () => screen.getByRole<HTMLInputElement>('slider', { name: 'Position' });
const at = () => Number(scrub().value);
const seek = (to: number) => fireEvent.change(scrub(), { target: { value: String(to) } });
const press = (name: string) => fireEvent.click(screen.getByRole('button', { name }));

describe('the sound of the storyboard', () => {
  let now = 0;

  beforeEach(() => {
    vi.useFakeTimers();
    vi.spyOn(performance, 'now').mockImplementation(() => now);
  });

  const pass = (ms: number) => {
    now += ms;
    act(() => {
      vi.advanceTimersByTime(ms);
    });
  };

  function open(shown: Film = board(), picked: number | null = null) {
    const onExpired = vi.fn();
    const page = (body: Film) => (
      <>
        <audio data-testid="other" />
        <FilmPlayer film={body} picked={picked} onWhole={() => {}} onExpired={onExpired} />
      </>
    );
    const { rerender } = render(page(shown));
    pass(100);
    return {
      onExpired,
      other: screen.getByTestId<HTMLAudioElement>('other'),
      readAgain: (body: Film) => rerender(page(body)),
    };
  }

  it('loops the music 16 dB lower from play to pause and lets it go on where it was', () => {
    open();
    expect(music()?.src).toBe(MUSIC);
    expect(music()?.paused).toBe(true);

    press('Play');
    expect(music()?.paused).toBe(false);
    expect(music()?.volume).toBeCloseTo(LEVEL);
    music()!.currentTime = 1.5;

    press('Pause');
    expect(music()?.paused).toBe(true);
    press('Play');
    expect(music()?.paused).toBe(false);
    expect(music()?.currentTime).toBe(1.5);
  });

  it('moves the music with the board, over and over when it is shorter', () => {
    open();
    const element = music()!;
    Object.defineProperty(element, 'duration', { value: 4 });

    seek(5);
    expect(element.currentTime).toBeCloseTo(1);

    element.currentTime = 0;
    fireEvent(element, new Event('loadedmetadata'));
    expect(element.currentTime).toBeCloseTo(1);
  });

  it('fades the music out in the last half second and stops it at the end', () => {
    open();
    seek(5.8);
    press('Play');
    expect(music()?.volume).toBeCloseTo(LEVEL * 0.4);

    pass(300);

    expect(at()).toBeCloseTo(6);
    expect(music()?.paused).toBe(true);
    press('Play');
    expect(music()?.volume).toBeCloseTo(LEVEL);
    expect(at()).toBe(0);
  });

  it('has no music for a film without any', () => {
    open(board({ musicUrl: NONE }));
    press('Play');
    expect(music()).toBeNull();
  });

  it('has no music for one picked scene', () => {
    open(board(), 0);
    press('Play');
    expect(music()).toBeNull();
  });

  it('leaves the music out where the volume cannot be set', () => {
    vi.spyOn(HTMLMediaElement.prototype, 'volume', 'get').mockReturnValue(1);
    open();
    press('Play');
    seek(1);

    expect(music()?.paused).toBe(true);
    expect(voice('a')?.paused).toBe(false);
  });

  it('goes on in silence when the music does not load', () => {
    const { onExpired } = open();
    press('Play');
    fireEvent.error(music()!);
    fireEvent.error(music()!);
    pass(100);

    expect(onExpired).toHaveBeenCalledTimes(1);
    expect(at()).toBeCloseTo(0.1);
  });

  it('mutes the music with the lines', () => {
    open();
    press('Play');
    seek(1);
    press('Mute');

    expect(music()?.muted).toBe(true);
    expect(voice('a')?.muted).toBe(true);
    expect(music()?.paused).toBe(false);
  });

  it('stops other sounds when it starts and when its sound comes back, not while muted', async () => {
    const { other } = open(board({ musicUrl: NONE }));
    await other.play();
    press('Play');
    expect(other.paused).toBe(true);

    press('Mute');
    await other.play();
    expect(screen.getByRole('button', { name: 'Pause' })).toBeInTheDocument();
    expect(other.paused).toBe(false);

    press('Unmute');
    expect(other.paused).toBe(true);
    expect(screen.getByRole('button', { name: 'Pause' })).toBeInTheDocument();
  });

  it('leaves another sound alone once it is paused', async () => {
    const { other } = open();
    press('Play');
    press('Pause');

    await act(() => other.play());
    pass(500);

    expect(other.paused).toBe(false);
    expect(music()?.paused).toBe(true);
    expect(at()).toBe(0);
  });

  it('stops with its music when something else starts, or when the page is hidden', async () => {
    const { other } = open();
    press('Play');
    await act(() => other.play());
    expect(screen.getByRole('button', { name: 'Play' })).toBeInTheDocument();
    expect(music()?.paused).toBe(true);

    press('Play');
    vi.spyOn(document, 'hidden', 'get').mockReturnValue(true);
    fireEvent(document, new Event('visibilitychange'));
    expect(screen.getByRole('button', { name: 'Play' })).toBeInTheDocument();
    expect(music()?.paused).toBe(true);
  });

  it('runs by the time that passed, not by the number of its ticks', () => {
    open(board({ scenes: [scene(1, { lines: [] })] }));
    press('Play');
    now += 1900;
    pass(100);

    expect(at()).toBeCloseTo(2);
  });

  it('waits for a line whose sound starts late and then follows it', () => {
    open();
    press('Play');
    for (let ticks = 0; ticks < 15; ticks += 1) pass(100);
    expect(voice('a')?.paused).toBe(false);
    expect(at()).toBeLessThan(0.4);
    expect(music()?.paused).toBe(false);
    expect(music()?.volume).toBeCloseTo(LEVEL);

    voice('a')!.currentTime = 1.2;
    pass(100);
    // The slider rounds 1.45 to a tenth.
    expect(at()).toBeGreaterThan(1.3);
    expect(at()).toBeLessThan(1.6);
  });

  it('goes on without a sound that does not come', () => {
    open();
    press('Play');
    seek(1);
    const silent = voice('a')!;
    for (let ticks = 0; ticks < 40; ticks += 1) pass(100);

    expect(silent.paused).toBe(true);
    expect(at()).toBeGreaterThan(1.5);
  });

  it('does not go back to a sound it gave up', () => {
    open();
    press('Play');
    seek(1);
    for (let ticks = 0; ticks < 40; ticks += 1) pass(100);
    const reached = at();
    press('Pause');
    press('Play');
    pass(100);

    expect(voice('a')?.paused).toBe(true);
    expect(at()).toBeGreaterThanOrEqual(reached);
  });

  it('does not start again by itself when it became longer after its end', () => {
    const { other, readAgain } = open();
    seek(5.9);
    press('Play');
    pass(200);
    expect(screen.getByRole('button', { name: 'Play' })).toBeInTheDocument();
    void other.play();

    readAgain(board({ scenes: [scene(1, { lines: [line('a', 2000), line('b', 6000)] })] }));
    pass(100);

    expect(screen.getByRole('button', { name: 'Play' })).toBeInTheDocument();
    expect(other.paused).toBe(false);
    press('Play');
    expect(at()).toBe(0);
  });

  it('stays at the same moment of the same line when an earlier one gets another length', () => {
    const { readAgain } = open();
    press('Play');
    seek(2.5);
    const sounds = voice('b');

    readAgain(board({ scenes: [scene(1, { lines: [line('a', 2600), line('b', 2000)] })] }));

    expect(voice('a')).toBeNull();
    expect(voice('b')).toBe(sounds);
    expect(voice('b')?.currentTime).toBeCloseTo(0.05);
    expect(at()).toBeCloseTo(3.1);
    expect(screen.getByRole('button', { name: 'Pause' })).toBeInTheDocument();
  });

  it('starts a line where the board was moved to, and none that is over by then', () => {
    open();
    press('Play');
    seek(1.3);
    expect(voice('a')?.currentTime).toBeCloseTo(1.05);

    seek(2.3);
    expect(voice('a')).toBeNull();
    seek(2.5);
    expect(voice('b')?.currentTime).toBeCloseTo(0.05);
  });

  it('goes on in the middle of a line after a pause and does not say a finished one again', () => {
    open();
    press('Play');
    seek(1.3);
    voice('a')!.currentTime = 1.4;
    press('Pause');
    expect(voice('a')?.paused).toBe(true);
    press('Play');
    expect(voice('a')?.paused).toBe(false);
    expect(voice('a')?.currentTime).toBe(1.4);

    fireEvent.ended(voice('a')!);
    press('Pause');
    press('Play');
    expect(voice('a')?.paused).toBe(true);
  });
});

describe('the storyboard on the film page', () => {
  it('sounds one line of the list at a time', async () => {
    stubApi({ [`GET ${FILM_PATH}`]: { status: 200, body: board() } });
    renderRoute('/films/:id', '/films/f1', <FilmPage />);
    const listen = await screen.findAllByRole('button', { name: /^Listen to the line of/ });
    const inList = (id: string) =>
      document.querySelector<HTMLAudioElement>(`.film-line [src*="/${id}.mp3"]`);

    fireEvent.click(listen[0]!);
    expect(inList('a')?.paused).toBe(false);
    fireEvent.click(listen[1]!);

    expect(inList('b')?.paused).toBe(false);
    expect(inList('a')?.paused).toBe(true);
  });

  it('keeps its music when a line starts and stops it for another sound', async () => {
    const calls = stubApi({ [`GET ${FILM_PATH}`]: () => ({ status: 200, body: board() }) });
    renderRoute('/films/:id', '/films/f1', <FilmPage />);
    fireEvent.click(await screen.findByRole('button', { name: 'Play' }));
    await waitFor(() => expect(music()?.paused).toBe(false));
    const inBoard = () => document.querySelector<HTMLAudioElement>('.film-player [src*="/a.mp3"]');

    seek(1);
    expect(inBoard()?.paused).toBe(false);
    expect(music()?.paused).toBe(false);

    fireEvent.click(screen.getAllByRole('button', { name: /^Listen to the line of/ })[0]!);
    await waitFor(() => expect(music()?.paused).toBe(true));
    expect(inBoard()?.paused).toBe(true);
    expect(screen.getByRole('button', { name: 'Play' })).toBeInTheDocument();
    expect(calls.filter((call) => call.method !== 'GET')).toEqual([]);
  });
});
