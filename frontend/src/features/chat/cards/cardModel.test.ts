import { expiryOf, readCard, readEstimate } from './cardModel';

const BASE = { type: 'run', workflowName: 'Echo', state: 'pending', estimatedCredits: 12 };

describe('readCard', () => {
  it('reads the estimate breakdown and the expiry of a priced card', () => {
    const card = readCard({
      ...BASE,
      estimate: {
        totalCredits: 12,
        steps: [
          { order: 1, type: 'generate_storyboard', credits: 4 },
          { order: 2, type: 'render_video', credits: 8 },
        ],
      },
      expiresAt: '2026-12-07T10:30:00Z',
    });

    expect(card?.estimate).toEqual({
      totalCredits: 12,
      steps: [
        { order: 1, type: 'generate_storyboard', credits: 4 },
        { order: 2, type: 'render_video', credits: 8 },
      ],
    });
    expect(card?.expiresAt).toBe('2026-12-07T10:30:00Z');
    expect(card?.estimatedCredits).toBe(12);
  });

  it('reads a card from before cards were priced as having no estimate and no expiry', () => {
    const card = readCard(BASE);

    expect(card?.estimate).toBeNull();
    expect(card?.expiresAt).toBeNull();
    expect(card?.estimatedCredits).toBe(12);
  });

  it('reads the answers of an input form and skips a malformed one', () => {
    const card = readCard({ ...BASE, answers: [{ label: 'Topic', value: 'Tea' }, { value: 'x' }] });

    expect(card?.answers).toEqual([{ label: 'Topic', value: 'Tea' }]);
    expect(readCard(BASE)?.answers).toEqual([]);
  });

  it('ignores a malformed estimate or expiry instead of failing the card', () => {
    const card = readCard({ ...BASE, estimate: 'free', expiresAt: 7 });

    expect(card?.estimate).toBeNull();
    expect(card?.expiresAt).toBeNull();
  });
});

describe('readEstimate', () => {
  it('needs a numeric total and keeps only well-formed steps', () => {
    expect(readEstimate({ steps: [] })).toBeNull();
    expect(readEstimate(null)).toBeNull();
    expect(
      readEstimate({ totalCredits: 5, steps: [{ order: 1, type: 'echo', credits: 5 }, { type: 'x' }, 'no'] }),
    ).toEqual({ totalCredits: 5, steps: [{ order: 1, type: 'echo', credits: 5 }] });
    expect(readEstimate({ totalCredits: 5 })).toEqual({ totalCredits: 5, steps: [] });
  });
});

describe('expiryOf', () => {
  it('is the time of a valid expiry and null otherwise', () => {
    expect(expiryOf({ expiresAt: '2026-12-07T10:30:00Z' })).toBe(Date.parse('2026-12-07T10:30:00Z'));
    expect(expiryOf({ expiresAt: null })).toBeNull();
    expect(expiryOf({ expiresAt: 'soon' })).toBeNull();
  });
});
