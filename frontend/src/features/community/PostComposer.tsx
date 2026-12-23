import { X } from '@phosphor-icons/react';
import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import { useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { failureMessage } from '../auth/useAuth';
import { extensionOf, IMAGE } from '../workflow/startRunSchema';
import { refusalCode, useMemberWorkflows } from './useCommunity';
import { useCreatePost } from './usePosts';

export const MAX_POST = 4000;
const MAX_IMAGES = 4;
const MAX_IMAGE_MB = IMAGE.maxBytes / (1024 * 1024);

interface Picked {
  readonly file: File;
  readonly url: string;
}

/** Writes a post: text, up to four images and one of the member's own published workflows. */
export function PostComposer({ username }: Readonly<{ username: string }>) {
  const { t } = useTranslation();
  const create = useCreatePost();
  const workflows = useMemberWorkflows(username);
  const [body, setBody] = useState('');
  const [images, setImages] = useState<readonly Picked[]>([]);
  const [workflowId, setWorkflowId] = useState('');
  const [problem, setProblem] = useState<string | null>(null);
  const fileInput = useRef<HTMLInputElement>(null);
  const chooseButton = useRef<HTMLButtonElement>(null);
  const focusChoose = useRef(false);
  const previews = useRef<string[]>([]);
  const id = useId();

  // After the render, because a full post has the button disabled until the removed image is gone.
  useEffect(() => {
    if (focusChoose.current) {
      focusChoose.current = false;
      chooseButton.current?.focus();
    }
  }, [images]);

  useEffect(() => {
    const made = previews.current;
    return () => made.forEach((url) => URL.revokeObjectURL(url));
  }, []);

  const pick = (files: readonly File[]) => {
    const next = [...images];
    let refused: string | null = null;
    for (const file of files) {
      if (!IMAGE.extensions.includes(extensionOf(file.name))) {
        refused = t('community.compose.imageType', { name: file.name });
      } else if (file.size === 0 || file.size > IMAGE.maxBytes) {
        refused = t('community.compose.imageSize', { name: file.name, max: MAX_IMAGE_MB });
      } else if (next.length === MAX_IMAGES) {
        refused = t('community.compose.imageCount', { max: MAX_IMAGES });
      } else {
        const url = URL.createObjectURL(file);
        previews.current.push(url);
        next.push({ file, url });
      }
    }
    setImages(next);
    setProblem(refused);
  };

  const submit = (event: FormEvent) => {
    event.preventDefault();
    if (create.isPending || body.trim() === '') return;
    create.mutate(
      { body, images: images.map((image) => image.file), workflowId: workflowId || null },
      {
        onSuccess: () => {
          setBody('');
          setImages([]);
          setWorkflowId('');
          setProblem(null);
        },
      },
    );
  };

  const failure = failureMessage(create, t, 'community.compose.failed');
  const published = (workflows.data?.pages ?? []).flatMap((page) => page.items);

  return (
    <form
      className="community-compose"
      onSubmit={submit}
      noValidate
      aria-label={t('community.compose.label')}
    >
      <div className="field">
        <label htmlFor={`${id}-body`}>{t('community.compose.body')}</label>
        <textarea
          id={`${id}-body`}
          rows={3}
          maxLength={MAX_POST}
          value={body}
          onChange={(event) => setBody(event.target.value)}
        />
      </div>
      <div className="field">
        <input
          ref={fileInput}
          type="file"
          multiple
          accept="image/jpeg,image/png,image/webp"
          hidden
          onChange={(event) => {
            pick([...(event.target.files ?? [])]);
            event.target.value = '';
          }}
        />
        <button
          ref={chooseButton}
          type="button"
          className="cortex-btn cortex-btn--secondary community-compose__choose"
          aria-describedby={`${id}-images-hint`}
          disabled={create.isPending || images.length === MAX_IMAGES}
          onClick={() => fileInput.current?.click()}
        >
          {t('community.compose.images')}
        </button>
        <p id={`${id}-images-hint`} className="community-list__meta">
          {t('community.compose.imagesHint', { count: MAX_IMAGES, max: MAX_IMAGE_MB })}
        </p>
      </div>
      {images.length > 0 && (
        <ul className="community-images">
          {images.map((image, index) => (
            <li key={image.url}>
              <img src={image.url} alt={t('community.compose.imageAlt', { n: index + 1 })} />
              <button
                type="button"
                className="cortex-btn cortex-btn--secondary community-images__remove"
                aria-label={t('community.compose.removeImage', { n: index + 1 })}
                disabled={create.isPending}
                onClick={() => {
                  setImages(images.filter((other) => other !== image));
                  setProblem(null);
                  focusChoose.current = true;
                }}
              >
                <X size={16} aria-hidden="true" />
              </button>
            </li>
          ))}
        </ul>
      )}
      {published.length > 0 && (
        <div className="field">
          <label htmlFor={`${id}-workflow`}>{t('community.compose.workflow')}</label>
          <select
            id={`${id}-workflow`}
            value={workflowId}
            onChange={(event) => setWorkflowId(event.target.value)}
          >
            <option value="">{t('community.compose.noWorkflow')}</option>
            {published.map((workflow) => (
              <option key={workflow.id} value={workflow.id}>
                {workflow.name}
              </option>
            ))}
          </select>
          {workflows.hasNextPage && (
            <button
              type="button"
              className="cortex-btn cortex-btn--ghost"
              disabled={workflows.isFetchingNextPage}
              onClick={() => void workflows.fetchNextPage()}
            >
              {t('community.compose.moreWorkflows')}
            </button>
          )}
        </div>
      )}
      {problem && (
        <p role="alert" className="form-error">
          {problem}
        </p>
      )}
      {create.isError && (
        <p role="alert" className="form-error">
          {failure}{' '}
          {refusalCode(create.error) === 'COMMUNITY_PROFILE_REQUIRED' && (
            <Link to="/profile">{t('community.page.settings')}</Link>
          )}
        </p>
      )}
      {create.isSuccess && body === '' && (
        <p role="status">{t('community.compose.published')}</p>
      )}
      <button
        type="submit"
        className="cortex-btn cortex-btn--primary"
        disabled={create.isPending || body.trim() === ''}
        aria-busy={create.isPending}
      >
        {t(create.isPending ? 'community.compose.publishing' : 'community.compose.publish')}
      </button>
    </form>
  );
}
