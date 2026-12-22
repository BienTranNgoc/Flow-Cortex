import {
  clearChatStorage,
  forgetThread,
  MAX_QUEUED,
  readDraft,
  readQueue,
  writeDraft,
  writeQueue,
} from './chatStorage';

const message = (key: string) => ({ key, text: `text ${key}`, attachments: [] });

describe('chatStorage', () => {
  it('keeps a draft and a queue per conversation and forgets one without touching the other', () => {
    writeDraft('c1', 'one');
    writeDraft('c2', 'two');
    writeQueue('c1', [message('k1')]);

    expect(readDraft('c1')).toBe('one');
    expect(readQueue('c1')).toEqual([message('k1')]);
    forgetThread('c1');

    expect(readDraft('c1')).toBe('');
    expect(readQueue('c1')).toEqual([]);
    expect(readDraft('c2')).toBe('two');
  });

  it('stores nothing for an empty draft or queue', () => {
    writeDraft('c1', '');
    writeQueue('c1', []);

    expect(window.sessionStorage).toHaveLength(0);
  });

  it('reads a broken or oversized stored queue as empty', () => {
    window.sessionStorage.setItem('chat:queue:c1', '{oops');
    expect(readQueue('c1')).toEqual([]);

    const tooMany = Array.from({ length: MAX_QUEUED + 1 }, (_, index) => message(`k${index}`));
    window.sessionStorage.setItem('chat:queue:c1', JSON.stringify(tooMany));
    expect(readQueue('c1')).toEqual([]);
  });

  it('clears only the chat entries', () => {
    writeDraft('c1', 'one');
    window.sessionStorage.setItem('other', 'kept');

    clearChatStorage();

    expect(readDraft('c1')).toBe('');
    expect(window.sessionStorage.getItem('other')).toBe('kept');
  });
});
