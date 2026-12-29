import type { Film, FilmItem, FilmProposalKind, FilmScene } from '@flow-cortex/api-client';
import { allScenes, boardLook, triedLook, tryBusy } from './filmChanges';
import {
  drawingOf,
  isMadeAgain,
  isMaking,
  keyItems,
  plainText,
  shotChanging,
  speakerName,
} from './filmModel';
import type { ItemPress } from './useFilm';

/** A press the assistant proposes. It carries no price: that is read from the film as it is now. */
export interface Proposal {
  readonly kind: FilmProposalKind;
  /** The scene, line, character or place; none for one change of all scene pictures. */
  readonly id?: string | null | undefined;
  /** Exactly what the press sends; none for the first clip of a scene, which takes no direction. */
  readonly words?: string | null | undefined;
  /** The number of tries the film showed, of all scene pictures together for one change of them. */
  readonly after?: number | null | undefined;
  /** The words are the note that was in use, which the assistant left as it is. */
  readonly kept?: boolean | undefined;
  /** Whether the film was finished when this was proposed; without it nothing can be judged. */
  readonly finished?: boolean | undefined;
}

/** How often the scene pictures were tried, all together. */
const pictureTries = (film: Film) =>
  keyItems(film, 'all').reduce((sum, item) => sum + item.tries, 0);

/**
 * A proposal as it came, with what the page showed then: `asked` is the film when the question was
 * sent and `now` the one when the answer came.
 */
export function seenProposal(asked: Film, now: Film, proposal: Proposal): Proposal {
  const { kind, id, words, after } = proposal;
  const seen = { kind, id, words, after, finished: !!now.film };
  if (kind === 'LOOK') {
    return { ...seen, after: id ? after : pictureTries(now), finished: !!asked.film };
  }
  if (words != null || (kind !== 'PICTURE' && kind !== 'CLIP')) return seen;
  for (const film of [now, asked]) {
    const scene = film.scenes.find((it) => it.id === id);
    const item = kind === 'CLIP' ? scene?.clip : scene?.picture;
    if (!scene || item?.tries !== after) continue;
    if (kind === 'CLIP' && scene.takes.length === 0) return seen;
    return { ...seen, words: item?.note ?? '', kept: true };
  }
  // The page never saw the note this would keep.
  return { ...seen, finished: undefined };
}

/** What a proposal is worth on the film as it is now; nothing of it is kept. */
export interface ProposalNow {
  readonly state: 'ready' | 'making' | 'done' | 'changed' | 'closed';
  /** What the page's own button for the same press asks, while it can be pressed. */
  readonly price: number | undefined;
  /** The label of that button. */
  readonly label: string;
  /** How many scenes that label names. */
  readonly count?: number;
  /** The position of the scene it is about. */
  readonly n?: number;
  /** The name of the character or place, or of who speaks the line but the narrator. */
  readonly who?: string | undefined;
  /** It takes the place of changes tried before. */
  readonly replaces?: boolean;
}

/** The press of a proposal, for the price its button shows. */
export function pressOf(proposal: Proposal, credits: number): ItemPress {
  const words = proposal.words ?? '';
  const id = proposal.id ?? '';
  const after = proposal.after ?? 0;
  const note = proposal.words != null && { note: words };
  switch (proposal.kind) {
    case 'PICTURE':
      return { action: 'REDO', kind: 'PICTURE', itemId: id, after, ...note, credits };
    case 'LOOK':
      return proposal.id
        ? { action: 'LOOK', subjectId: id, change: words, after, credits }
        : { action: 'LOOK', change: words, credits };
    case 'LINE':
      return { action: 'WORDS', itemId: id, words, after, credits };
    case 'TRY':
      return { action: 'TRY', sceneId: id, change: words, after, credits };
    case 'CLIP':
      return { action: 'RESHOOT', sceneId: id, after, ...note, credits };
    case 'CARD':
      return { action: 'CARD', sceneId: id, text: words, credits: 0 };
  }
}

/** An item a press is judged by: its tries, the words it has and what the press asks now. */
interface Judged {
  readonly item: FilmItem;
  readonly inUse: string | null | undefined;
  readonly price: number | null | undefined;
  /** Every item the press makes, when that is more than the one it counts by. */
  readonly makes?: readonly FilmItem[];
}

function judge(film: Film, proposal: Proposal, { item, inUse, price, makes = [item] }: Judged) {
  const { words, after } = proposal;
  const same = item.tries === after;
  const offered = same && price != null ? price : undefined;
  const state = (): ProposalNow['state'] => {
    if (offered !== undefined) return 'ready';
    const fits = plainText(inUse ?? '') === plainText(words ?? '');
    if (!fits) return same ? 'closed' : 'changed';
    if (makes.some((it) => isMadeAgain(film, it))) return 'making';
    // After a stop something still waits for the member.
    if (same || makes.some(isMaking)) return 'closed';
    return makes.some((it) => it.state === 'FAILED' || it.failureCode) ? 'changed' : 'done';
  };
  return { state: state(), price: offered };
}

/** It can no longer be told, or is no longer the press that was proposed. */
const CHANGED = { state: 'changed', price: undefined } as const;

/** The newest change asked of a shot scene, also when its drawing failed. */
function changeAsked({ preview }: FilmScene): string | null | undefined {
  const drawing = preview?.drawing;
  return drawing?.failureCode && !isMaking(drawing)
    ? (preview?.failedChange ?? drawing.note)
    : drawing?.note;
}

