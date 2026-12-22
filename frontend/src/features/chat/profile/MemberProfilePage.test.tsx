import { setToken } from '@flow-cortex/api-client';
import { act, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { AccountCacheReset } from '../../../app/AccountCacheReset';
import { renderRoute, stubApi, type FakeReply, type Handler } from '../../../test/fakeApi';
import { jwt } from '../../../test/jwt';
import { MemberProfilePage } from './MemberProfilePage';

const PROFILE = '/api/v1/chat/profile';
const MEMORY = '/api/v1/chat/memory';
const STORED = {
  answers: { aiLevel: 'beginner', industries: ['sales'], contentTypes: null, usageType: null },
  stage: 'returning',
  instructions: 'Short answers',
};
const FACTS = {
  items: [{ id: 'f1', topic: 'brand', label: 'Shop', value: 'Lan Coffee', source: 'learned' }],
  enabled: true,
  memberEnabled: true,
};

function renderPage(routes: Record<string, Handler> = {}) {
  const calls = stubApi({
    [`GET ${PROFILE}`]: { status: 200, body: STORED },
    [`GET ${MEMORY}`]: { status: 200, body: FACTS },
    ...routes,
  });
  renderRoute(
    '/chat/profile',
    '/chat/profile',
    <>
      <AccountCacheReset />
      <MemberProfilePage />
    </>,
  );
  return calls;
}

afterEach(() => {
  setToken(null);
  vi.unstubAllGlobals();
});

describe('MemberProfilePage', () => {
  it('lists every part the assistant uses, each with where to change it', async () => {
    renderPage();

    expect(await screen.findByRole('textbox', { name: /What should Nodi keep in mind/ })).toHaveValue(
      'Short answers',
    );
    expect(screen.getByText("I'm just starting out")).toBeInTheDocument();
    expect(screen.getAllByText('Not answered')).toHaveLength(2);
    expect(screen.getByText('You have already run workflows.')).toBeInTheDocument();
    expect(await screen.findByText(/Lan Coffee/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Change answers' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'See your runs' })).toHaveAttribute('href', '/runs');
    expect(screen.getByRole('link', { name: 'Change what Nodi remembers' })).toHaveAttribute('href', '/chat/memory');
  });

  it('saves instructions, and removes them when the box is emptied', async () => {
    const calls = renderPage({
      [`PUT ${PROFILE}/instructions`]: () => ({ status: 200, body: calls.at(-1)?.body }),
    });
    const box = await screen.findByRole('textbox', { name: /What should Nodi keep in mind/ });
    const save = screen.getByRole('button', { name: 'Save' });
    expect(save).toBeDisabled();

    await userEvent.type(box, '!');
    await userEvent.click(save);
    expect(await screen.findByText(/^Saved\./)).toBeInTheDocument();

    await userEvent.clear(box);
    await userEvent.click(save);
    expect(await screen.findByText(/^Removed\./)).toBeInTheDocument();
    expect(calls.filter((call) => call.method === 'PUT').map((call) => call.body)).toEqual([
      { text: 'Short answers!' },
      { text: '' },
    ]);
  });

  it('keeps what is typed while a save is under way', async () => {
    let finish: (reply: FakeReply) => void = () => {};
    renderPage({
      [`PUT ${PROFILE}/instructions`]: () => new Promise<FakeReply>((resolve) => (finish = resolve)),
    });
    const box = await screen.findByRole('textbox', { name: /What should Nodi keep in mind/ });
    const save = screen.getByRole('button', { name: 'Save' });

    await userEvent.type(box, '!');
    await userEvent.click(save);
    await userEvent.type(box, ' And friendly');
    finish({ status: 200, body: { text: 'Short answers!' } });

    await waitFor(() => expect(save).toBeEnabled());
    expect(save).toHaveTextContent('Save');
    expect(box).toHaveValue('Short answers! And friendly');
  });

  it("starts over when another account takes the tab, so one member's text cannot reach the other", async () => {
    setToken(jwt('a'), true);
    let instructions = 'Of member a';
    const calls = renderPage({
      [`GET ${PROFILE}`]: () => ({ status: 200, body: { ...STORED, instructions } }),
    });
    const box = await screen.findByDisplayValue('Of member a');
    await userEvent.type(box, ', not saved yet');

    instructions = 'Of member b';
    act(() => setToken(jwt('b'), true));

    expect(await screen.findByDisplayValue('Of member b')).toBeInTheDocument();
    expect(screen.queryByDisplayValue(/Of member a/)).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
    expect(calls.filter((call) => call.method === 'PUT')).toEqual([]);
  });

  it("keeps a save that ends after an account switch out of the new account's profile", async () => {
    setToken(jwt('a'), true);
    let instructions = 'Of member a';
    let finish: (reply: FakeReply) => void = () => {};
    renderPage({
      [`GET ${PROFILE}`]: () => ({ status: 200, body: { ...STORED, instructions } }),
      [`PUT ${PROFILE}/instructions`]: () => new Promise<FakeReply>((resolve) => (finish = resolve)),
    });
    await userEvent.type(await screen.findByDisplayValue('Of member a'), '!');
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));

    instructions = 'Of member b';
    act(() => setToken(jwt('b'), true));
    await screen.findByDisplayValue('Of member b');
    await act(async () => {
      finish({ status: 200, body: { text: 'Of member a!' } });
      await new Promise((resolve) => setTimeout(resolve, 20));
    });

    expect(screen.getByRole('textbox', { name: /What should Nodi keep in mind/ })).toHaveValue(
      'Of member b',
    );
    // Enabled only when the box differs from the cached profile, which would then hold member a's text.
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
  });

  it('refuses instructions past the limit and shows why a save failed', async () => {
    renderPage({
      [`GET ${PROFILE}`]: { status: 200, body: { ...STORED, instructions: 'x'.repeat(1500) } },
      [`PUT ${PROFILE}/instructions`]: { status: 500, body: { status: 500, detail: 'Try later.' } },
    });
    const box = await screen.findByRole('textbox', { name: /What should Nodi keep in mind/ });

    await userEvent.type(box, 'y');
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
    expect(screen.getByText('Instructions can have at most 1500 characters.')).toBeInTheDocument();

    await userEvent.type(box, '{Backspace}{Backspace}');
    await userEvent.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Try later.');
  });

  it('changes the onboarding answers in place', async () => {
    let answers: unknown = STORED.answers;
    const calls = renderPage({
      [`GET ${PROFILE}`]: () => ({ status: 200, body: { ...STORED, answers } }),
      'PATCH /api/v1/onboarding/quiz': () => {
        answers = calls.at(-1)?.body;
        return { status: 200, body: {} };
      },
    });

    await userEvent.click(await screen.findByRole('button', { name: 'Change answers' }));
    await userEvent.click(screen.getByRole('radio', { name: 'I build AI products' }));
    await userEvent.click(screen.getByRole('checkbox', { name: 'Sales' }));
    await userEvent.click(screen.getAllByRole('button', { name: 'Save' }).at(-1) as HTMLElement);

    await waitFor(() => expect(screen.getByRole('button', { name: 'Change answers' })).toHaveFocus());
    expect(screen.getByText('I build AI products')).toBeInTheDocument();
    expect(answers).toEqual({ aiLevel: 'builder', industries: null, contentTypes: null, usageType: null });
  });

  it('tells the facts an answer uses from the older ones it leaves out', async () => {
    const fact = (value: string) => ({ ...FACTS.items[0], id: value, value });
    const items = ['newest', 'second', 'oldest'].map(fact);
    renderPage({ [`GET ${MEMORY}`]: { status: 200, body: { ...FACTS, items, factsPerTurn: 2 } } });

    const used = await screen.findByRole('list', { name: 'Used in answers now' });
    expect(within(used).getAllByRole('listitem').map((item) => item.textContent)).toEqual([
      'Shop: newest',
      'Shop: second',
    ]);
    const unused = screen.getByRole('list', { name: 'Remembered but not used now' });
    expect(within(unused).getAllByRole('listitem').map((item) => item.textContent)).toEqual(['Shop: oldest']);
    expect(screen.getByText(/the 2 most recently changed facts/)).toBeInTheDocument();
  });

  it('says that facts are not used while remembering is off', async () => {
    renderPage({ [`GET ${MEMORY}`]: { status: 200, body: { ...FACTS, memberEnabled: false } } });

    expect(await screen.findByText('Remembering is off, so Nodi does not use these facts.')).toBeInTheDocument();
  });

  it('offers a retry when a part does not load', async () => {
    let failing = true;
    renderPage({
      [`GET ${PROFILE}`]: () => (failing ? { status: 500, body: { status: 500 } } : { status: 200, body: STORED }),
    });

    const retry = await screen.findByRole('button', { name: 'Retry' });
    failing = false;
    await userEvent.click(retry);

    expect(await screen.findByDisplayValue('Short answers')).toBeInTheDocument();
  });
});
