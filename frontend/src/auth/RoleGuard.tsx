import type { ReactNode } from 'react'
import { Link, useLocation } from 'react-router'
import { useAuth } from './context'
import { canAccess, requiredRole } from './roles'

/**
 * Shows the page only to whom has the role its path requires (US-14): without a session, an
 * invitation to log in; without the role, "Acesso negado". Either way the page is not rendered, so
 * it does not call the API. The API checks the role anyway; this only hides what is of no use.
 */
export function RoleGuard({ children }: { children: ReactNode }) {
  const { user, login } = useAuth()
  const { pathname, search } = useLocation()

  if (requiredRole(pathname) === null || canAccess(user, pathname)) {
    return children
  }
  if (user === undefined) {
    return <p className="notice">Carregando…</p>
  }
  if (user === null) {
    return (
      <section>
        <h1>Acesso restrito</h1>
        <p>Entre na sua conta para continuar.</p>
        <button type="button" onClick={() => void login(pathname + search)}>
          Entrar
        </button>
      </section>
    )
  }
  return (
    <section>
      <h1>Acesso negado</h1>
      <p>Sua conta não tem permissão para acessar esta página.</p>
      <p>
        <Link to="/">Voltar ao catálogo</Link>
      </p>
    </section>
  )
}
