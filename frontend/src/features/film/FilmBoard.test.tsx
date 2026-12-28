import type { FilmLine } from '@flow-cortex/api-client';
import { fireEvent, render, screen } from '@testing-library/react';
import { boardTimes } from './filmModel';
import { FilmPlayer } from './FilmPlayer';
import { film, NONE, scene } from './filmTestKit';

const line = (id: string, words: string, durationMs: number): FilmLine => ({
  id,
  speakerId: 'c1',
  voice: 'Trúc Ly',
  words,
  durationMs,
  sound: {
    state: 'DONE',
    url: `https://files.test/${id}.mp3`,
    failureCode: NONE,
    tries: 1,
    behind: false,
  },
});

/** Lines of 3 s and 3.95 s need 7.8 s with the lead, the gap and the tail, more than the scene's 6. */
const timed = [line('a', 'first words', 3000), line('b', 'last words', 3950)];

function open(lines: FilmLine[] = timed) {
  const { container } = render(
    <>
      <audio data-testid="other" />
      <FilmPlayer
        film={film({ scenes: [scene(1, { lines })] })}
        picked={null}
        onWhole={() => {}}
        onExpired={() => {}}
      />
    </>,
  );
  return {
    scrub: screen.getByRole('slider', { name: 'Position' }),
    caption: () => container.querySelector('.film-caption'),
  };
}

describe('the storyboard player', () => {
  it('gives each line its own length and makes the scene long enough', () => {
    const { scrub, caption } = open();

    expect(Number(scrub.getAttribute('max'))).toBeCloseTo(7.8);
    for (let second = 0; second < 3; second += 1) fireEvent.keyDown(scrub, { key: 'ArrowRight' });
    expect(caption()).toHaveTextContent('Mây: first words');
    fireEvent.keyDown(scrub, { key: 'ArrowRight' });
    expect(caption()).toHaveTextContent('Mây: last words');
  });

  it('gives a line without a sound the time to read it', () => {
    const lines = [line('a', 'x'.repeat(42), NONE), line('b', 'short', NONE)];

    const times = boardTimes(scene(1, { seconds: 4, lines }));

    expect(times.lengths).toEqual([3, 1.5]);
    expect(times.starts[0]).toBeCloseTo(0.25);
    expect(times.starts[1]).toBeCloseTo(3.45);
    expect(times.seconds).toBeCloseTo(5.35);
    expect(boardTimes(scene(1, { lines: [] })).seconds).toBe(6);
  });

  it('shows a long line in parts behind its speaker, and tells it whole and once', () => {
    const words = Array.from({ length: 20 }, (_, index) => `w${index + 1}`).join(' ');
    const { scrub, caption } = open([line('a', words, 4000)]);
    const parts = [
      ['1', 'w1 w2 w3 w4 w5 w6 w7'],
      ['2', 'w8 w9 w10 w11 w12 w13 w14'],
      ['4', 'w15 w16 w17 w18 w19 w20'],
    ];

    for (const [second, part] of parts) {
      fireEvent.change(scrub, { target: { value: second } });
      expect(caption()?.textContent).toBe(`Mây: ${part}`);
      expect(screen.getAllByText(`Mây: ${words}`)).toHaveLength(1);
    }
    expect(caption()).toHaveAttribute('aria-hidden', 'true');
  });

  it('stops when something else starts to sound', () => {
    open();
    fireEvent.click(screen.getByRole('button', { name: 'Play' }));
    expect(screen.getByRole('button', { name: 'Pause' })).toBeInTheDocument();

    fireEvent.play(screen.getByTestId('other'));

    expect(screen.getByRole('button', { name: 'Play' })).toBeInTheDocument();
  });
});
