import { useEffect, useState } from 'react'
import { Link } from 'react-router'
import { useAuth } from '../auth/context'

/** Response of GET /api/iam/me. */
export interface Perfil {
  id: string
  nome: string
  email: string
  estado: string
  papeis: string[]
  criadoEm: string
}

const PAPEL_LABELS: Record<string, string> = {
  CLIENTE: 'Cliente',
  ORGANIZADOR: 'Organizador',
  OPERADOR: 'Operador',
  ADMIN: 'Administrador',
}

/** Result of loading the profile for a given access token. */
type Loaded = { accessToken: string; perfil: Perfil } | { accessToken: string; failed: true }

/** Profile of the authenticated user, as kept by the IAM. */
export function PerfilPage() {
  const { user, login, authRequest } = useAuth()
  const accessToken = user?.accessToken
  const [loaded, setLoaded] = useState<Loaded | null>(null)

  useEffect(() => {
    if (accessToken === undefined) {
      return
    }
    let active = true
    authRequest<Perfil>('/api/iam/me').then(
      (perfil) => active && setLoaded({ accessToken, perfil }),
      () => active && setLoaded({ accessToken, failed: true }),
    )
    return () => {
      active = false
    }
  }, [accessToken, authRequest])

  if (user === null) {
    return (
      <section>
        <h1>Meu perfil</h1>
        <p>Entre na sua conta para ver o seu perfil.</p>
        <button type="button" onClick={() => void login('/perfil')}>
          Entrar
        </button>
      </section>
    )
  }

  // A result loaded for another token (or none yet) is still loading for this one.
  const current = loaded?.accessToken === accessToken ? loaded : null
  return (
    <section>
      <h1>Meu perfil</h1>
      {current === null && <p className="notice">Carregando…</p>}
      {current !== null && 'failed' in current && (
        <p role="alert" className="error">
          Não foi possível carregar o perfil.
        </p>
      )}
      {current !== null && 'perfil' in current && <PerfilDetails perfil={current.perfil} />}
      <p>
        <Link to="/credenciamento">Credenciamento de organizador</Link>
      </p>
    </section>
  )
}

function PerfilDetails({ perfil }: { perfil: Perfil }) {
  return (
    <dl className="details">
      <dt>Nome</dt>
      <dd>{perfil.nome}</dd>
      <dt>E-mail</dt>
      <dd>{perfil.email}</dd>
      <dt>Papéis</dt>
      <dd>{perfil.papeis.map((papel) => PAPEL_LABELS[papel] ?? papel).join(', ')}</dd>
      <dt>Conta criada em</dt>
      <dd>{new Date(perfil.criadoEm).toLocaleDateString('pt-BR')}</dd>
    </dl>
  )
}
