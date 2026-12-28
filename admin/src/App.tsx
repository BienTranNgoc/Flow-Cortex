import { Toaster } from '@flow-cortex/ui-kit';
import { QueryClientProvider } from '@tanstack/react-query';
import type { ReactElement } from 'react';
import { useTranslation } from 'react-i18next';
import { BrowserRouter, Navigate, Route, Routes } from 'react-router-dom';
import './styles/tokens.css';
import './styles/base.css';
import { AdminLayout } from './app/shell/AdminLayout';
import { reachableItems } from './app/shell/nav';
import { queryClient } from './app/queryClient';
import { RequireAdminApp } from './app/guards/RequireAdminApp';
import { LoginPage } from './features/auth/LoginPage';
import { useMeQuery } from './features/auth/useAuth';
import { AdminAccountsPage } from './features/adminAccounts/AdminAccountsPage';
import { AuditLogPage } from './features/audit/AuditLogPage';
import { AuthLookPage } from './features/authLook/AuthLookPage';
import { ChatLogPage } from './features/chat/ChatLogPage';
import { ChatSettingsPage } from './features/chat/ChatSettingsPage';
import { ChatUsagePage } from './features/chat/ChatUsagePage';
import { CommunityReportsPage } from './features/communityReports/CommunityReportsPage';
import { DocumentEditorPage } from './features/content/DocumentEditorPage';
import { DocumentsPage } from './features/content/DocumentsPage';
import { MediaLibraryPage } from './features/content/MediaLibraryPage';
import { CreditsPage } from './features/credits/CreditsPage';
import { MemberCreditsPage } from './features/credits/MemberCreditsPage';
import { DashboardPage } from './features/dashboard/DashboardPage';
import { FeatureSwitchesPage } from './features/featureSwitches/FeatureSwitchesPage';
import { MediaJobsPage } from './features/mediaJobs/MediaJobsPage';
import { CapabilityPage } from './features/modelCatalog/CapabilityPage';
import { ModelCatalogPage } from './features/modelCatalog/ModelCatalogPage';
import { OnboardingSamplePage } from './features/onboarding/OnboardingSamplePage';
import { RoleDetailPage } from './features/roles/RoleDetailPage';
import { RolesPage } from './features/roles/RolesPage';
import { PhoneVerificationStatusPage } from './features/phoneVerification/PhoneVerificationStatusPage';
import { ProvidersPage } from './features/providers/ProvidersPage';
import { RunDetailPage } from './features/runs/RunDetailPage';
import { PaymentReviewsPage } from './features/paymentReviews/PaymentReviewsPage';
import { PaymentSettingsPage } from './features/paymentSettings/PaymentSettingsPage';
import { RunsPage } from './features/runs/RunsPage';
import { SettingsPage } from './features/settings/SettingsPage';
import { SmsOutboxPage } from './features/smsOutbox/SmsOutboxPage';
import { ArticleEditorPage } from './features/support/kb/ArticleEditorPage';
import { ArticlesPage } from './features/support/kb/ArticlesPage';
import { TopicGroupsPage } from './features/support/kb/TopicGroupsPage';
import { RequestDetailPage } from './features/support/requests/RequestDetailPage';
import { RequestsInboxPage } from './features/support/requests/RequestsInboxPage';
import { SupportSettingsPage } from './features/support/settings/SupportSettingsPage';
import { TrendTaxonomyPage } from './features/trend/TrendTaxonomyPage';
import { UserDetailPage } from './features/users/UserDetailPage';
import { UsersPage } from './features/users/UsersPage';
import { WorkflowReportDetailPage } from './features/workflowReports/WorkflowReportDetailPage';
import { WorkflowReportsPage } from './features/workflowReports/WorkflowReportsPage';
import { WorkflowReportPage } from './features/workflows/WorkflowReportPage';
import { WorkflowsPage } from './features/workflows/WorkflowsPage';

