import { ErrorBoundary, Toaster } from '@flow-cortex/ui-kit';
import { QueryClientProvider } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { lazy, Suspense } from 'react';
import {
  BrowserRouter,
  Navigate,
  Outlet,
  Route,
  Routes,
  useLocation,
  useOutletContext,
} from 'react-router-dom';
import './styles/tokens.css';
import './app/base.css';
import { AccountCacheReset } from './app/AccountCacheReset';
import { HomePage } from './app/home/HomePage';
import { Layout } from './app/Layout';
import { SectionFrame } from './app/layout/SectionFrame';
import { queryClient } from './app/queryClient';
import { useFeatures } from './app/useFeatures';
import { AuthLayout } from './features/auth/AuthLayout';
import { AcceptedTermsPage } from './features/billing/AcceptedTermsPage';
import { BillingProfilesPage } from './features/billing/BillingProfilesPage';
import { PaymentHistoryPage } from './features/billing/PaymentHistoryPage';
import { PlansPage } from './features/billing/PlansPage';
import { RenewPlanPage } from './features/billing/RenewPlanPage';
import { TopupEntryPage } from './features/billing/TopupEntryPage';
import { TopupPaymentPage } from './features/billing/TopupPaymentPage';
import { TransactionDetailPage } from './features/billing/TransactionDetailPage';
import { UpgradePlanPage } from './features/billing/UpgradePlanPage';
import { BuilderDashboardPage } from './features/builderDashboard/BuilderDashboardPage';
import { CommunityFeatureGate } from './features/community/CommunityFeatureGate';
import { FeedPage } from './features/community/FeedPage';
import { MemberPage } from './features/community/MemberPage';
import { PostPage } from './features/community/PostPage';
import { VisitorFrame } from './features/community/VisitorFrame';
import { ConfirmEmailPage } from './features/auth/ConfirmEmailPage';
import { EmailUnsubscribePage } from './features/auth/EmailUnsubscribePage';
import { ChatFeatureGate } from './features/chat/ChatFeatureGate';
import { ChatPage } from './features/chat/ChatPage';
import { HistoryPage } from './features/chat/history/HistoryPage';
import { MemoryPage } from './features/chat/memory/MemoryPage';
import { CreditLedgerPage } from './features/credits/CreditLedgerPage';
import { MemberProfilePage } from './features/chat/profile/MemberProfilePage';
import { DocsPage } from './features/docs/DocsPage';
import { FilmFeatureGate } from './features/film/FilmFeatureGate';
import { FilmPage } from './features/film/FilmPage';
import { FilmSamplePage } from './features/film/FilmSamplePage';
import { FilmStartPage } from './features/film/FilmStartPage';
import { DriveRedirect } from './features/assets/DriveRedirect';
import { IntegrationsPage } from './features/integrations/IntegrationsPage';
import { ExplorePage } from './features/marketplace/ExplorePage';
import { ForgotPasswordPage } from './features/auth/ForgotPasswordPage';
import { LoginPage } from './features/auth/LoginPage';
import { OAuthConsentRoute } from './features/auth/OAuthConsentPage';
import { PasswordSetupGate } from './features/auth/PasswordSetupGate';
import { PendingDeletionGate } from './features/auth/PendingDeletionGate';
import { PendingDeletionPage } from './features/auth/PendingDeletionPage';
import { PhoneGate } from './features/auth/PhoneGate';
import { RegisterPage } from './features/auth/RegisterPage';
import { ProfilePage } from './features/auth/ProfilePage';
import { RequireAuth } from './features/auth/RequireAuth';
import { ResetPasswordPage } from './features/auth/ResetPasswordPage';
import { SetPasswordPage } from './features/auth/SetPasswordPage';
import { TotpSignInPage } from './features/auth/TotpSignInPage';
import { useMeQuery } from './features/auth/useAuth';
import { VerifyPhonePage } from './features/auth/VerifyPhonePage';
import { LegalDocumentPage } from './features/legal/LegalDocumentPage';
import { LegalHistoryPage } from './features/legal/LegalHistoryPage';
import { LegalIndexPage } from './features/legal/LegalIndexPage';
import { LegalLayout } from './features/legal/LegalLayout';
import { LegalVersionPage } from './features/legal/LegalVersionPage';
import { RunHistoryPage } from './features/runHistory/RunHistoryPage';
import { BatchDetailPage } from './features/batches/BatchDetailPage';
import { BatchesPage } from './features/batches/BatchesPage';
import { AssetDetailPage } from './features/assets/AssetDetailPage';
import { AssetsPage } from './features/assets/AssetsPage';
import { EntitiesPage } from './features/entities/EntitiesPage';
import { EntityDetailPage } from './features/entities/EntityDetailPage';
import { EntityFormPage } from './features/entities/EntityFormPage';
import { SchedulesFeatureGate } from './features/schedules/SchedulesFeatureGate';
import { SchedulesPage } from './features/schedules/SchedulesPage';
import { NotificationPreferencesLayout } from './features/notifications/NotificationPreferencesLayout';
import { NotificationPreferencesPage } from './features/notifications/NotificationPreferencesPage';
import { NotificationsPage } from './features/notifications/NotificationsPage';
import { TrashFeatureGate } from './features/trash/TrashFeatureGate';
import { TrashPage } from './features/trash/TrashPage';
import { CvCheckPage } from './features/cvCheck/CvCheckPage';
import { CvCheckRunPage } from './features/cvCheck/CvCheckRunPage';
import { PassportPage } from './features/passport/PassportPage';
import { WordingMemoryPage } from './features/wording/WordingMemoryPage';
import { RunProgressPage } from './features/workflow/RunProgressPage';
import { WorkflowDetailPage } from './features/workflow/WorkflowDetailPage';
import { WorkflowsListPage } from './features/workflow/WorkflowsListPage';
import { SharedWorkflowPage } from './features/workflow/sharing/SharedWorkflowPage';
import { WorkflowBuilderPage } from './features/workflowBuilder/WorkflowBuilderPage';

