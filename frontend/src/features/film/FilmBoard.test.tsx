import { fireEvent, render, screen } from '@testing-library/react';
import { FilmPlayer } from './FilmPlayer';
import { film, NONE, scene } from './filmTestKit';

const line = (id: string, words: string, durationMs: number) => ({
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
  } as const,
});

/** Lines of 3 s and 3.95 s need 7.4 s with the lead and the gap, more than the scene's 6. */
const timed = film({
  scenes: [scene(1, { lines: [line('a', 'first words', 3000), line('b', 'last words', 3950)] })],
});

function open() {
  render(
    <>
      <audio data-testid="other" />
      <FilmPlayer film={timed} picked={null} onWhole={() => {}} onExpired={() => {}} />
    </>,
  );
  return screen.getByRole('slider', { name: 'Position' });
}

describe('the storyboard player', () => {
  it('gives each line its own length and makes the scene long enough', () => {
    const scrub = open();

    expect(Number(scrub.getAttribute('max'))).toBeCloseTo(7.4);
    for (let second = 0; second < 3; second += 1) fireEvent.keyDown(scrub, { key: 'ArrowRight' });
    expect(screen.getByText('Mây: first words')).toBeInTheDocument();
    fireEvent.keyDown(scrub, { key: 'ArrowRight' });
    expect(screen.getByText('Mây: last words')).toBeInTheDocument();
  });

  it('stops when something else starts to sound', () => {
    open();
    fireEvent.click(screen.getByRole('button', { name: 'Play' }));
    expect(screen.getByRole('button', { name: 'Pause' })).toBeInTheDocument();

    fireEvent.play(screen.getByTestId('other'));

    expect(screen.getByRole('button', { name: 'Play' })).toBeInTheDocument();
  });
});
