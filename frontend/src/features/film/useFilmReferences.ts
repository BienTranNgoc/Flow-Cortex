import { authHeaders, requestUpload, unwrap, type FilmRealPeople } from '@flow-cortex/api-client';
import { useEffect, useRef, useState } from 'react';
import { problemDetailOf } from '../../lib/problemMessage';
import { uploadFile } from '../workflow/uploadFile';
import { shrinkPicture } from './shrinkPicture';

export const MAX_PICTURES = 6;
const TYPES: ReadonlySet<string> = new Set(['image/jpeg', 'image/png', 'image/webp']);

export interface FilmReferencePicture {
  readonly key: string;
  readonly url: string;
  /** The finished upload; null while it is under way. */
  readonly id: string | null;
}

/** A text key below `film.references`; a failed upload with the file's name and the server's words. */
export interface ReferenceProblem {
  readonly key: 'type' | 'tooMany' | 'failed';
  readonly name?: string;
  readonly detail?: string | undefined;
}

/** What a start still needs, as a text key below `film.references.need`. */
export type ReferenceNeed = 'upload' | 'answer' | 'people' | 'confirmation';

/** The fields of a start that the pictures fill. */
export interface FilmReferenceFields {
  readonly pictures: string[];
  readonly realPeople: FilmRealPeople | null;
}

interface Consent {
  readonly text: string;
  readonly language: string;
}

/**
 * The pictures a film is drawn from and the answer about real people. A new picture takes the answer
 * back; the consent counts only in the language it was read in.
 */
export function useFilmReferences(language: string) {
  const nextKey = useRef(0);
  const [pictures, setPictures] = useState<readonly FilmReferencePicture[]>([]);
  const [shown, setShown] = useState<boolean | null>(null);
  /** Keys of the pictures that show a real person. */
  const [people, setPeople] = useState<readonly string[]>([]);
  const [consent, setConsent] = useState<Consent | null>(null);
  const [problem, setProblem] = useState<ReferenceProblem | null>(null);
  /** What each picture holds in the browser: its preview and its upload. */
  const held = useRef(new Map<string, { url: string; upload: AbortController }>());

  const release = (key: string) => {
    const one = held.current.get(key);
    held.current.delete(key);
    one?.upload.abort();
    if (one) URL.revokeObjectURL(one.url);
  };

  useEffect(() => {
    const all = held.current;
    return () => {
      all.forEach(({ url, upload }) => {
        upload.abort();
        URL.revokeObjectURL(url);
      });
      all.clear();
    };
  }, []);

  const answer = (value: boolean | null) => {
    setShown(value);
    setPeople([]);
    setConsent(null);
  };

  const drop = (key: string) => {
    release(key);
    setPictures((current) => current.filter((picture) => picture.key !== key));
    setPeople((current) => current.filter((one) => one !== key));
  };

  const upload = async (key: string, file: File, signal: AbortSignal) => {
    try {
      const small = await shrinkPicture(file);
      if (signal.aborted) return;
      const grant = await unwrap(
        requestUpload({ fileName: small.name, size: small.size }, authHeaders()),
      );
      await uploadFile(grant.url, small, grant.headers, () => undefined, signal);
      setPictures((current) =>
        current.map((picture) =>
          picture.key === key ? { ...picture, id: grant.uploadId } : picture,
        ),
      );
    } catch (error) {
      if (signal.aborted) return;
      drop(key);
      // The name is shown here only; it is never sent.
      setProblem({ key: 'failed', name: file.name, detail: problemDetailOf(error) });
    }
  };

  const add = (files: readonly File[]) => {
    setProblem(null);
    let free = MAX_PICTURES - pictures.length;
    for (const file of files) {
      if (!TYPES.has(file.type)) {
        setProblem({ key: 'type' });
      } else if (free === 0) {
        setProblem({ key: 'tooMany' });
      } else {
        free -= 1;
        const key = `picture-${nextKey.current++}`;
        const url = URL.createObjectURL(file);
        const controller = new AbortController();
        held.current.set(key, { url, upload: controller });
        setPictures((current) => [...current, { key, url, id: null }]);
        answer(null);
        void upload(key, file, controller.signal);
      }
    }
  };

  const agreed = consent?.language === language ? consent : null;

  const need = (): ReferenceNeed | null => {
    if (pictures.length === 0) return null;
    if (pictures.some((picture) => picture.id === null)) return 'upload';
    if (shown === null) return 'answer';
    if (!shown) return null;
    if (people.length === 0) return 'people';
    return agreed ? null : 'confirmation';
  };

  const realPeople = (): FilmRealPeople | null => {
    if (pictures.length === 0 || shown === null) return null;
    if (!shown) return { shown };
    return {
      shown,
      pictures: pictures.flatMap(({ key, id }) =>
        id !== null && people.includes(key) ? [id] : [],
      ),
      ...(agreed ? { confirmation: agreed.text, language: agreed.language } : {}),
    };
  };

  const fields: FilmReferenceFields = {
    pictures: pictures.flatMap(({ id }) => (id === null ? [] : [id])),
    realPeople: realPeople(),
  };

  return {
    pictures,
    shown,
    people,
    confirmed: agreed !== null,
    problem,
    need: need(),
    fields,
    add,
    remove: (key: string) => {
      setProblem(null);
      drop(key);
      if (pictures.length === 1) answer(null);
    },
    answer,
    markPerson: (key: string, real: boolean) => {
      setPeople((current) => (real ? [...current, key] : current.filter((one) => one !== key)));
      setConsent(null);
    },
    confirm: (text: string | null) => setConsent(text === null ? null : { text, language }),
  };
}

export type FilmReferences = ReturnType<typeof useFilmReferences>;
