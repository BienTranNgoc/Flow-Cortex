import { Outlet } from 'react-router-dom';
import { usePreferencesQuery, useUpdatePreferences } from './usePreferences';

export interface NotificationPreferencesOutlet {
  readonly query: ReturnType<typeof usePreferencesQuery>;
  readonly update: ReturnType<typeof useUpdatePreferences>;
}

export function NotificationPreferencesLayout() {
  const query = usePreferencesQuery();
  const update = useUpdatePreferences();
  const context: NotificationPreferencesOutlet = { query, update };

  return <Outlet context={context} />;
}
