import type { EntityResponse } from '@flow-cortex/api-client';
import { ArrowLeft } from '@phosphor-icons/react';
import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { Link, useLocation, useNavigate, useParams } from 'react-router-dom';
import { BusyRegion } from '../../app/BusyRegion';
import { PageHeading } from '../../app/PageHeading';
import { Skeleton } from '../../app/Skeleton';
import { StatusBlock } from '../../app/StatusBlock';
import { EntityCategoryField } from './components/EntityCategoryField';
import { KindSwitchDialog, UnsavedLeaveDialog } from './components/EntityDialogs';
import { EntityKindFields } from './components/EntityKindFields';
import { EntityPartsEditor } from './components/EntityPartsEditor';
import { EntityTagsField } from './components/EntityTagsField';
import {
  HANDLE_MAX,
  NAME_MAX,
  fieldErrorsOf,
  isConflict,
  isHandleConflict,
  isNotFound,
  problemMessageOf,
} from './entitiesApi';
import {
  ENTITY_KINDS,
  buildCreateRequest,
  buildUpdateRequest,
  draftFromEntity,
  emptyDraft,
  hasKindSpecificData,
  isDraftDirty,
  validateEntityDraft,
  type EntityDraft,
  type EntityKind,
  type EntityValidationErrors,
} from './entityRules';
import { useCreateEntity, useUpdateEntity } from './hooks/useEntityMutations';
import { useEntity } from './hooks/useEntityQueries';
import { useUnsavedNavigationGuard } from './hooks/useUnsavedNavigationGuard';
import './entities.css';

export interface EntityFormPageProps {
  readonly mode: 'create' | 'edit';
}

interface SubmitAlert {
  readonly kind: 'conflict' | 'error';
  readonly message: string;
}

interface FormLocationState {
  readonly fromSearch?: string;
}

function hasVersionConflictDetail(error: unknown): boolean {
  const detail = problemMessageOf(error)?.normalize('NFC').toLowerCase() ?? '';
  return (
    detail.includes('version') ||
    detail.includes('phiên bản') ||
    detail.includes('reload') ||
    detail.includes('tải lại')
  );
}

