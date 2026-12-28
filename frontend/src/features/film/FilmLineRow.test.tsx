import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type Handler } from '../../test/fakeApi';
import { FilmPage } from './FilmPage';
import { FILM_PATH, redoableFilm } from './filmTestKit';

const REWRITE = `PUT ${FILM_PATH}/lines/l1`;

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
