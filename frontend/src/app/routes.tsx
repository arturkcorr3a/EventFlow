import type { RouteObject } from 'react-router'
import { CatalogoPage } from '../pages/catalogo/CatalogoPage'
import { EventoPage } from '../pages/catalogo/EventoPage'
import { OrganizadoresPage } from '../pages/admin/OrganizadoresPage'
import { UsuariosPage } from '../pages/admin/UsuariosPage'
import { AuthCallbackPage } from '../pages/AuthCallbackPage'
import { CredenciamentoPage } from '../pages/CredenciamentoPage'
import { LoginPage } from '../pages/LoginPage'
import {
  AdminPage,
  IngressosPage,
  NotFoundPage,
} from '../pages/pages'
import { OperadorDashboardPage } from '../pages/operador/OperadorDashboardPage'
import { EventoFormPage } from '../pages/organizador/EventoFormPage'
import { EventosPage } from '../pages/organizador/EventosPage'
import { LotesPage } from '../pages/organizador/LotesPage'
import { MapaPage } from '../pages/organizador/MapaPage'
import { OrganizadorDashboardPage } from '../pages/organizador/OrganizadorDashboardPage'
import { PerfilPage } from '../pages/PerfilPage'
import { ReservaPage } from '../pages/ReservaPage'
import { AuditoriaPage } from '../pages/admin/AuditoriaPage'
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
      { path: '/reservas/:reservaId', element: <ReservaPage /> },
      { path: '/credenciamento', element: <CredenciamentoPage /> },
      { path: '/meus-ingressos', element: <IngressosPage /> },
      { path: '/organizador', element: <OrganizadorDashboardPage /> },
      { path: '/organizador/eventos', element: <EventosPage /> },
      { path: '/organizador/eventos/novo', element: <EventoFormPage /> },
      { path: '/organizador/eventos/:eventoId', element: <EventoFormPage /> },
      { path: '/organizador/eventos/:eventoId/mapa', element: <MapaPage /> },
      { path: '/organizador/eventos/:eventoId/lotes', element: <LotesPage /> },
      { path: '/operador', element: <OperadorDashboardPage perfil="operador" /> },
      { path: '/admin/organizadores', element: <OrganizadoresPage /> },
      { path: '/admin/usuarios', element: <UsuariosPage /> },
      { path: '/admin', element: <AdminPage /> },
      { path: '/admin/auditoria', element: <AuditoriaPage /> },
      { path: '/admin/operacional', element: <OperadorDashboardPage perfil="admin" /> },
      { path: '*', element: <NotFoundPage /> },
    ],
  },
]
