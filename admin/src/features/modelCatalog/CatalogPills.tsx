import { useTranslation } from 'react-i18next';
import { StatusPill } from '../../app/StatusPill';
import { adapterPill, resolutionPill, type StatusPillSpec } from './catalogOptions';

function SpecPill({ spec, status }: Readonly<{ spec: StatusPillSpec; status: string }>) {
  const { t } = useTranslation();
  return <StatusPill tone={spec.tone} label={spec.labelKey ? t(spec.labelKey) : status} />;
}

/** The on/off state of a capability. */
export function CapabilityStatePill({ enabled }: Readonly<{ enabled: boolean }>) {
  const { t } = useTranslation();
  return (
    <StatusPill
      tone={enabled ? 'success' : 'muted'}
      label={t(
        enabled ? 'modelCatalog.capabilities.state.on' : 'modelCatalog.capabilities.state.off',
      )}
    />
  );
}

/** What the runtime would do for a capability with no pin: the status, then the model it picks. */
export function ResolutionPill({
  status,
  modelKey,
}: Readonly<{ status: string; modelKey?: string | null | undefined }>) {
  return (
    <span className="model-catalog-descriptor">
      <SpecPill spec={resolutionPill(status)} status={status} />
      {modelKey && <code className="cortex-admin-table-job-id">{modelKey}</code>}
    </span>
  );
}

/** Whether the model row's provider can serve it. */
export function AdapterPill({ status }: Readonly<{ status: string }>) {
  return <SpecPill spec={adapterPill(status)} status={status} />;
}
