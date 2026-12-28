import { authHeaders, deleteFilm, renameFilm, unwrap, type Film } from '@flow-cortex/api-client';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useNavigate } from 'react-router-dom';
import { ConfirmDialog } from '../../app/ConfirmDialog';
import { problemDetailOf } from '../../lib/problemMessage';
import { ActionsMenu } from '../assets/components/ActionsMenu';
import { FILM_LIST_KEY } from './FilmShelves';

const MAX_TITLE = 120;

/** Rename and move to the Trash, from the film page's header. */
export function FilmMenu({ film }: Readonly<{ film: Film }>) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const [asked, setAsked] = useState<'rename' | 'delete' | null>(null);
  const [title, setTitle] = useState('');
  const inputId = useId();
  const rename = useMutation({
    mutationFn: (name: string) => unwrap(renameFilm(film.id, { title: name }, authHeaders())),
    onSuccess: async () => {
      setAsked(null);
      void queryClient.invalidateQueries({ queryKey: FILM_LIST_KEY });
      await queryClient.invalidateQueries({ queryKey: ['films', film.id] });
    },
  });
  const remove = useMutation({
    mutationFn: () => unwrap(deleteFilm(film.id, authHeaders())),
    onSuccess: () => {
      navigate('/films');
      queryClient.removeQueries({ queryKey: ['films', film.id] });
      void queryClient.invalidateQueries({ queryKey: FILM_LIST_KEY });
      void queryClient.invalidateQueries({ queryKey: ['trash'] });
    },
  });
  const shooting = film.status === 'SHOOTING' || film.status === 'FINISHING';
  const save = () => {
    const name = title.trim();
    if (name && !rename.isPending) rename.mutate(name);
  };

  return (
    <>
      <ActionsMenu
        label={t('film.menu.open')}
        actions={[
          {
            key: 'rename',
            label: t('film.menu.rename'),
            onSelect: () => {
              rename.reset();
              setTitle(film.title ?? '');
              setAsked('rename');
            },
          },
          {
            key: 'delete',
            label: t('film.menu.delete'),
            danger: true,
            onSelect: () => {
              remove.reset();
              setAsked('delete');
            },
          },
        ]}
      />
      <ConfirmDialog
        open={asked === 'rename'}
        title={t('film.rename.title')}
        cancelLabel={t('film.rename.cancel')}
        confirmLabel={t('film.rename.save')}
        busyLabel={t('film.rename.saving')}
        busy={rename.isPending}
        onCancel={() => setAsked(null)}
        onConfirm={save}
      >
        <label htmlFor={inputId}>{t('film.rename.name')}</label>
        <input
          id={inputId}
          className="film-rename"
          maxLength={MAX_TITLE}
          value={title}
          onChange={(event) => setTitle(event.target.value)}
          onKeyDown={(event) => {
            if (event.key === 'Enter') save();
          }}
        />
        {rename.isError && (
          <p role="alert" className="film-bad">
            {problemDetailOf(rename.error) ?? t('film.rename.failed')}
          </p>
        )}
      </ConfirmDialog>
      <ConfirmDialog
        open={asked === 'delete'}
        title={t('film.delete.title')}
        cancelLabel={t('film.delete.keep')}
        confirmLabel={t('film.menu.delete')}
        busyLabel={t('film.delete.deleting')}
        busy={remove.isPending}
        danger
        onCancel={() => setAsked(null)}
        onConfirm={() => remove.mutate()}
      >
        <p>{t(shooting ? 'film.delete.shooting' : 'film.delete.body')}</p>
        {remove.isError && (
          <p role="alert" className="film-bad">
            {problemDetailOf(remove.error) ?? t('film.delete.failed')}
          </p>
        )}
      </ConfirmDialog>
    </>
  );
}
