import { useTranslation } from 'react-i18next';
import {
  FILM_SCENES,
  FILM_SCENE_MAX_LENGTH,
  FILM_SCENE_MIN_LENGTH,
  type FilmSceneProblem,
} from './filmScenes';

interface FilmSceneFieldsProps {
  readonly values: readonly string[];
  readonly problems: readonly (FilmSceneProblem | null)[];
  readonly disabled: boolean;
  readonly onChange: (index: number, value: string) => void;
}

/** The three scene boxes of a product film, and what the member should expect of it. */
export function FilmSceneFields({
  values,
  problems,
  disabled,
  onChange,
}: Readonly<FilmSceneFieldsProps>) {
  const { t } = useTranslation();
  return (
    <section className="pv-section">
      <h2 className="pv-section-title">{t('workflow.adVideo.film.scenesSection')}</h2>
      <p className="field-hint">{t('workflow.adVideo.film.scenesHint')}</p>
      {FILM_SCENES.map((scene, index) => {
        const value = values[index] ?? '';
        const problem = problems[index] ?? null;
        const errorId = problem ? `${scene.id}-error` : undefined;
        const label = t(scene.labelKey);
        return (
          <div className="pv-field" key={scene.id}>
            <div className="pv-field-header">
              <label htmlFor={scene.id}>{`${label} *`}</label>
              <span className="pv-char-count">
                {t('workflow.adVideo.charCount', {
                  count: value.length,
                  max: FILM_SCENE_MAX_LENGTH,
                })}
              </span>
            </div>
            <textarea
              id={scene.id}
              className={problem ? 'pv-textarea pv-textarea--invalid' : 'pv-textarea'}
              value={value}
              maxLength={FILM_SCENE_MAX_LENGTH}
              required
              disabled={disabled}
              aria-invalid={problem ? true : undefined}
              aria-describedby={errorId}
              placeholder={t(scene.placeholderKey)}
              onChange={(event) => onChange(index, event.target.value)}
            />
            {problem && (
              <div id={errorId} className="field-error" role="alert">
                <p>
                  {problem === 'missing'
                    ? t('workflow.adVideo.required', { field: label })
                    : t('workflow.adVideo.film.sceneTooShort', {
                        field: label,
                        min: FILM_SCENE_MIN_LENGTH,
                      })}
                </p>
              </div>
            )}
          </div>
        );
      })}
      <ul className="pv-film-notes">
        <li>{t('workflow.adVideo.film.waitNote')}</li>
        <li>{t('workflow.adVideo.film.noSpeechNote')}</li>
        <li>{t('workflow.adVideo.film.detailNote')}</li>
      </ul>
    </section>
  );
}
