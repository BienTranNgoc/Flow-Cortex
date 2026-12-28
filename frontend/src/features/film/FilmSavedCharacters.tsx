import { authHeaders, listEntities, unwrap } from '@flow-cortex/api-client';
import { UserCircle } from '@phosphor-icons/react/dist/csr/UserCircle';
import { useQuery } from '@tanstack/react-query';
import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { entityKeys } from '../entities/entitiesApi';
import { MAX_CHARACTERS, type FilmReferences } from './useFilmReferences';

// shortcut: only the 100 characters changed last are offered; add a search once a member has more.
const OFFERED = { kind: 'character', size: 100 };

/** The member's own characters that have a portrait; none while the library cannot be read. */
function useSavedCharacters() {
  const list = useQuery({
    queryKey: entityKeys.list(OFFERED),
    queryFn: () => unwrap(listEntities(OFFERED, authHeaders())),
  });
  return (list.data?.items ?? []).filter(({ parts }) =>
    parts.some(({ role, asset }) => role === 'portrait' && asset.kind === 'image'),
  );
}

/** The button that opens the member's saved characters to pick from; absent for one who has none. */
export function FilmSavedCharacters({ references }: { readonly references: FilmReferences }) {
  const { t } = useTranslation();
  const saved = useSavedCharacters();
  const [open, setOpen] = useState(false);
  const root = useRef<HTMLDivElement>(null);
  const button = useRef<HTMLButtonElement>(null);
  const { characters } = references;

  useEffect(() => {
    if (!open) return undefined;
    const outside = (event: PointerEvent) => {
      if (!root.current?.contains(event.target as Node)) setOpen(false);
    };
    document.addEventListener('pointerdown', outside);
    return () => document.removeEventListener('pointerdown', outside);
  }, [open]);

  if (saved.length === 0) return null;
  return (
    <div
      ref={root}
      onKeyDown={(event) => {
        if (!open || event.key !== 'Escape') return;
        event.preventDefault();
        setOpen(false);
        button.current?.focus();
      }}
      onBlur={(event) => {
        // Tabbing out closes the list; a press on nothing focusable is left to the pointer handler.
        const next = event.relatedTarget;
        if (next && !event.currentTarget.contains(next)) setOpen(false);
      }}
    >
      <button
        ref={button}
        type="button"
        className="cortex-btn cortex-btn--secondary film-btn"
        aria-expanded={open}
        onClick={() => setOpen((was) => !was)}
      >
        <UserCircle size={18} aria-hidden="true" />
        {t('film.references.characters')}
        {characters.length > 0 && ` ${characters.length}/${MAX_CHARACTERS}`}
      </button>
      {open && (
        <div className="film-saved" role="group" aria-label={t('film.references.characters')}>
          <p>{t('film.references.pick', { max: MAX_CHARACTERS })}</p>
          {saved.map(({ id, name }) => {
            const chosen = characters.some((character) => character.id === id);
            return (
              <label key={id} className="film-pick">
                <input
                  type="checkbox"
                  checked={chosen}
                  disabled={!chosen && characters.length >= MAX_CHARACTERS}
                  onChange={() =>
                    chosen ? references.removeCharacter(id) : references.addCharacter({ id, name })
                  }
                />
                <span>{name}</span>
              </label>
            );
          })}
        </div>
      )}
    </div>
  );
}
