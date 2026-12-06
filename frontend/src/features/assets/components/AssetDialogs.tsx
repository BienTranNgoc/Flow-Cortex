import type { AssetItemResponse, AssetUserResponse } from '@flow-cortex/api-client';
import { PencilSimple, Plus, X } from '@phosphor-icons/react';
import { useId, useRef, useState, type FormEvent, type RefObject } from 'react';
import { useTranslation } from 'react-i18next';
import { addTag, dedupeTags, tagProblem, titleProblem } from '../assetRules';
import { TAGS_MAX, TAG_MAX, TITLE_MAX } from '../assetsApi';
import { useTrashAsset, useUpdateAsset } from '../hooks/useAssetMutations';
import type { Notice } from '../hooks/useAssetActions';
import { ModalShell } from './ModalShell';

export interface DialogRequest {
  readonly kind: 'rename' | 'tags' | 'trash';
  readonly asset: AssetItemResponse;
}

interface AssetDialogsProps {
  readonly request: DialogRequest | null;
  readonly onClose: () => void;
  readonly onNotice: (notice: Notice) => void;
  /** The asset is in the Trash. */
  readonly onTrashed: (asset: AssetItemResponse) => void;
}

/** The rename, tag and Trash dialogs of one asset; at most one is open, chosen by `request`. */
export function AssetDialogs({
  request,
  onClose,
  onNotice,
  onTrashed,
}: Readonly<AssetDialogsProps>) {
  return (
    <>
      <RenameDialog
        asset={request?.kind === 'rename' ? request.asset : null}
        onClose={onClose}
        onNotice={onNotice}
      />
      <TagsDialog
        asset={request?.kind === 'tags' ? request.asset : null}
        onClose={onClose}
        onNotice={onNotice}
      />
      <TrashDialog
        asset={request?.kind === 'trash' ? request.asset : null}
        onClose={onClose}
        onTrashed={onTrashed}
      />
    </>
  );
}

interface FormProps {
  readonly asset: AssetItemResponse;
  readonly focusRef: RefObject<HTMLInputElement>;
  readonly onClose: () => void;
  readonly onNotice: (notice: Notice) => void;
}

function RenameDialog({
  asset,
  onClose,
  onNotice,
}: Readonly<Omit<FormProps, 'asset' | 'focusRef'> & { asset: AssetItemResponse | null }>) {
  const { t } = useTranslation();
  const focusRef = useRef<HTMLInputElement>(null);
  const update = useUpdateAsset();
  return (
    <ModalShell
      open={asset !== null}
      title={t('assets.dialog.rename.title')}
      initialFocus={focusRef}
      busy={update.isPending}
      onCancel={onClose}
    >
      {asset && (
        <RenameForm
          key={asset.id}
          asset={asset}
          focusRef={focusRef}
          update={update}
          onClose={onClose}
          onNotice={onNotice}
        />
      )}
    </ModalShell>
  );
}

function RenameForm({
  asset,
  focusRef,
  update,
  onClose,
  onNotice,
}: Readonly<FormProps & { update: ReturnType<typeof useUpdateAsset> }>) {
  const { t } = useTranslation();
  const inputId = useId();
  const errorId = useId();
  const [title, setTitle] = useState(asset.title);
  const [problem, setProblem] = useState<string | null>(null);

  function submit(event: FormEvent) {
    event.preventDefault();
    const refusal = titleProblem(title);
    if (refusal) {
      setProblem(t(`assets.dialog.rename.${refusal}`, { max: TITLE_MAX }));
      return;
    }
    const next = title.trim();
    if (next === asset.title) {
      onClose();
      return;
    }
    setProblem(null);
    update.mutate(
      { id: asset.id, patch: { title: next } },
      {
        onSuccess: (item) => {
          onNotice({ tone: 'ok', text: t('assets.status.renamed', { title: item.title }) });
          onClose();
        },
        onError: () => setProblem(t('assets.errors.renameFailed')),
      },
    );
  }

  return (
    <form onSubmit={submit} noValidate>
      <div className="assets-field">
        <label htmlFor={inputId}>{t('assets.dialog.rename.label')}</label>
        <input
          id={inputId}
          ref={focusRef}
          className="assets-input"
          value={title}
          onChange={(event) => setTitle(event.target.value)}
          aria-invalid={problem !== null || undefined}
          aria-describedby={problem ? errorId : undefined}
        />
      </div>
      {problem && (
        <p id={errorId} role="alert" className="assets-dialog__error">
          {problem}
        </p>
      )}
      <div className="assets-dialog__actions">
        <button
          type="button"
          className="assets-button"
          disabled={update.isPending}
          onClick={onClose}
        >
          {t('assets.dialog.cancel')}
        </button>
        <button
          type="submit"
          className="assets-button assets-button--primary"
          aria-disabled={update.isPending || undefined}
          aria-busy={update.isPending || undefined}
        >
          <PencilSimple aria-hidden="true" />
          {update.isPending ? t('assets.dialog.rename.saving') : t('assets.dialog.rename.submit')}
        </button>
      </div>
    </form>
  );
}

