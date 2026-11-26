import { NavLink, Outlet } from 'react-router'

const LINKS = [
  { to: '/', label: 'Catálogo' },
  { to: '/meus-ingressos', label: 'Meus ingressos' },
  { to: '/organizador', label: 'Organizador' },
  { to: '/operador', label: 'Operador' },
  { to: '/admin', label: 'Administração' },
  { to: '/login', label: 'Entrar' },
]

/** Shared layout: header with the brand and navigation, and the current page as content. */
export function Layout() {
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
        </nav>
      </header>
      <main className="content">
        <Outlet />
      </main>
    </>
  )
}
