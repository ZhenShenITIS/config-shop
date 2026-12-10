import '@mantine/core/styles.css';
import '@mantine/notifications/styles.css';
import '@fontsource-variable/golos-text';
import '@fontsource/lato/latin-400.css';
import '@fontsource/lato/latin-700.css';
import './styles.css';

import {
  Alert, Button, Loader, MantineProvider, Modal, SegmentedControl, createTheme,
} from '@mantine/core';
import { Notifications } from '@mantine/notifications';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { lazy, StrictMode, Suspense } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter, Link, Navigate, Outlet, Route, Routes, useLocation } from 'react-router';
import { restoreSession, useSession } from './api/http';
import { AuthPage, ConfirmPage, MailPage, ResetPage } from './auth';
import { DashboardPage, TelegramPage } from './dashboard';
import { HistoryPage } from './history';
import { Home, Layout } from './site';

const theme = createTheme({
  colors: {
    sky: [
      '#f2faff', '#e4f4fd', '#c4e8f8', '#9cd9f5', '#71c9ef',
      '#47b4e7', '#249edc', '#1688c3', '#0b74aa', '#11567f',
    ],
  },
  primaryColor: 'sky',
  primaryShade: 8,
  black: '#101314',
  fontFamily: 'var(--crump-body)',
  headings: { fontFamily: 'var(--crump-display)', fontWeight: '800' },
  defaultRadius: 'md',
  components: {
    Button: Button.extend({
      defaultProps: { radius: 'xl' },
      classNames: { root: 'crump-button' },
    }),
    Modal: Modal.extend({
      defaultProps: { radius: 'lg', padding: 'xl' },
      classNames: { title: 'dialog-title' },
    }),
    SegmentedControl: SegmentedControl.extend({
      defaultProps: { color: 'sky.8', radius: 'xl', withItemsBorders: false },
      classNames: { root: 'subscription-tabs' },
    }),
  },
});

const queryClient = new QueryClient({
  defaultOptions: { queries: { retry: false, staleTime: 15_000 } },
});

const AdminPage = lazy(() => import('./admin').then(module => ({ default: module.AdminPage })));
const CustomerSupportPage = lazy(() => import('./support-chat').then(module => ({ default: module.CustomerSupportPage })));

function RequireSession() {
  const session = useSession();
  const { pathname, search } = useLocation();
  if (session === 'loading') return <div className="site-inner page-section"><Loader aria-label="Проверяем сеанс" /></div>;
  if (session === 'unavailable') {
    return <div className="site-inner page-section">
      <Alert color="red" title="Не удалось проверить сеанс">
        <Button variant="subtle" onClick={() => void restoreSession().catch(() => undefined)}>Повторить</Button>
      </Alert>
    </div>;
  }
  if (session === 'anonymous') {
    const login = new URLSearchParams();
    if (pathname === '/link-telegram.html' || pathname === '/dashboard/history') login.set('next', pathname);
    const view = new URLSearchParams(search).get('view');
    if (pathname === '/dashboard' && (view === 'admin' || view === 'support')) {
      login.set('next', '/dashboard?view=' + view);
    }
    const topUp = new URLSearchParams(search).get('topUp');
    if (pathname === '/dashboard' && topUp) login.set('topUp', topUp);
    return <Navigate to={{ pathname: '/login', search: login.toString() }} replace />;
  }
  return <Outlet />;
}

function DashboardRoute() {
  const { search } = useLocation();
  const view = new URLSearchParams(search).get('view');
  if (view !== 'admin' && view !== 'support') return <DashboardPage />;
  return <Suspense fallback={<div className="site-inner page-section"><Loader aria-label="Загружаем страницу" /></div>}>
    {view === 'admin' ? <AdminPage /> : <CustomerSupportPage />}
  </Suspense>;
}

function NotFound() {
  return <section className="site-inner page-section">
    <h1 className="page-title">Страница <span>не найдена</span></h1>
    <Button component={Link} to="/" variant="outline" mt="lg">На главную</Button>
  </section>;
}

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <MantineProvider theme={theme}>
      <Notifications position="bottom-right" />
      <QueryClientProvider client={queryClient}>
        <BrowserRouter>
          <Routes>
            <Route element={<Layout />}>
              <Route index element={<Home />} />
              <Route path="login" element={<AuthPage key="login" mode="login" />} />
              <Route path="register" element={<AuthPage key="register" mode="register" />} />
              <Route path="confirm-email" element={<ConfirmPage />} />
              <Route path="resend-confirmation" element={<MailPage key="confirm" mode="confirm" />} />
              <Route path="forgot-password" element={<MailPage key="password" mode="password" />} />
              <Route path="reset-password" element={<ResetPage />} />
              <Route element={<RequireSession />}>
                <Route path="dashboard" element={<DashboardRoute />} />
                <Route path="dashboard/history" element={<HistoryPage />} />
                <Route path="link-telegram.html" element={<TelegramPage />} />
              </Route>
              <Route path="admin" element={<Navigate to="/dashboard?view=admin" replace />} />
              <Route path="*" element={<NotFound />} />
            </Route>
          </Routes>
        </BrowserRouter>
      </QueryClientProvider>
    </MantineProvider>
  </StrictMode>,
);