export function EntityFormPage({ mode }: Readonly<EntityFormPageProps>) {
  const { t } = useTranslation();
  const navigate = useNavigate();
  const location = useLocation();
  const { entityId = '' } = useParams();
  const nameId = useId();
  const nameErrorId = useId();
  const handleId = useId();
  const handleHintId = useId();
  const handleErrorId = useId();

  const locationState = location.state as FormLocationState | null;
  const fromSearch =
    typeof locationState?.fromSearch === 'string' && locationState.fromSearch.startsWith('?')
      ? locationState.fromSearch
      : '';

  const formRef = useRef<HTMLFormElement>(null);
  const nameRef = useRef<HTMLInputElement>(null);
  const handleRef = useRef<HTMLInputElement>(null);
  const alertRef = useRef<HTMLDivElement>(null);
  const submittingRef = useRef(false);
  const initializedEntityIdRef = useRef<string | null>(null);

  const entityQuery = useEntity(mode === 'edit' ? entityId : '');
  const createMutation = useCreateEntity();
  const updateMutation = useUpdateEntity();

  const [loadedEntity, setLoadedEntity] = useState<EntityResponse | null>(null);
  const [original, setOriginal] = useState<EntityDraft>(() => emptyDraft('brand'));
  const [draft, setDraft] = useState<EntityDraft>(() => emptyDraft('brand'));
  const [pendingKind, setPendingKind] = useState<EntityKind | null>(null);
  const [clientErrors, setClientErrors] = useState<EntityValidationErrors>({});
  const [serverFieldErrors, setServerFieldErrors] = useState<Record<string, string>>({});
  const [submitAlert, setSubmitAlert] = useState<SubmitAlert | null>(null);

  useEffect(() => {
    if (mode !== 'edit' || !entityQuery.data) return;
    if (initializedEntityIdRef.current === entityQuery.data.id) return;
    initializedEntityIdRef.current = entityQuery.data.id;
    const loaded = draftFromEntity(entityQuery.data);
    setLoadedEntity(entityQuery.data);
    setOriginal(loaded);
    setDraft(loaded);
    setClientErrors({});
    setServerFieldErrors({});
    setSubmitAlert(null);
  }, [mode, entityQuery.data]);

  const isPending = createMutation.isPending || updateMutation.isPending;
  const dirty =
    mode === 'create'
      ? isDraftDirty(original, draft)
      : Boolean(loadedEntity && isDraftDirty(original, draft));

  const guard = useUnsavedNavigationGuard(dirty);
  const cancelTarget = mode === 'edit' && entityId ? `/entities/${entityId}` : '/entities';

  const resolvedErrors: Record<string, string> = {};
  for (const [key, issue] of Object.entries(clientErrors)) {
    resolvedErrors[key] = issue.params ? t(issue.key, issue.params) : t(issue.key);
  }
  for (const [key, message] of Object.entries(serverFieldErrors)) {
    resolvedErrors[key] = message;
  }

  function clearFieldError(key: string) {
    setClientErrors((prev) => {
      if (!(key in prev)) return prev;
      const next = { ...prev };
      delete next[key];
      return next;
    });
    setServerFieldErrors((prev) => {
      if (!(key in prev)) return prev;
      const next = { ...prev };
      delete next[key];
      return next;
    });
  }

  function applyKindSwitch(nextKind: EntityKind) {
    const base = emptyDraft(nextKind);
    setDraft({
      ...base,
      name: draft.name,
      handle: draft.handle,
      categoryLabel: draft.categoryLabel,
      tags: [...draft.tags],
    });
    setClientErrors({});
    setServerFieldErrors({});
    setPendingKind(null);
  }

  function handleSelectKind(nextKind: EntityKind) {
    if (nextKind === draft.kind) return;
    if (hasKindSpecificData(draft)) {
      setPendingKind(nextKind);
    } else {
      applyKindSwitch(nextKind);
    }
  }

  function focusFirstError(errors: Record<string, unknown>) {
    const keys = Object.keys(errors);
    const first = keys[0];
    if (!first) return;
    if (first === 'name') {
      nameRef.current?.focus();
      return;
    }
    if (first === 'handle') {
      handleRef.current?.focus();
      return;
    }
    const target =
      formRef.current?.querySelector<HTMLElement>(
        `input[data-field-key="${first}"], textarea[data-field-key="${first}"], select[data-field-key="${first}"], button[data-field-key="${first}"]`,
      ) ??
      formRef.current?.querySelector<HTMLElement>(
        `[data-field-key="${first}"] input, [data-field-key="${first}"] textarea, [data-field-key="${first}"] select`,
      );
    if (target) {
      target.focus();
      return;
    }
    alertRef.current?.focus();
  }

  function handleMutationError(error: unknown, fallbackKey: string, handleChanged = false) {
    submittingRef.current = false;
    const serverFields = fieldErrorsOf(error);

    if (isConflict(error)) {
      const treatAsHandleConflict =
        mode === 'create' ||
        isHandleConflict(error, serverFields) ||
        (handleChanged && !hasVersionConflictDetail(error));
      if (treatAsHandleConflict) {
        const message =
          serverFields.handle ?? problemMessageOf(error) ?? t('entities.errors.handleTaken');
        setServerFieldErrors({ ...serverFields, handle: message });
        handleRef.current?.focus();
        return;
      }
      setSubmitAlert({
        kind: 'conflict',
        message: problemMessageOf(error) ?? t('entities.errors.conflict'),
      });
      alertRef.current?.focus();
      return;
    }

    if (Object.keys(serverFields).length > 0) {
      setServerFieldErrors(serverFields);
      setSubmitAlert({
        kind: 'error',
        message: problemMessageOf(error) ?? t(fallbackKey),
      });
      focusFirstError(serverFields);
      return;
    }

    setSubmitAlert({
      kind: 'error',
      message: problemMessageOf(error) ?? t(fallbackKey),
    });
    alertRef.current?.focus();
  }

  function submitDraft() {
    if (submittingRef.current || isPending) return;
    setSubmitAlert(null);
    setServerFieldErrors({});

    const validation = validateEntityDraft(draft, mode);
    if (Object.keys(validation).length > 0) {
      setClientErrors(validation);
      focusFirstError(validation);
      return;
    }
    setClientErrors({});

    if (mode === 'create') {
      submittingRef.current = true;
      createMutation.mutate(buildCreateRequest(draft), {
        onSuccess: (created) => {
          submittingRef.current = false;
          setOriginal(draft);
          navigate(`/entities/${created.id}`, {
            state: {
              notice: { tone: 'ok', text: t('entities.status.created', { name: created.name }) },
            },
          });
        },
        onError: (error) => handleMutationError(error, 'entities.errors.createFailed'),
      });
      return;
    }

    if (!loadedEntity) return;
    const patch = buildUpdateRequest(loadedEntity, draft);
    if (!patch) return;

    submittingRef.current = true;
    updateMutation.mutate(
      { id: loadedEntity.id, body: patch },
      {
        onSuccess: (updated) => {
          submittingRef.current = false;
          setLoadedEntity(updated);
          setOriginal(draft);
          navigate(`/entities/${updated.id}`, {
            state: {
              ...(fromSearch ? { fromSearch } : {}),
              notice: { tone: 'ok', text: t('entities.status.updated', { name: updated.name }) },
            },
          });
        },
        onError: (error) =>
          handleMutationError(error, 'entities.errors.updateFailed', patch.handle !== undefined),
      },
    );
  }

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    submitDraft();
  }

  async function handleReloadLatest() {
    const result = await entityQuery.refetch();
    if (!result.isError && result.data) {
      const fresh = draftFromEntity(result.data);
      setLoadedEntity(result.data);
      setOriginal(fresh);
      setDraft(fresh);
      setClientErrors({});
      setServerFieldErrors({});
      setSubmitAlert(null);
    } else if (result.isError) {
      setSubmitAlert({
        kind: 'conflict',
        message: problemMessageOf(result.error) ?? t('entities.detail.failed'),
      });
      alertRef.current?.focus();
    }
  }

  const backLink = (
    <Link
      to={cancelTarget}
      state={mode === 'edit' && fromSearch ? { fromSearch } : undefined}
      className="action-link entities-back"
    >
      <ArrowLeft size={16} aria-hidden="true" />
      {mode === 'create' ? t('entities.form.backToList') : t('entities.form.backToDetail')}
    </Link>
  );

  if (mode === 'edit' && entityQuery.isPending) {
    return (
      <div className="entities-page">
        {backLink}
        <BusyRegion label={t('entities.detail.loading')}>
          <Skeleton shape="card" />
        </BusyRegion>
      </div>
    );
  }

  if (mode === 'edit' && !entityQuery.data) {
    return (
      <div className="entities-page">
        {backLink}
        {isNotFound(entityQuery.error) ? (
          <>
            <PageHeading title={t('entities.detail.notFoundTitle')} />
            <StatusBlock
              kind="error"
              message={t('entities.detail.notFound')}
              action={{ label: t('entities.detail.notFoundAction'), to: '/entities' }}
            />
          </>
        ) : (
          <StatusBlock
            kind="error"
            message={t('entities.detail.failed')}
            action={{ label: t('entities.detail.retry'), onClick: () => void entityQuery.refetch() }}
          />
        )}
      </div>
    );
  }

  const headingTitle =
    mode === 'create'
      ? t('entities.form.createTitle')
      : t('entities.form.editTitle', { name: loadedEntity?.name ?? entityQuery.data?.name ?? '' });

  return (
    <div className="entities-page">
      {backLink}
      <PageHeading
        breadcrumbs={[
          { label: t('common.nav.entities'), to: '/entities' },
          { label: headingTitle },
        ]}
        title={headingTitle}
      />

      {submitAlert && (
        <div
          ref={alertRef}
          role="alert"
          tabIndex={-1}
          className={
            submitAlert.kind === 'conflict'
              ? 'entities-alert entities-alert--warning'
              : 'entities-alert'
          }
        >
          <p className="entities-alert__text">{submitAlert.message}</p>
          {submitAlert.kind === 'conflict' ? (
            <button
              type="button"
              className="entities-button entities-button--sm"
              onClick={() => void handleReloadLatest()}
            >
              {t('entities.form.conflictReload')}
            </button>
          ) : (
            <button
              type="button"
              className="entities-button entities-button--sm"
              disabled={isPending}
              onClick={submitDraft}
            >
              {t('entities.page.retry')}
            </button>
          )}
        </div>
      )}

      <form ref={formRef} className="entities-form" onSubmit={handleSubmit} noValidate>
        <section className="entities-section">
          <div className="entities-field">
            <span className="entities-field__label">{t('entities.form.kindLabel')}</span>
            {mode === 'create' ? (
              <>
                <div
                  className="entities-kind-grid"
                  role="group"
                  aria-label={t('entities.form.kindLabel')}
                >
                  {ENTITY_KINDS.map((kind) => (
                    <button
                      key={kind}
                      type="button"
                      className="entities-kind-option"
                      aria-pressed={draft.kind === kind}
                      onClick={() => handleSelectKind(kind)}
                    >
                      <span className="entities-kind-option__title">
                        {t(`entities.kind.${kind}`)}
                      </span>
                    </button>
                  ))}
                </div>
                <p className="entities-field__hint">
                  {t(`entities.kind.description.${draft.kind}`)}
                </p>
                <p className="entities-field__hint">{t('entities.form.kindHint')}</p>
              </>
            ) : (
              <div>
                <span className={`entities-badge entities-badge--${draft.kind}`}>
                  {t(`entities.kind.${draft.kind}`)}
                </span>
                <p className="entities-field__hint">{t('entities.form.kindImmutableHint')}</p>
              </div>
            )}
          </div>

          <div className="entities-field" data-field-key="name">
            <label htmlFor={nameId} className="entities-field__label">
              {t('entities.form.nameLabel')}
            </label>
            <input
              ref={nameRef}
              id={nameId}
              type="text"
              className="entities-input"
              value={draft.name}
              maxLength={NAME_MAX}
              placeholder={t('entities.form.namePlaceholder')}
              aria-invalid={resolvedErrors.name ? true : undefined}
              aria-describedby={resolvedErrors.name ? nameErrorId : undefined}
              onChange={(event) => {
                clearFieldError('name');
                setDraft((prev) => ({ ...prev, name: event.target.value }));
              }}
            />
            {resolvedErrors.name && (
              <p id={nameErrorId} className="entities-field__error">
                {resolvedErrors.name}
              </p>
            )}
          </div>

          <div className="entities-field" data-field-key="handle">
            <label htmlFor={handleId} className="entities-field__label">
              {t('entities.form.handleLabel')}
            </label>
            <input
              ref={handleRef}
              id={handleId}
              type="text"
              className="entities-input"
              value={draft.handle}
              maxLength={HANDLE_MAX}
              placeholder={t('entities.form.handlePlaceholder')}
              aria-invalid={resolvedErrors.handle ? true : undefined}
              aria-describedby={resolvedErrors.handle ? handleErrorId : handleHintId}
              onChange={(event) => {
                clearFieldError('handle');
                setDraft((prev) => ({ ...prev, handle: event.target.value }));
              }}
            />
            <p id={handleHintId} className="entities-field__hint">
              {t('entities.form.handleHint')}
            </p>
            {resolvedErrors.handle && (
              <p id={handleErrorId} className="entities-field__error">
                {resolvedErrors.handle}
              </p>
            )}
          </div>

          <EntityCategoryField
            value={draft.categoryLabel}
            error={resolvedErrors.categoryLabel}
            onChange={(categoryLabel) => {
              clearFieldError('categoryLabel');
              setDraft((prev) => ({ ...prev, categoryLabel }));
            }}
          />

          <EntityTagsField
            tags={draft.tags}
            error={resolvedErrors.tags}
            onChange={(tags) => {
              clearFieldError('tags');
              setDraft((prev) => ({ ...prev, tags }));
            }}
          />
        </section>

        <section className="entities-section">
          <h2 className="entities-section__title">{t('entities.form.fieldsSection')}</h2>
          <EntityKindFields
            kind={draft.kind}
            fields={draft.fields}
            errors={resolvedErrors}
            onChange={(key, value) => {
              clearFieldError(`fields.${key}`);
              clearFieldError('fields');
              setDraft((prev) => ({
                ...prev,
                fields: { ...prev.fields, [key]: value },
              }));
            }}
          />
        </section>

        <EntityPartsEditor
          kind={draft.kind}
          parts={draft.parts}
          errors={resolvedErrors}
          onChange={(parts) => {
            clearFieldError('parts');
            setDraft((prev) => ({ ...prev, parts }));
          }}
        />

        <div className="entities-form__actions">
          <button
            type="submit"
            className="entities-button entities-button--primary"
            disabled={isPending || (mode === 'edit' && !dirty)}
            aria-busy={isPending || undefined}
          >
            {isPending
              ? t('entities.form.saving')
              : mode === 'create'
                ? t('entities.form.saveCreate')
                : t('entities.form.saveEdit')}
          </button>
          <button
            type="button"
            className="entities-button"
            disabled={isPending}
            onClick={() =>
              guard.guardAction(() => {
                if (mode === 'edit' && fromSearch) {
                  navigate(cancelTarget, { state: { fromSearch } });
                } else {
                  navigate(cancelTarget);
                }
              })
            }
          >
            {t('entities.form.cancel')}
          </button>
        </div>
      </form>

      <UnsavedLeaveDialog
        open={guard.pending}
        onStay={guard.cancelLeave}
        onDiscard={guard.confirmLeave}
      />

      <KindSwitchDialog
        open={pendingKind !== null}
        onCancel={() => setPendingKind(null)}
        onConfirm={() => {
          if (pendingKind) applyKindSwitch(pendingKind);
        }}
      />
    </div>
  );
}