/**
 * A route's page area; keyed by path so navigating away from a failed page clears it. Used again
 * inside a section, so its menu outlives a failed page.
 */
function ContainedOutlet() {
  const { pathname } = useLocation();
  const context = useOutletContext();
  const { t } = useTranslation();
  return (
    <ErrorBoundary
      key={pathname}
      labels={{
        title: t('common.errorView.title'),
        message: t('common.errorView.message'),
        reload: t('common.errorView.reload'),
        retry: t('common.errorView.retry'),
      }}
    >
      <Outlet context={context} />
    </ErrorBoundary>
  );
}

const SupportWidget = lazy(() =>
  import('./features/support/SupportWidget').then((module) => ({ default: module.SupportWidget })),
);

// The widget is global and its unread poll is refused by the deletion gate, so a signed-in member
// gets it only once `/me` says the account is free.
function SupportWidgetWhenOn() {
  const { supportWidget } = useFeatures();
  const me = useMeQuery();
  const held = me.isLoading || Boolean(me.data?.accountDeletion);
  return supportWidget && !held ? (
    <ErrorBoundary fallback={null}>
      <Suspense fallback={null}>
        <SupportWidget />
      </Suspense>
    </ErrorBoundary>
  ) : null;
}

// The public passport page asks for nothing but the passport, so the widget and its requests stay out.
function SupportWidgetOutsidePassport() {
  const { pathname } = useLocation();
  return pathname.startsWith('/p/') ? null : <SupportWidgetWhenOn />;
}

// A failed chunk renders nothing: the route element sits outside ContainedOutlet's ErrorBoundary.
const OnboardingFlow = lazy(() =>
  import('./features/onboarding/OnboardingFlow.tsx')
    .then((module) => ({ default: module.OnboardingFlow }))
    .catch(() => ({ default: () => null })),
);

function OnboardingFlowWhenOn() {
  const { onboarding } = useFeatures();
  return onboarding ? (
    <Suspense fallback={null}>
      <OnboardingFlow />
    </Suspense>
  ) : null;
}

const chatPage = (
  <ChatFeatureGate>
    <ChatPage />
  </ChatFeatureGate>
);

const historyPage = (
  <ChatFeatureGate>
    <HistoryPage />
  </ChatFeatureGate>
);

