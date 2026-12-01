import { NavLink, Outlet, useLocation } from 'react-router'
import { useAuth } from '../auth/context'
import type { LoginPageState } from '../pages/LoginPage'

const LINKS = [
  { to: '/', label: 'Catálogo' },
  { to: '/meus-ingressos', label: 'Meus ingressos' },
  { to: '/organizador', label: 'Organizador' },
  { to: '/operador', label: 'Operador' },
  { to: '/admin', label: 'Administração' },
]

/** Shared layout: header with the brand and navigation, and the current page as content. */
export function Layout() {
  const { user, logout } = useAuth()
  const { pathname } = useLocation()

  return (
    <>
      <header className="header">
        <NavLink to="/" className="brand">
          EventFlow
        </NavLink>
        <nav aria-label="Navegação principal">
          {LINKS.map(({ to, label }) => (
            <NavLink key={to} to={to} end={to === '/'}>
              {label}
            </NavLink>
          ))}
          {user && <NavLink to="/organizador/eventos">Meus eventos</NavLink>}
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
        <Outlet />
      </main>
    </>
  )
}
