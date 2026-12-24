import en from '../../locales/en/film.json';
import vi from '../../locales/vi/film.json';

function keys(value: unknown, prefix = ''): string[] {
  return typeof value === 'object' && value !== null
    ? Object.entries(value).flatMap(([key, child]) => keys(child, `${prefix}${key}.`))
    : [prefix];
}

describe('film texts', () => {
  it('has every key in both languages', () => {
    expect(keys(en).sort()).toEqual(keys(vi).sort());
  });

  it('names each time of day the server sends', () => {
    const times = ['morning', 'noon', 'afternoon', 'sunset', 'night'];
    expect(Object.keys(vi.times)).toEqual(times);
    expect(Object.keys(en.times)).toEqual(times);
  });
});
