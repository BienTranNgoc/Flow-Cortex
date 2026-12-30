import { act, fireEvent, render, renderHook, screen } from '@testing-library/react';
import { FilmPlayer } from './FilmPlayer';
import { film, NONE, scene } from './filmTestKit';
import { useStableUrl } from './useStableUrl';

describe('useStableUrl', () => {
  it('keeps the first link of a file over a new signature, until it fails', () => {
    const { result, rerender } = renderHook(({ url }) => useStableUrl(url), {
      initialProps: { url: 'https://files.test/a.mp4?sig=1' },
    });

    rerender({ url: 'https://files.test/a.mp4?sig=2' });
    expect(result.current.src).toBe('https://files.test/a.mp4?sig=1');

    act(() => result.current.renew());
    expect(result.current.src).toBe('https://files.test/a.mp4?sig=2');

    rerender({ url: 'https://files.test/b.mp4?sig=1' });
    expect(result.current.src).toBe('https://files.test/b.mp4?sig=1');
  });
});

describe('FilmPlayer', () => {
  it('moves the storyboard with the keyboard on the scrub bar', () => {
    render(<FilmPlayer film={film()} picked={null} onWhole={() => {}} onExpired={() => {}} />);
    const scrub = screen.getByRole('slider', { name: 'Position' });

    fireEvent.keyDown(scrub, { key: 'ArrowRight' });
    expect(scrub).toHaveValue('1');
    fireEvent.keyDown(scrub, { key: 'ArrowRight', shiftKey: true });
    expect(scrub).toHaveValue('6');
    fireEvent.keyDown(scrub, { key: 'End' });
    expect(scrub).toHaveValue('12');
    fireEvent.keyDown(scrub, { key: 'Home' });
    expect(scrub).toHaveValue('0');
    expect(screen.getByRole('img', { name: 'Storyboard, scene 1' })).toBeInTheDocument();
  });

  it("marks a narrator's words as Vietnamese, but not the word for the narrator", () => {
    const told = scene(1);
    const [line] = told.lines;
    const shown = film({ scenes: [{ ...told, lines: [{ ...line!, speakerId: NONE }] }] });

    render(<FilmPlayer film={shown} picked={null} onWhole={() => {}} onExpired={() => {}} />);

    const both = screen.getAllByText('Đèn ơi 1');
    expect(both).toHaveLength(2);
    for (const words of both) {
      expect(words).toHaveAttribute('lang', 'vi');
      expect(words.closest('p')).toHaveTextContent('Narrator: Đèn ơi 1');
      expect(words.parentElement?.closest('[lang="vi"]')).toBeNull();
    }
  });
});
