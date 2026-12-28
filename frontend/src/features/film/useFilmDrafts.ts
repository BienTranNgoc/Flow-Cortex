import { useState } from 'react';

/**
 * What the member typed or chose and the server has not taken yet, kept by item while another tab of
 * the panel or another scene is shown.
 */
export function useFilmDrafts() {
  const [values, setValues] = useState<Readonly<Record<string, string>>>({});
  const set = (key: string, value: string | undefined) =>
    setValues((held) => {
      const next = { ...held };
      if (value === undefined) delete next[key];
      else next[key] = value;
      return next;
    });
  return { values, set };
}

export type Drafts = ReturnType<typeof useFilmDrafts>;
