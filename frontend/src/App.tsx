import { ErrorBoundary } from '@flow-cortex/ui-kit';
import { QueryClientProvider } from '@tanstack/react-query';
import { BrowserRouter, Navigate, Outlet, Route, Routes, useLocation } from 'react-router-dom';
import './styles/tokens.css';
import './app/base.css';
import { AppShell } from './app/AppShell';
import { DocsPage } from './app/DocsPage';
import { demoPagesEnabled } from './app/featureFlags';
import { HomePage } from './app/HomePage';
import { IntegrationsPage } from './app/IntegrationsPage';
import { Layout } from './app/Layout';
import { queryClient } from './app/queryClient';
import { RunsPage } from './app/RunsPage';
import { ConfirmEmailPage } from './features/auth/ConfirmEmailPage';
import { LoginPage } from './features/auth/LoginPage';
import { PasswordSetupGate } from './features/auth/PasswordSetupGate';
import { RegisterPage } from './features/auth/RegisterPage';
import { ProfilePage } from './features/auth/ProfilePage';
import { RequireAuth } from './features/auth/RequireAuth';
import { SetPasswordPage } from './features/auth/SetPasswordPage';
import { PassportPage } from './features/passport/PassportPage';
import { WordingMemoryPage } from './features/wording/WordingMemoryPage';
import { RunProgressPage } from './features/workflow/RunProgressPage';
import { WorkflowDetailPage } from './features/workflow/WorkflowDetailPage';
import { WorkflowsListPage } from './features/workflow/WorkflowsListPage';

/** The page area inside the layout; keyed by path so navigating away from a failed page clears it. */
function ContainedOutlet() {
  const { pathname } = useLocation();
  return (
    <ErrorBoundary key={pathname}>
      <Outlet />
    </ErrorBoundary>
  );
}

export function App() {
  return (
    <QueryClientProvider client={queryClient}>
      <BrowserRouter>
        <Routes>
          <Route
            element={
              <AppShell>
                <Outlet />
              </AppShell>
            }
          >
            <Route path="/login" element={<LoginPage />} />
            <Route path="/register" element={<RegisterPage />} />
            <Route path="/confirm-email" element={<ConfirmEmailPage />} />
            {/* Not behind RequireAuth: the emailed link opens it signed out. */}
            <Route path="/set-password" element={<SetPasswordPage />} />
          </Route>
          {/* Outside both shells: open to strangers, and in Vietnamese while the shells are English. */}
          <Route path="/p/:code" element={<PassportPage />} />
          <Route
            element={
              <RequireAuth>
                <PasswordSetupGate>
                  <Layout />
                </PasswordSetupGate>
              </RequireAuth>
            }
          >
            <Route element={<ContainedOutlet />}>
              <Route index element={<HomePage />} />
              <Route path="profile" element={<ProfilePage />} />
              <Route path="wording-memory" element={<WordingMemoryPage />} />
              <Route path="workflows" element={<WorkflowsListPage />} />
              <Route path="workflows/:id" element={<WorkflowDetailPage />} />
              <Route path="workflows/:workflowId/runs/:runId" element={<RunProgressPage />} />
              <Route path="runs" element={<RunsPage />} />
              <Route path="runs/:runId" element={<RunProgressPage />} />
              {demoPagesEnabled() && <Route path="integrations" element={<IntegrationsPage />} />}
              <Route path="docs" element={<DocsPage />} />
              <Route path="docs/api" element={<DocsPage initialTab="api" />} />
              <Route path="docs/guides" element={<DocsPage initialTab="guides" />} />
            </Route>
          </Route>
          <Route path="*" element={<Navigate to="/" replace />} />
        </Routes>
      </BrowserRouter>
    </QueryClientProvider>
  );
}
