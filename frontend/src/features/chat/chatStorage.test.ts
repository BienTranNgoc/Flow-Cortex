import { setToken } from '@flow-cortex/api-client';
import { jwt } from '../../test/jwt';
import {
  clearChatStorage,
  forgetThread,
  MAX_QUEUED,
  NEW_THREAD,
  readDraft,
  readQueue,
  writeDraft,
  writeQueue,
} from './chatStorage';

const message = (key: string) => ({ key, text: `text ${key}`, attachments: [] });

afterEach(() => {
  setToken(null);
});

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
    setToken(jwt('a'), false);
    window.sessionStorage.setItem('chat:a:queue:c1', JSON.stringify([message('k1')]));
    expect(readQueue('c1')).toHaveLength(1);

    window.sessionStorage.setItem('chat:a:queue:c1', '{oops');
    expect(readQueue('c1')).toEqual([]);

    const tooMany = Array.from({ length: MAX_QUEUED + 1 }, (_, index) => message(`k${index}`));
    window.sessionStorage.setItem('chat:a:queue:c1', JSON.stringify(tooMany));
    expect(readQueue('c1')).toEqual([]);
  });

  it("never gives one account another account's draft or queue", () => {
    setToken(jwt('a'), false);
    writeDraft(NEW_THREAD, 'secret plan');
    writeQueue('c1', [message('k1')]);

    setToken(jwt('b'), false);
    expect(readDraft(NEW_THREAD)).toBe('');
    expect(readQueue('c1')).toEqual([]);

    setToken(jwt('a', 2), false);
    expect(readDraft(NEW_THREAD)).toBe('secret plan');
  });

  it('clears only the chat entries', () => {
    writeDraft('c1', 'one');
    window.sessionStorage.setItem('other', 'kept');

    clearChatStorage();

    expect(readDraft('c1')).toBe('');
    expect(window.sessionStorage.getItem('other')).toBe('kept');
  });
});
