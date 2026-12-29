import { clearFilmTalks, keepFilmTalk, readFilmTalk, type TalkEntry } from './filmTalk';

const question = (id: number): TalkEntry => ({ id, mine: true, text: `Câu ${id}` });
const reply: TalkEntry = {
  id: 2,
  mine: false,
  text: 'Được.',
  proposals: [{ kind: 'PICTURE', id: 's1', words: 'Trời sáng', after: 1 }],
  dropped: false,
};

describe('the kept talk about a film', () => {
  it('is read back for the same account and film only', () => {
    keepFilmTalk('a', 'f1', [question(1), reply]);

    expect(readFilmTalk('a', 'f1')).toEqual([question(1), reply]);
    expect(readFilmTalk('b', 'f1')).toEqual([]);
    expect(readFilmTalk('a', 'f2')).toEqual([]);
  });

  it('keeps the last 60 entries', () => {
    const entries = Array.from({ length: 61 }, (_, index) => question(index + 1));

    keepFilmTalk('a', 'f1', entries);

    const kept = readFilmTalk('a', 'f1');
    expect(kept).toHaveLength(60);
    expect(kept[0]).toEqual(question(2));
  });

  it('drops damaged entries and keeps the others', () => {
    const damaged = [
      question(1),
      null,
      { id: 3, mine: true },
      { ...reply, id: 4, proposals: [{ kind: 'SHOOT' }] },
      reply,
    ];
    // The way the key is written is part of what is kept.
    keepFilmTalk('a', 'f1', damaged as TalkEntry[]);
    expect(readFilmTalk('a', 'f1')).toEqual([question(1), reply]);

    const key = Object.keys(window.sessionStorage)[0]!;
    window.sessionStorage.setItem(key, '{"id":');
    expect(readFilmTalk('a', 'f1')).toEqual([]);
  });

  it('is forgotten for every account, or for every account but one', () => {
    keepFilmTalk('a', 'f1', [question(1)]);
    keepFilmTalk('b', 'f1', [question(1)]);
    window.sessionStorage.setItem('other', 'kept');

    clearFilmTalks('a');
    expect(readFilmTalk('a', 'f1')).toHaveLength(1);
    expect(readFilmTalk('b', 'f1')).toEqual([]);

    clearFilmTalks();
    expect(Object.keys(window.sessionStorage)).toEqual(['other']);
  });
});
