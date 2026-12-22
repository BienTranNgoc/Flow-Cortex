import { MagnifyingGlass } from '@phosphor-icons/react/dist/csr/MagnifyingGlass';
import { X } from '@phosphor-icons/react/dist/csr/X';
import { useId } from 'react';
import { useTranslation } from 'react-i18next';
import './SearchBar.css';

interface SearchBarProps {
  readonly value: string;
  readonly onChange: (next: string) => void;
  readonly placeholder?: string;
}

export function SearchBar({ value, onChange, placeholder }: Readonly<SearchBarProps>) {
  const { t } = useTranslation();
  const id = useId();
  return (
    <div className="dashboard-search" role="search">
      <label htmlFor={id} className="visually-hidden">
        {t('dashboard.search.label')}
      </label>
      <span className="dashboard-search__icon" aria-hidden="true">
        <MagnifyingGlass size={16} weight="regular" aria-hidden="true" />
      </span>
      <input
        id={id}
        type="search"
        className="dashboard-search__input"
        value={value}
        onChange={(e) => onChange(e.target.value)}
        placeholder={placeholder ?? t('dashboard.search.placeholder')}
        autoComplete="off"
        spellCheck={false}
      />
      {value && (
        <button
          type="button"
          className="dashboard-search__clear"
          aria-label={t('dashboard.search.clear')}
          onClick={() => onChange('')}
        >
          <X size={14} weight="regular" aria-hidden="true" />
        </button>
      )}
    </div>
  );
}