const memoryPage = (
  <ChatFeatureGate>
    <MemoryPage />
  </ChatFeatureGate>
);

const memberProfilePage = (
  <ChatFeatureGate>
    <MemberProfilePage />
  </ChatFeatureGate>
);

export function App() {
  return (
    <QueryClientProvider client={queryClient}>
      <Toaster position="top-right" />
      <AccountCacheReset />
      <BrowserRouter>
        <Routes>
          <Route element={<AuthLayout />}>
            <Route path="/login" element={<LoginPage />} />
            {/* Not behind RequireAuth: the sign-in it completes has no token until the code is right. */}
            <Route path="/login/totp" element={<TotpSignInPage />} />
            <Route path="/register" element={<RegisterPage />} />
            <Route path="/confirm-email" element={<ConfirmEmailPage />} />
            {/* Not behind RequireAuth: the emailed link opens it signed out. */}
            <Route path="/set-password" element={<SetPasswordPage />} />
            <Route path="/forgot-password" element={<ForgotPasswordPage />} />
            <Route path="/reset-password" element={<ResetPasswordPage />} />
            <Route path="/email/unsubscribe/:token" element={<EmailUnsubscribePage />} />
            {/* Not behind RequireAuth: a share link shows its preview signed out. */}
            <Route path="/w/:key" element={<SharedWorkflowPage />} />
            {/* Signs in through RequireAuth, yet stays outside PasswordSetupGate and the app Layout. */}
            <Route path="/oauth/authorize" element={<OAuthConsentRoute />} />
            <Route
              element={
                <RequireAuth>
                  <PasswordSetupGate>
                    <Outlet />
                  </PasswordSetupGate>
                </RequireAuth>
              }
            >
              <Route
                path="/verify-phone"
                element={
                  <PendingDeletionGate>
                    <VerifyPhonePage />
                  </PendingDeletionGate>
                }
              />
              <Route path="/account-deletion" element={<PendingDeletionPage />} />
            </Route>
          </Route>
          {/* Public: a signed-out visitor reads the legal documents too. */}
          <Route path="legal" element={<LegalLayout />}>
            <Route index element={<LegalIndexPage />} />
            <Route path=":doc" element={<LegalDocumentPage />} />
            <Route path=":doc/history" element={<LegalHistoryPage />} />
            <Route path=":doc/history/:id" element={<LegalVersionPage />} />
          </Route>
          {/* Public: a passport's QR code opens it for anyone. */}
          <Route path="/p/:code" element={<PassportPage />} />
          <Route
            element={
              <VisitorFrame>
                <RequireAuth>
                  <PasswordSetupGate>
                    <PendingDeletionGate>
                      <PhoneGate>
                        <Layout />
                        <OnboardingFlowWhenOn />
                      </PhoneGate>
                    </PendingDeletionGate>
                  </PasswordSetupGate>
                </RequireAuth>
              </VisitorFrame>
            }
          >
            <Route element={<ContainedOutlet />}>
              <Route index element={<HomePage />} />
              <Route element={<SectionFrame section="mySpace" />}>
                <Route element={<ContainedOutlet />}>
                  <Route path="workflows" element={<WorkflowsListPage />} />
                  <Route path="runs" element={<RunHistoryPage />} />
                  <Route
                    path="runs/schedules"
                    element={
                      <SchedulesFeatureGate>
                        <SchedulesPage />
                      </SchedulesFeatureGate>
                    }
                  />
                  <Route path="runs/batches" element={<BatchesPage />} />
                  <Route path="assets" element={<AssetsPage />} />
                  <Route path="entities" element={<EntitiesPage />} />
                  <Route
                    path="trash"
                    element={
                      <TrashFeatureGate>
                        <TrashPage />
                      </TrashFeatureGate>
                    }
                  />
                </Route>
              </Route>
              <Route element={<SectionFrame section="settings" />}>
                <Route element={<ContainedOutlet />}>
                  <Route path="profile" element={<ProfilePage />} />
                  <Route path="billing/plans" element={<PlansPage />} />
                  <Route path="billing/topup" element={<TopupEntryPage />} />
                  <Route path="billing/topups" element={<TopupEntryPage />} />
                  <Route path="billing/profiles" element={<BillingProfilesPage />} />
                  <Route path="billing/transactions" element={<PaymentHistoryPage />} />
                  <Route path="billing/credits" element={<CreditLedgerPage />} />
                  <Route path="wording-memory" element={<WordingMemoryPage />} />
                  <Route path="integrations" element={<IntegrationsPage />} />
                </Route>
              </Route>
              <Route path="billing/plans/upgrade/:planId" element={<UpgradePlanPage />} />
              <Route path="billing/renew" element={<RenewPlanPage />} />
              <Route path="billing/topups/:orderId" element={<TopupPaymentPage />} />
              <Route
                path="billing/transactions/:transactionId"
                element={<TransactionDetailPage />}
              />
              <Route
                path="billing/transactions/:transactionId/terms"
                element={<AcceptedTermsPage />}
              />
              <Route path="pricing" element={<Navigate to="/billing/plans" replace />} />
              <Route path="builder/dashboard" element={<BuilderDashboardPage />} />
              <Route path="check-cv" element={<CvCheckPage />} />
              <Route path="check-cv/run" element={<CvCheckRunPage />} />
              <Route path="explore" element={<ExplorePage />} />
              <Route
                path="films"
                element={
                  <FilmFeatureGate>
                    <FilmStartPage />
                  </FilmFeatureGate>
                }
              />
              <Route
                path="films/samples/:id"
                element={
                  <FilmFeatureGate>
                    <FilmSamplePage />
                  </FilmFeatureGate>
                }
              />
              <Route
                path="films/:id"
                element={
                  <FilmFeatureGate>
                    <FilmPage />
                  </FilmFeatureGate>
                }
              />
              <Route path="workflows/:id" element={<WorkflowDetailPage />} />
              <Route path="workflows/:id/edit" element={<WorkflowBuilderPage />} />
              <Route path="workflows/:workflowId/runs/:runId" element={<RunProgressPage />} />
              <Route path="runs/batches/:batchId" element={<BatchDetailPage />} />
              <Route path="runs/:runId" element={<RunProgressPage />} />
              <Route path="assets/:assetId" element={<AssetDetailPage />} />
              <Route path="entities/new" element={<EntityFormPage key="create" mode="create" />} />
              <Route path="entities/:entityId" element={<EntityDetailPage />} />
              <Route
                path="entities/:entityId/edit"
                element={<EntityFormPage key="edit" mode="edit" />}
              />
              <Route path="chat" element={chatPage} />
              <Route path="chat/history" element={historyPage} />
              <Route path="chat/memory" element={memoryPage} />
              <Route path="chat/profile" element={memberProfilePage} />
              <Route path="chat/:conversationId" element={chatPage} />
              <Route path="drive" element={<DriveRedirect />} />
              <Route
                path="community"
                element={
                  <CommunityFeatureGate>
                    <FeedPage />
                  </CommunityFeatureGate>
                }
              />
              <Route
                path="community/posts/:postId"
                element={
                  <CommunityFeatureGate>
                    <PostPage />
                  </CommunityFeatureGate>
                }
              />
              <Route
                path="u/:username"
                element={
                  <CommunityFeatureGate>
                    <MemberPage />
                  </CommunityFeatureGate>
                }
              />
              <Route path="docs" element={<DocsPage />} />
              <Route path="docs/api" element={<DocsPage initialTab="api" />} />
              <Route path="docs/guides" element={<DocsPage initialTab="guides" />} />
            </Route>
            <Route path="notifications" element={<NotificationPreferencesLayout />}>
              <Route element={<ContainedOutlet />}>
                <Route index element={<NotificationsPage />} />
                <Route element={<SectionFrame section="settings" />}>
                  <Route element={<ContainedOutlet />}>
                    <Route path="preferences" element={<NotificationPreferencesPage />} />
                  </Route>
                </Route>
              </Route>
            </Route>
          </Route>
          <Route path="*" element={<Navigate to="/" replace />} />
        </Routes>
        <SupportWidgetOutsidePassport />
      </BrowserRouter>
    </QueryClientProvider>
  );
}