function TagsDialog({
  asset,
  onClose,
  onNotice,
}: Readonly<Omit<FormProps, 'asset' | 'focusRef'> & { asset: AssetItemResponse | null }>) {
  const { t } = useTranslation();
  const focusRef = useRef<HTMLInputElement>(null);
  const update = useUpdateAsset();
  return (
    <ModalShell
      open={asset !== null}
      title={t('assets.dialog.tags.title')}
      initialFocus={focusRef}
      busy={update.isPending}
      onCancel={onClose}
    >
      {asset && (
        <TagsForm
          key={asset.id}
          asset={asset}
          focusRef={focusRef}
          update={update}
          onClose={onClose}
          onNotice={onNotice}
        />
      )}
    </ModalShell>
  );
}

function TagsForm({
  asset,
  focusRef,
  update,
  onClose,
  onNotice,
}: Readonly<FormProps & { update: ReturnType<typeof useUpdateAsset> }>) {
  const { t } = useTranslation();
  const inputId = useId();
  const errorId = useId();
  const [tags, setTags] = useState<string[]>(() => dedupeTags(asset.tags));
  const [draft, setDraft] = useState('');
  const [problem, setProblem] = useState<string | null>(null);

  /** The tag list with the draft added, or null (with the problem shown) when the draft is refused. */
  function withDraft(): string[] | null {
    const refusal = tagProblem(draft);
    if (refusal) {
      setProblem(t(`assets.dialog.tags.${refusal}`, { max: TAG_MAX }));
      return null;
    }
    const next = addTag(tags, draft);
    if (next.length > TAGS_MAX) {
      setProblem(t('assets.dialog.tags.limit', { max: TAGS_MAX }));
      return null;
    }
    return next;
  }

  function add() {
    const next = withDraft();
    if (!next) return;
    setTags(next);
    setDraft('');
    setProblem(null);
  }

  function submit(event: FormEvent) {
    event.preventDefault();
    // Text typed but not added yet counts as a tag; an empty box adds nothing.
    const final = draft.trim() === '' ? tags : withDraft();
    if (!final) return;
    update.mutate(
      { id: asset.id, patch: { tags: final } },
      {
        onSuccess: () => {
          onNotice({ tone: 'ok', text: t('assets.status.tagsSaved') });
          onClose();
        },
        onError: () => setProblem(t('assets.errors.tagsFailed')),
      },
    );
  }

  return (
    <form onSubmit={submit} noValidate>
      {tags.length === 0 ? (
        <p className="assets-dialog__text">{t('assets.dialog.tags.none')}</p>
      ) : (
        <ul className="assets-chips" aria-label={t('assets.dialog.tags.listLabel')}>
          {tags.map((tag) => (
            <li key={tag} className="assets-chip">
              <span>{tag}</span>
              <button
                type="button"
                className="assets-chip__remove"
                aria-label={t('assets.dialog.tags.remove', { tag })}
                onClick={() => setTags((current) => current.filter((value) => value !== tag))}
              >
                <X aria-hidden="true" />
              </button>
            </li>
          ))}
        </ul>
      )}
      <div className="assets-field">
        <label htmlFor={inputId}>{t('assets.dialog.tags.label')}</label>
        <div className="assets-inline">
          <input
            id={inputId}
            ref={focusRef}
            className="assets-input"
            value={draft}
            onChange={(event) => setDraft(event.target.value)}
            onKeyDown={(event) => {
              if (event.key === 'Enter') {
                event.preventDefault();
                add();
              }
            }}
            aria-invalid={problem !== null || undefined}
            aria-describedby={problem ? errorId : undefined}
          />
          <button type="button" className="assets-button" onClick={add}>
            <Plus aria-hidden="true" />
            {t('assets.dialog.tags.add')}
          </button>
        </div>
      </div>
      {problem && (
        <p id={errorId} role="alert" className="assets-dialog__error">
          {problem}
        </p>
      )}
      <div className="assets-dialog__actions">
        <button
          type="button"
          className="assets-button"
          disabled={update.isPending}
          onClick={onClose}
        >
          {t('assets.dialog.cancel')}
        </button>
        <button
          type="submit"
          className="assets-button assets-button--primary"
          aria-disabled={update.isPending || undefined}
          aria-busy={update.isPending || undefined}
        >
          {update.isPending ? t('assets.dialog.tags.saving') : t('assets.dialog.tags.submit')}
        </button>
      </div>
    </form>
  );
}

