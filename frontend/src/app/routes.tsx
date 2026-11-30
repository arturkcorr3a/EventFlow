import type { RouteObject } from 'react-router'
import { AuthCallbackPage } from '../pages/AuthCallbackPage'
import { LoginPage } from '../pages/LoginPage'
import {
  AdminPage,
  CatalogoPage,
  EventoPage,
  IngressosPage,
  NotFoundPage,
  OperadorDashboardPage,
  OrganizadorDashboardPage,
} from '../pages/pages'
import { PerfilPage } from '../pages/PerfilPage'
import { Layout } from './Layout'

/** SPA routes, all inside the shared layout. Used by the browser router and by the tests. */
export const routes: RouteObject[] = [
  {
    element: <Layout />,
    children: [
      { path: '/', element: <CatalogoPage /> },
      { path: '/eventos/:eventoId', element: <EventoPage /> },
      { path: '/login', element: <LoginPage /> },
      { path: '/auth/callback', element: <AuthCallbackPage /> },
      { path: '/perfil', element: <PerfilPage /> },
      { path: '/meus-ingressos', element: <IngressosPage /> },
      { path: '/organizador', element: <OrganizadorDashboardPage /> },
      { path: '/operador', element: <OperadorDashboardPage /> },
      { path: '/admin', element: <AdminPage /> },
      { path: '*', element: <NotFoundPage /> },
    ],
  },
]
