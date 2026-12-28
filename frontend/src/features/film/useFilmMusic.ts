import { authHeaders, requestUpload, unwrap } from '@flow-cortex/api-client';
import { useEffect, useRef, useState } from 'react';
import { problemDetailOf } from '../../lib/problemMessage';
import { uploadFile } from '../workflow/uploadFile';

const TYPE = /\.(mp3|wav|m4a)$/i;

/** The file's name is shown on this page only; it is never sent. */
interface MusicFile {
  readonly name: string;
  /** The finished upload; undefined while it is under way. */
  readonly id: string | undefined;
}

/** A text key below `film.music`; a failed upload with the file's name and the server's words. */
interface MusicProblem {
  readonly key: 'type' | 'failed';
  readonly name?: string;
  readonly detail?: string | undefined;
}

/** The one music file of the member's own that a film can be given. */
export function useFilmMusic() {
  const [file, setFile] = useState<MusicFile | null>(null);
  const [problem, setProblem] = useState<MusicProblem | null>(null);
  const upload = useRef<AbortController>();

  useEffect(() => () => upload.current?.abort(), []);

  const send = async (picked: File, type: string, signal: AbortSignal) => {
    const { name, size } = picked;
    try {
      const grant = await unwrap(
        requestUpload({ fileName: `music.${type.toLowerCase()}`, size }, authHeaders()),
      );
      if (signal.aborted) return;
      await uploadFile(grant.url, picked, grant.headers, () => undefined, signal);
      if (!signal.aborted) setFile({ name, id: grant.uploadId });
    } catch (error) {
      if (signal.aborted) return;
      setFile(null);
      setProblem({ key: 'failed', name, detail: problemDetailOf(error) });
    }
  };

  return {
    file,
    problem,
    /** Takes the place of the file picked before. */
    pick: (picked: File) => {
      const type = TYPE.exec(picked.name)?.[1];
      if (!type) {
        setProblem({ key: 'type' });
        return;
      }
      upload.current?.abort();
      upload.current = new AbortController();
      setProblem(null);
      setFile({ name: picked.name, id: undefined });
      void send(picked, type, upload.current.signal);
    },
    remove: () => {
      upload.current?.abort();
      setProblem(null);
      setFile(null);
    },
  };
}

export type FilmMusic = ReturnType<typeof useFilmMusic>;
