import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { ApiError } from '../../api/client'
import {
  FILTRO_VAZIO,
  TIPO_LABELS,
  auditoriaPath,
  periodoInvalido,
  resumoDetalhes,
} from '../../api/auditoria'
import type { FiltroAuditoria, PaginaAuditoria, TipoAuditoria } from '../../api/auditoria'
import { useAuth } from '../../auth/context'
import { LoginRequired } from '../organizador/LoginRequired'

type Failure = 'forbidden' | 'invalid' | 'error'

/** Result of one search, kept with what it was asked for so a stale answer is never shown. */
type Result =
  | { token: string; path: string; ok: PaginaAuditoria }
  | { token: string; path: string; failure: Failure }

const FAILURE_MESSAGES: Record<Failure, string> = {
  forbidden: 'Acesso restrito a administradores.',
  invalid: 'Filtros inválidos. Confira o tipo e as datas.',
  error: 'Não foi possível carregar a auditoria.',
}

const TIPOS = Object.keys(TIPO_LABELS) as TipoAuditoria[]

/** Credential audit trail for the Admin: filters by user, type and period, and a paged table. */
export function AuditoriaPage() {
  const { user, authRequest } = useAuth()
  const token = user?.accessToken
  const [draft, setDraft] = useState<FiltroAuditoria>(FILTRO_VAZIO)
  const [filtro, setFiltro] = useState<FiltroAuditoria>(FILTRO_VAZIO)
  const [page, setPage] = useState(0)
  const [result, setResult] = useState<Result | null>(null)
  const path = auditoriaPath(filtro, page)

  useEffect(() => {
    if (token === undefined) {
      return
    }
    let active = true
    authRequest<PaginaAuditoria>(path).then(
      (ok) => active && setResult({ token, path, ok }),
      (error) => active && setResult({ token, path, failure: failureOf(error) }),
    )
    return () => {
      active = false
    }
  }, [token, path, authRequest])

  if (user === undefined) {
    return (
      <section>
        <h1>Auditoria de credenciais</h1>
        <p className="notice">Carregando…</p>
      </section>
    )
  }
  if (user === null) {
    return <LoginRequired title="Auditoria de credenciais" returnTo="/admin/auditoria" />
  }

  const invalidPeriod = periodoInvalido(draft)
  const submit = (event: FormEvent) => {
    event.preventDefault()
    if (!invalidPeriod) {
      setFiltro(draft)
      setPage(0)
    }
  }
  const current = result !== null && result.token === token && result.path === path ? result : null

  return (
    <section>
      <h1>Auditoria de credenciais</h1>
      <form className="filters" aria-label="Filtros" onSubmit={submit}>
        <label>
          Usuário
          <input
            type="search"
            placeholder="E-mail ou identificador"
            value={draft.usuario}
            onChange={(event) => setDraft({ ...draft, usuario: event.target.value })}
          />
        </label>
        <label>
          Tipo
          <select
            value={draft.tipo}
            onChange={(event) =>
              setDraft({ ...draft, tipo: event.target.value as FiltroAuditoria['tipo'] })
            }
          >
            <option value="">Todos</option>
            {TIPOS.map((tipo) => (
              <option key={tipo} value={tipo}>
                {TIPO_LABELS[tipo]}
              </option>
            ))}
          </select>
        </label>
        <label>
          De
          <input
            type="date"
            value={draft.de}
            onChange={(event) => setDraft({ ...draft, de: event.target.value })}
          />
        </label>
        <label>
          Até
          <input
            type="date"
            value={draft.ate}
            onChange={(event) => setDraft({ ...draft, ate: event.target.value })}
          />
        </label>
        <div className="actions">
          <button type="submit" disabled={invalidPeriod}>
            Filtrar
          </button>
          <button
            type="button"
            className="secondary"
            onClick={() => {
              setDraft(FILTRO_VAZIO)
              setFiltro(FILTRO_VAZIO)
              setPage(0)
            }}
          >
            Limpar
          </button>
        </div>
      </form>
      {invalidPeriod && (
        <p role="alert" className="error">
          A data final deve ser igual ou posterior à inicial.
        </p>
      )}
      {current === null && <p className="notice">Carregando…</p>}
      {current !== null && 'failure' in current && (
        <p role="alert" className="error">
          {FAILURE_MESSAGES[current.failure]}
        </p>
      )}
      {current !== null && 'ok' in current && <Registros pagina={current.ok} onPage={setPage} />}
    </section>
  )
}

function Registros({
  pagina,
  onPage,
}: {
  pagina: PaginaAuditoria
  onPage: (page: number) => void
}) {
  if (pagina.itens.length === 0) {
    return <p>Nenhum registro encontrado.</p>
  }
  return (
    <>
      <p className="notice">
        {pagina.total === 1 ? '1 registro' : `${pagina.total} registros`}
      </p>
      <div className="table-wrapper">
        <table className="records">
          <thead>
            <tr>
              <th scope="col">Data e hora</th>
              <th scope="col">Tipo</th>
              <th scope="col">Usuário</th>
              <th scope="col">IP</th>
              <th scope="col">Detalhes</th>
            </tr>
          </thead>
          <tbody>
            {pagina.itens.map((registro) => (
              <tr key={registro.id}>
                <td>{new Date(registro.ocorridoEm).toLocaleString('pt-BR')}</td>
                <td>{TIPO_LABELS[registro.tipo] ?? registro.tipo}</td>
                <td>{registro.email ?? registro.keycloakId ?? '—'}</td>
                <td>{registro.ip ?? '—'}</td>
                <td>{resumoDetalhes(registro) || '—'}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {pagina.totalPages > 1 && (
        <nav aria-label="Paginação">
          <button
            type="button"
            disabled={pagina.page === 0}
            onClick={() => onPage(pagina.page - 1)}
          >
            Anterior
          </button>
          <span>
            {' '}
            Página {pagina.page + 1} de {pagina.totalPages}{' '}
          </span>
          <button
            type="button"
            disabled={pagina.page + 1 >= pagina.totalPages}
            onClick={() => onPage(pagina.page + 1)}
          >
            Próxima
          </button>
        </nav>
      )}
    </>
  )
}

function failureOf(error: unknown): Failure {
  if (error instanceof ApiError && error.status === 403) {
    return 'forbidden'
  }
  if (error instanceof ApiError && error.status === 400) {
    return 'invalid'
  }
  return 'error'
}
