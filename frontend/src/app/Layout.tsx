import { useEffect } from 'react'
import { NavLink, Outlet, useLocation } from 'react-router'
import { telemetria } from '../api/telemetria'
import { useAuth } from '../auth/context'
import { RoleGuard } from '../auth/RoleGuard'
import { canAccess } from '../auth/roles'
import type { LoginPageState } from '../pages/LoginPage'

/** Links of the header; those under a role prefix only show to whom has the role (US-14). */
const LINKS = [
  { to: '/', label: 'Catálogo' },
  { to: '/meus-ingressos', label: 'Meus ingressos' },
  { to: '/organizador', label: 'Organizador' },
  { to: '/operador', label: 'Operador' },
  { to: '/admin', label: 'Administração' },
  { to: '/organizador/eventos', label: 'Meus eventos' },
]

/**
 * Shared layout: header with the brand and the navigation the user may use, and the current page as
 * content, behind the role guard of its path.
 */
export function Layout() {
  const { user, logout } = useAuth()
  const { pathname } = useLocation()

  useEffect(() => {
    telemetria.setAccessTokenProvider(() => user?.accessToken ?? null)
  }, [user])

  return (
    <>
      <header className="header">
        <NavLink to="/" className="brand">
          EventFlow
        </NavLink>
        <nav aria-label="Navegação principal">
          {LINKS.filter(({ to }) => canAccess(user, to)).map(({ to, label }) => (
            <NavLink key={to} to={to} end={to === '/'}>
              {label}
            </NavLink>
          ))}
          {user ? (
            <>
              <NavLink to="/perfil">{user.name}</NavLink>
              <button type="button" className="link-button" onClick={() => void logout()}>
                Sair
              </button>
            </>
          ) : (
            <NavLink to="/login" state={{ returnTo: pathname } satisfies LoginPageState}>
              Entrar
            </NavLink>
          )}
        </nav>
      </header>
      <main className="content">
        <RoleGuard>
          <Outlet />
        </RoleGuard>
      </main>
    </>
  )
}
