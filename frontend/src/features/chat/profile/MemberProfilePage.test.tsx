import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { renderRoute, stubApi, type Handler } from '../../../test/fakeApi';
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
  renderRoute('/chat/profile', '/chat/profile', <MemberProfilePage />);
  return calls;
}

afterEach(() => {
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
