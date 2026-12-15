import { openingKey } from './openingKey';

describe('openingKey', () => {
  it('shows no greeting while the stage is loading', () => {
    expect(openingKey({ isPending: true, isError: false, data: undefined })).toBeNull();
  });

  it('greets neutrally when the stage request failed', () => {
    expect(openingKey({ isPending: false, isError: true, data: undefined })).toBe(
      'chat.opening.neutral',
    );
  });

  it('greets by the stage the server returned, neutrally when it returned none', () => {
    const settled = (stage?: 'new' | 'activating' | 'returning' | 'neutral') =>
      openingKey({ isPending: false, isError: false, data: stage === undefined ? {} : { stage } });
    expect(settled('new')).toBe('chat.opening.new');
    expect(settled('activating')).toBe('chat.opening.activating');
    expect(settled('returning')).toBe('chat.opening.returning');
    expect(settled('neutral')).toBe('chat.opening.neutral');
    expect(settled(undefined)).toBe('chat.opening.neutral');
  });
});