function lookNow(film: Film, proposal: Proposal): ProposalNow | undefined {
  const entry = [...film.characters, ...film.places].find((it) => it.id === proposal.id);
  if (!entry) return undefined;
  const { picture, name } = entry;
  const by = { item: picture, inUse: picture.note };
  // Before and after the shoot a look is another press at another price.
  const moved = proposal.finished !== !!film.film && picture.tries === proposal.after;
  if (film.film) {
    const { scenes, busy, replaces } = triedLook(film, entry);
    // A scene drawn later for another change says nothing about this look.
    const look = plainText(proposal.words ?? '');
    const own = scenes.filter((scene) => plainText(changeAsked(scene) ?? '') === look);
    const makes = [picture, ...own.map(drawingOf)];
    const price = busy || scenes.length === 0 ? undefined : entry.lookCredits;
    return {
      ...(moved ? CHANGED : judge(film, proposal, { ...by, price, makes })),
      label: 'film.try.look',
      count: scenes.length,
      who: name,
      replaces,
    };
  }
  const { tried, sum } = boardLook(film, entry);
  return {
    ...(moved ? CHANGED : judge(film, proposal, { ...by, price: sum, makes: [picture, ...tried] })),
    label: tried.length > 0 ? 'film.look.change' : 'film.look.only',
    count: tried.length,
    who: name,
  };
}

/** One change for all scene pictures: the pictures without it decide, and whether any was tried since. */
function allNow(film: Film, { words, after }: Proposal): ProposalNow {
  const { offered, differ, sum } = allScenes(film, words ?? '');
  const having = keyItems(film, 'all').filter((item) => !differ.includes(item));
  let state: ProposalNow['state'] = 'closed';
  if (having.some((item) => isMadeAgain(film, item))) state = 'making';
  else if (differ.length > 0) {
    if (pictureTries(film) !== after) state = 'changed';
    else if (offered && sum !== undefined) state = 'ready';
  } else if (!having.some(isMaking)) {
    state = having.some((item) => item.state === 'FAILED') ? 'changed' : 'done';
  }
  const price = state === 'ready' ? sum : undefined;
  const label = differ.length > 0 ? 'film.all.change' : 'film.all.changeNone';
  return { state, price, label, count: differ.length };
}

function lineNow(film: Film, proposal: Proposal): ProposalNow | undefined {
  const scene = film.scenes.find((it) => it.lines.some((line) => line.id === proposal.id));
  const line = scene?.lines.find((it) => it.id === proposal.id);
  if (!scene || !line) return undefined;
  const { sound, words } = line;
  return {
    ...judge(film, proposal, { item: sound, inUse: words, price: sound.retryCredits }),
    label: 'film.redo.save',
    n: scene.position,
    who: speakerName(film, line.speakerId),
  };
}

/** The words of a card are saved at once and count no tries, so its text decides. */
function cardNow({ cardText, cardTextOpen }: FilmScene, words: string) {
  const has = cardText === plainText(words);
  const open = cardTextOpen ? 'ready' : 'closed';
  const state = has ? 'done' : open;
  return { state, price: state === 'ready' ? 0 : undefined, label: 'film.card.save' } as const;
}

function sceneNow(film: Film, scene: FilmScene, proposal: Proposal): ProposalNow | undefined {
  const { picture, clip, takes } = scene;
  const n = scene.position;
  switch (proposal.kind) {
    case 'PICTURE': {
      const by = { item: picture, inUse: picture.note, price: picture.retryCredits };
      // In a finished film the tries count previews too, and the note alone does not tell them apart.
      const lost = proposal.kept && film.film && picture.tries !== proposal.after;
      return { ...(lost ? CHANGED : judge(film, proposal, by)), label: 'film.redo.redraw', n };
    }
    case 'TRY': {
      const item = drawingOf(scene);
      const open = film.film && takes.length > 0 && !tryBusy(film, scene);
      const by = { item, inUse: item.note, price: open ? scene.changeCredits : undefined };
      const label = scene.preview?.id ? 'film.try.drawAgain' : 'film.try.draw';
      return { ...judge(film, proposal, by), label, n };
    }
    case 'CLIP': {
      // The first clip of a scene waits while something of the storyboard is made again.
      const waits = takes.length === 0 && shotChanging(film);
      // The newest clip tells what was made; the one in use may be an earlier one, chosen again.
      const inUse = isMaking(clip) ? clip.note : (takes.at(-1) ?? clip).note;
      const by = { item: clip, inUse, price: waits ? undefined : clip.retryCredits };
      const label = takes.length > 0 ? 'film.takes.again' : 'film.panel.reshoot';
      return { ...judge(film, proposal, by), label, n };
    }
    case 'CARD':
      return { ...cardNow(scene, proposal.words ?? ''), n };
    default:
      return undefined;
  }
}

/** `undefined` for something this film does not have, or that was kept without what the page saw. */
export function proposalNow(film: Film, proposal: Proposal): ProposalNow | undefined {
  if (proposal.finished === undefined) return undefined;
  if (proposal.kind === 'LOOK') {
    return proposal.id ? lookNow(film, proposal) : allNow(film, proposal);
  }
  if (proposal.kind === 'LINE') return lineNow(film, proposal);
  const scene = film.scenes.find((it) => it.id === proposal.id);
  return scene && sceneNow(film, scene, proposal);
}
