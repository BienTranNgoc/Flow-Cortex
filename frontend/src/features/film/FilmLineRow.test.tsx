import type { Film, FilmItem, FilmLine, FilmScene } from '@flow-cortex/api-client';
import { act, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
import { FilmPage } from './FilmPage';
import {
  changedFilm,
  FILM_PATH,
  finishedFilm,
  redoableFilm,
  shotScene,
  triedScene,
} from './filmTestKit';
import { filmItems, pollInterval } from './filmModel';

const REWRITE = `PUT ${FILM_PATH}/lines/l1`;

/** `made` with this check on the first line. */
function checked(made: Film, check: FilmLine['check'] | null, sound: Partial<FilmItem> = {}): Film {
  const [first, ...rest] = made.scenes as [FilmScene, ...FilmScene[]];
  const lines = first.lines.map((line) => ({
    ...line,
    check: check as never,
    sound: { ...line.sound, ...sound },
  }));
  return { ...made, scenes: [{ ...first, lines }, ...rest] };
}

function show(body: Film) {
  stubApi({ [`GET ${FILM_PATH}`]: { status: 200, body } });
  renderRoute('/films/:id', '/films/f1', <FilmPage />);
}

async function openForm(rewrite: Handler) {
  const calls = stubApi({
    [`GET ${FILM_PATH}`]: { status: 200, body: redoableFilm() },
    [REWRITE]: rewrite,
  });
  renderRoute('/films/:id', '/films/f1', <FilmPage />);
  const user = userEvent.setup();
  await user.click(await screen.findByRole('button', { name: /Edit the words line of Mây/ }));
  const field = screen.getByRole('textbox', { name: /New words for Mây/ });
  return { calls, user, field };
}

const edit = () => screen.getByRole('button', { name: /Edit the words line of Mây/ });
const save = () => screen.getByRole('button', { name: /Save and read again/ });

describe('FilmLineRow', () => {
  it('opens the field with the words, their count and the focus', async () => {
    const { field } = await openForm({ status: 500 });

    expect(field).toHaveFocus();
    expect(field).toHaveValue('Đèn ơi 1');
    expect(field).toHaveAttribute('maxlength', '240');
    expect(field).toHaveAccessibleDescription('8/240 characters');
    expect(save()).toHaveTextContent('3');
  });

  it('gives the focus back to its button on cancel', async () => {
    const { user } = await openForm({ status: 500 });

    await user.click(screen.getByRole('button', { name: /Cancel/ }));

    expect(screen.queryByRole('textbox', { name: /New words/ })).toBeNull();
    expect(edit()).toHaveFocus();
  });

  it('closes once the server took the words and sends the try seen', async () => {
    const { calls, user, field } = await openForm({ status: 202, body: redoableFilm() });

    await user.clear(field);
    await user.type(field, 'Chờ ông nhé');
    await user.click(save());

    await waitFor(() => expect(screen.queryByRole('textbox', { name: /New words/ })).toBeNull());
    expect(edit()).toHaveFocus();
    expect(calls.filter((call) => call.method === 'PUT').map((call) => call.body)).toEqual([
      { words: 'Chờ ông nhé', after: 1, credits: 3 },
    ]);
  });

  it('keeps the text when the server refuses it', async () => {
    const { user, field } = await openForm({
      status: 422,
      body: { status: 422, code: 'FILM_WORDS_UNCHANGED', detail: 'Write other words.' },
    });

    await user.clear(field);
    await user.type(field, 'đèn ơi 1');
    await user.click(save());

    expect(await screen.findByRole('alert')).toHaveTextContent('Write other words.');
    expect(field).toHaveValue('đèn ơi 1');
  });
});

describe('the check of a line', () => {
  const NOTES = {
    HEARING: 'This line is being checked by ear.',
    GOOD: 'The voice says all the words.',
    BAD: /The voice may have words too many or missing\. Listen to it/,
    UNKNOWN: 'This line could not be checked. Please listen to it.',
  } as const;
  const strip = () => screen.getByRole('button', { name: /^Scene 1/ });

  it.each(['HEARING', 'GOOD', 'BAD', 'UNKNOWN'] as const)('says %s in words', async (check) => {
    show(checked(redoableFilm(), check));

    expect(await screen.findByText(NOTES[check])).toBeInTheDocument();
    for (const [other, text] of Object.entries(NOTES)) {
      if (other !== check) expect(screen.queryByText(text)).toBeNull();
    }
    expect(screen.queryByRole('alert')).toBeNull();
  });

  it('offers for a bad line the two buttons every line has, at the same price', async () => {
    show(checked(redoableFilm(), 'BAD'));

    await screen.findByText(NOTES.BAD);

    expect(edit()).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Read again.*line of Mây/ })).toHaveTextContent('3');
    expect(strip()).toHaveTextContent('Listen to the lines');
  });

  it('says nothing while the line is read again and for a film from before', async () => {
    show(checked(redoableFilm({ offers: [] }), null, { state: 'RUNNING', tries: 2 }));

    expect(await screen.findByText('This line is being read again.')).toBeInTheDocument();
    for (const text of Object.values(NOTES)) expect(screen.queryByText(text)).toBeNull();
    expect(strip()).not.toHaveTextContent('Listen to the lines');
  });

  it('names a bad line in the strip of a finished film, below what is more urgent', async () => {
    const film = (first: FilmScene) =>
      checked(finishedFilm({ scenes: [first, shotScene(2)] }), 'BAD');
    show(film(shotScene(1)));
    await screen.findByText(NOTES.BAD);
    expect(strip()).toHaveTextContent('Listen to the lines');
    expect(screen.getByRole('button', { name: /^Scene 2/ })).toHaveTextContent('Shot');
  });

  it.each([
    ['Shooting again', shotScene(1, 1, 1, { state: 'RUNNING', heardAt: '2026-12-28T00:00:00Z' })],
    ['Not shot again', shotScene(1, 1, 1, { failureCode: 'provider_timeout' })],
    ['Drawing a preview', triedScene({ state: 'RUNNING' })],
    ['Has a preview', triedScene()],
  ])('keeps "%s" in the strip above a bad line', async (state, first) => {
    show(checked(finishedFilm({ scenes: [first, shotScene(2)] }), 'BAD'));

    await screen.findByText(NOTES.BAD);

    expect(strip()).toHaveTextContent(state);
    expect(strip()).not.toHaveTextContent('Listen to the lines');
  });

  it('keeps a finished or failed film read while a line is heard, as no work in hand', () => {
    const heard = checked(changedFilm(), 'HEARING');

    expect(pollInterval(heard)).toBe(4000);
    expect(pollInterval({ ...heard, status: 'FAILED' })).toBe(4000);
    expect(pollInterval(checked(changedFilm(), 'BAD'))).toBe(false);
    expect(filmItems(heard)).toEqual(filmItems(checked(changedFilm(), null)));
  });

  it('keeps the message of a lost press when only the check changed', async () => {
    let current = checked(redoableFilm(), 'HEARING');
    stubApi({
      [`GET ${FILM_PATH}`]: () => ({ status: 200, body: current }),
      [`POST ${FILM_PATH}/items/l1/redo`]: { status: 502 },
    });
    const { queryClient } = renderRoute('/films/:id', '/films/f1', <FilmPage />);
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: /Read again.*line of Mây/ }));
    expect(await screen.findByRole('alert')).toHaveTextContent(/did not go through/);

    current = checked(redoableFilm(), 'BAD');
    await act(() => queryClient.refetchQueries());

    expect(await screen.findByText(NOTES.BAD)).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent(/did not go through/);
  });
});
