import { Eye } from '@phosphor-icons/react/dist/csr/Eye';
import { EyeSlash } from '@phosphor-icons/react/dist/csr/EyeSlash';
import { useTranslation } from 'react-i18next';

interface PasswordRevealButtonProps {
  shown: boolean;
  controlsId: string;
  onToggle: () => void;
}

export function PasswordRevealButton({ shown, controlsId, onToggle }: Readonly<PasswordRevealButtonProps>) {
  const { t } = useTranslation();
  return (
    <button
      type="button"
      className="auth-reveal"
      aria-label={t('auth.login.showPassword')}
      aria-pressed={shown}
      aria-controls={controlsId}
      onClick={onToggle}
    >
      {shown ? (
        <EyeSlash size={20} weight="regular" aria-hidden="true" />
      ) : (
        <Eye size={20} weight="regular" aria-hidden="true" />
      )}
    </button>
  );
}
