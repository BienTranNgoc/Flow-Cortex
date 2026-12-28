import type { Film, FilmItem } from '@flow-cortex/api-client';
import { NodiAvatar } from '@flow-cortex/ui-kit';
import { useTranslation } from 'react-i18next';

type Step = readonly [key: string, items: readonly FilmItem[]];

/** While the storyboard is being made the page shows only how far it is. */
export function FilmDraftingCard({ film }: Readonly<{ film: Film }>) {
  const { t } = useTranslation();
  const written = film.scenes.length > 0;
  const steps: Step[] = [
    ['characters', film.characters.map((entry) => entry.picture)],
    ['places', film.places.map((entry) => entry.picture)],
    ['pictures', film.scenes.map((scene) => scene.picture)],
    ['lines', film.scenes.flatMap((scene) => scene.lines.map((line) => line.sound))],
  ];
  return (
    <section className="film-card film-drafting">
      <NodiAvatar size={72} mood="idle" decorative />
      <h2>{t('film.drafting.title')}</h2>
      <p>{t('film.drafting.lede')}</p>
      <ol>
        <li>
          <strong>{t('film.drafting.script')}</strong>
          <span>{t(written ? 'film.drafting.done' : 'film.drafting.running')}</span>
        </li>
        {steps.map(([key, items]) => {
          const done = items.filter((item) => item.state === 'DONE').length;
          return (
            <li key={key}>
              <strong>{t(`film.drafting.${key}`)}</strong>
              <span>
                {written
                  ? t('film.drafting.count', { done, total: items.length })
                  : t('film.drafting.waiting')}
              </span>
            </li>
          );
        })}
      </ol>
      {film.waitingForTurn && <p>{t('film.progress.waiting')}</p>}
      <p className="film-muted">{t('film.drafting.notShot')}</p>
    </section>
  );
}