const PAGES: Record<string, ReactElement> = {
  '/dashboard': <DashboardPage />,
  '/workflows': <WorkflowsPage />,
  '/runs': <RunsPage />,
  '/workflow-reports': <WorkflowReportsPage />,
  '/community-reports': <CommunityReportsPage />,
  '/users': <UsersPage />,
  '/credits': <CreditsPage />,
  '/providers': <ProvidersPage />,
  '/model-catalog': <ModelCatalogPage />,
  '/sms-outbox': <SmsOutboxPage />,
  '/phone-verification': <PhoneVerificationStatusPage />,
  '/settings': <SettingsPage />,
  '/auth-look': <AuthLookPage />,
  '/features': <FeatureSwitchesPage />,
  '/media-jobs': <MediaJobsPage />,
  '/onboarding-sample': <OnboardingSamplePage />,
  '/admin-accounts': <AdminAccountsPage />,
  '/roles': <RolesPage />,
  '/audit': <AuditLogPage />,
  '/payment-settings': <PaymentSettingsPage />,
  '/payment-reviews': <PaymentReviewsPage />,
  '/support/articles': <ArticlesPage />,
  '/support/groups': <TopicGroupsPage />,
  '/support/requests': <RequestsInboxPage />,
  '/support/settings': <SupportSettingsPage />,
  '/chat/settings': <ChatSettingsPage />,
  '/chat/usage': <ChatUsagePage />,
  '/chat/conversations': <ChatLogPage />,
  '/content/documents': <DocumentsPage />,
  '/content/media': <MediaLibraryPage />,
  '/content/trend-taxonomy': <TrendTaxonomyPage />,
};

/** Pages under a sidebar entry, routable only where that entry is. */
const CHILD_PAGES: { parent: string; path: string; element: ReactElement }[] = [
  { parent: '/workflows', path: '/workflows/:workflowId', element: <WorkflowReportPage /> },
  { parent: '/runs', path: '/runs/:runId', element: <RunDetailPage /> },
  {
    parent: '/workflow-reports',
    path: '/workflow-reports/:reportId',
    element: <WorkflowReportDetailPage />,
  },
  { parent: '/users', path: '/users/:userId', element: <UserDetailPage /> },
  { parent: '/credits', path: '/credits/:userId', element: <MemberCreditsPage /> },
  { parent: '/model-catalog', path: '/model-catalog/:capability', element: <CapabilityPage /> },
  { parent: '/roles', path: '/roles/new', element: <RoleDetailPage /> },
  { parent: '/roles', path: '/roles/:code', element: <RoleDetailPage /> },
  { parent: '/support/articles', path: '/support/articles/:articleId', element: <ArticleEditorPage /> },
  { parent: '/support/requests', path: '/support/requests/:number', element: <RequestDetailPage /> },
  { parent: '/content/documents', path: '/content/documents/:slug', element: <DocumentEditorPage /> },
];

/** Routes exist only for the entries the role may open; anything else lands on the first of them. */
function AdminRoutes() {
  const { t } = useTranslation();
  const items = reachableItems(useMeQuery().data);
  const home = items[0]?.path;

  return (
    <Routes>
      <Route element={<AdminLayout />}>
        {items.map((item) => (
          <Route key={item.path} path={item.path} element={PAGES[item.path]} />
        ))}
        {CHILD_PAGES.filter((child) => items.some((item) => item.path === child.parent)).map(
          (child) => (
            <Route key={child.path} path={child.path} element={child.element} />
          ),
        )}
        <Route
          path="*"
          element={home ? <Navigate to={home} replace /> : <p>{t('common.shell.noPage')}</p>}
        />
      </Route>
    </Routes>
  );
}

export function App() {
  return (
    <QueryClientProvider client={queryClient}>
      <Toaster position="top-right" />
      <BrowserRouter>
        <Routes>
          <Route path="/login" element={<LoginPage />} />
          <Route
            path="*"
            element={
              <RequireAdminApp>
                <AdminRoutes />
              </RequireAdminApp>
            }
          />
        </Routes>
      </BrowserRouter>
    </QueryClientProvider>
  );
}
