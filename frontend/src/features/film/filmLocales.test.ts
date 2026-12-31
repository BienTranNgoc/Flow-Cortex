import { FilmSceneCheckFindingsItem, FilmSceneCheckState } from '@flow-cortex/api-client';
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

  it('names each state and finding of a scene check the server sends', () => {
    const states = Object.keys(FilmSceneCheckState).sort();
    const findings = [...Object.keys(FilmSceneCheckFindingsItem), 'OTHER'].sort();
    expect(Object.keys(vi.sceneCheck.take).sort()).toEqual(states);
    expect(Object.keys(vi.sceneCheck.strip).sort()).toEqual([...states, 'NONE'].sort());
    expect(Object.keys(vi.sceneCheck.found).sort()).toEqual(findings);
  });
});