function entityName(entity: AssetUserResponse, fallback: string): string {
  return entity.name || entity.handle || fallback;
}

function TrashDialog({
  asset,
  onClose,
  onTrashed,
}: Readonly<{
  asset: AssetItemResponse | null;
  onClose: () => void;
  onTrashed: (asset: AssetItemResponse) => void;
}>) {
  const { t } = useTranslation();
  const cancelRef = useRef<HTMLButtonElement>(null);
  const trash = useTrashAsset();
  // Set once the server answers 409 asset.inUse: the dialog then lists them and offers the forced move.
  const [entities, setEntities] = useState<AssetUserResponse[] | null>(null);
  const close = () => {
    setEntities(null);
    onClose();
  };
  return (
    <ModalShell
      open={asset !== null}
      title={entities ? t('assets.dialog.inUse.title') : t('assets.dialog.trash.title')}
      initialFocus={cancelRef}
      busy={trash.isPending}
      onCancel={close}
    >
      {asset && (
        <TrashBody
          key={asset.id}
          asset={asset}
          cancelRef={cancelRef}
          trash={trash}
          entities={entities}
          onInUse={setEntities}
          onClose={close}
          onTrashed={(trashed) => {
            setEntities(null);
            onTrashed(trashed);
          }}
        />
      )}
    </ModalShell>
  );
}

function TrashBody({
  asset,
  cancelRef,
  trash,
  entities,
  onInUse,
  onClose,
  onTrashed,
}: Readonly<{
  asset: AssetItemResponse;
  cancelRef: RefObject<HTMLButtonElement>;
  trash: ReturnType<typeof useTrashAsset>;
  entities: AssetUserResponse[] | null;
  onInUse: (entities: AssetUserResponse[]) => void;
  onClose: () => void;
  onTrashed: (asset: AssetItemResponse) => void;
}>) {
  const { t } = useTranslation();
  const [problem, setProblem] = useState<string | null>(null);
  const inUse = entities !== null;

  function confirm() {
    setProblem(null);
    trash.mutate(inUse ? { id: asset.id, force: true } : { id: asset.id }, {
      onSuccess: (result) => {
        if (result.outcome === 'inUse') onInUse(result.entities);
        else onTrashed(asset);
      },
      onError: () => setProblem(t('assets.errors.trashFailed')),
    });
  }

  return (
    <>
      {inUse ? (
        <>
          <p className="assets-dialog__text">
            {t('assets.dialog.inUse.message', { title: asset.title })}
          </p>
          <ul className="assets-dialog__list">
            {entities.length === 0 ? (
              <li>{t('assets.dialog.inUse.unnamed')}</li>
            ) : (
              entities.map((entity) => (
                <li key={entity.id}>{entityName(entity, t('assets.dialog.inUse.unnamed'))}</li>
              ))
            )}
          </ul>
        </>
      ) : (
        <p className="assets-dialog__text">
          {t('assets.dialog.trash.message', { title: asset.title })}
        </p>
      )}
      {problem && (
        <p role="alert" className="assets-dialog__error">
          {problem}
        </p>
      )}
      <div className="assets-dialog__actions">
        <button
          ref={cancelRef}
          type="button"
          className="assets-button"
          disabled={trash.isPending}
          onClick={onClose}
        >
          {t('assets.dialog.cancel')}
        </button>
        <button
          type="button"
          className="assets-button assets-button--danger"
          aria-disabled={trash.isPending || undefined}
          aria-busy={trash.isPending || undefined}
          onClick={() => {
            if (!trash.isPending) confirm();
          }}
        >
          {trash.isPending
            ? t('assets.dialog.trash.busy')
            : inUse
              ? t('assets.dialog.inUse.confirm')
              : t('assets.dialog.trash.confirm')}
        </button>
      </div>
    </>
  );
}
