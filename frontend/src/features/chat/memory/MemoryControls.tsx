import { useId } from 'react';
import { useTranslation } from 'react-i18next';
import { chatProblem } from '../chatProblem';
import { useExportMemory, useMemorySwitch } from './useChatMemory';

/** The member's own switch for remembering, and everything remembered as a file. */
export function MemoryControls({ memberEnabled }: Readonly<{ memberEnabled: boolean }>) {
  const { t } = useTranslation();
  const hintId = useId();
  const remember = useMemorySwitch();
  const download = useExportMemory();

  return (
    <div className="chat-memory__controls">
      <button
        type="button"
        role="switch"
        className="chat-switch"
        aria-checked={memberEnabled}
        aria-describedby={hintId}
        aria-disabled={remember.isPending || undefined}
        onClick={() => {
          if (!remember.isPending) remember.mutate(!memberEnabled);
        }}
      >
        <span className="chat-switch__track" aria-hidden="true">
          <span className="chat-switch__thumb" />
        </span>
        {t('chat.memory.switch.label')}
      </button>
      <button
        type="button"
        className="chat-button"
        aria-disabled={download.isPending || undefined}
        aria-busy={download.isPending || undefined}
        onClick={() => {
          if (!download.isPending) download.mutate();
        }}
      >
        {download.isPending ? t('chat.memory.export.pending') : t('chat.memory.export.action')}
      </button>
      <p id={hintId} className="chat-memory__intro">
        {t(memberEnabled ? 'chat.memory.switch.on' : 'chat.memory.switch.off')}
      </p>
      {remember.isError && (
        <p role="alert" className="form-error">
          {chatProblem(remember.error, t).message}
        </p>
      )}
      {download.isError && (
        <p role="alert" className="form-error">
          {t('chat.memory.export.failed')}
        </p>
      )}
    </div>
  );
}
