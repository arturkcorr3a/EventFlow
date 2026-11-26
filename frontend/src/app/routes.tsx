import type { RouteObject } from 'react-router'
import {
  AdminPage,
  CatalogoPage,
  EventoPage,
  IngressosPage,
  LoginPage,
  NotFoundPage,
  OperadorDashboardPage,
  OrganizadorDashboardPage,
} from '../pages/pages'
import { Layout } from './Layout'

/** SPA routes, all inside the shared layout. Used by the browser router and by the tests. */
export const routes: RouteObject[] = [
  {
    element: <Layout />,
    children: [
      { path: '/', element: <CatalogoPage /> },
      { path: '/eventos/:eventoId', element: <EventoPage /> },
      { path: '/login', element: <LoginPage /> },
      { path: '/meus-ingressos', element: <IngressosPage /> },
      { path: '/organizador', element: <OrganizadorDashboardPage /> },
      { path: '/operador', element: <OperadorDashboardPage /> },
      { path: '/admin', element: <AdminPage /> },
      { path: '*', element: <NotFoundPage /> },
    ],
  },
]
