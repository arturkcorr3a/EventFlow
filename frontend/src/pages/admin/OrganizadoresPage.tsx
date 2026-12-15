import { useCallback, useEffect, useState } from 'react'
import {
  ESTADO_LABELS,
  erroOrganizador,
  formatarCnpj,
  organizadoresApi,
} from '../../api/organizadores'
import type { EstadoOrganizador, PaginaSolicitacoes, Solicitacao } from '../../api/organizadores'
import { useAuth } from '../../auth/context'
import { LoginRequired } from '../organizador/LoginRequired'

const TITLE = 'Organizadores'
const PAGE_SIZE = 20
const ACCESS_DENIED = 'Acesso negado: esta página é exclusiva de administradores.'

/** Filter options; null lists every state. */
const FILTROS: { value: EstadoOrganizador | null; label: string }[] = [
  { value: 'PENDENTE', label: 'Pendentes' },
  { value: 'APROVADO', label: 'Aprovadas' },
  { value: 'SUSPENSO', label: 'Suspensas' },
  { value: null, label: 'Todas' },
]

type Loaded = { ok: PaginaSolicitacoes } | { failure: 'forbidden' | 'error' }
type Acao = 'aprovar' | 'suspender'

/**
 * The Admin reviews the accreditation requests (US-15): filter by state, approve and suspend.
 * Access is decided by the API (403), not by the roles the SPA reads.
 */
export function OrganizadoresPage() {
  const { user, authRequest } = useAuth()
  const signedIn = user !== null && user !== undefined
  const [estado, setEstado] = useState<EstadoOrganizador | null>('PENDENTE')
  const [page, setPage] = useState(0)
  const [loaded, setLoaded] = useState<Loaded | null>(null)
  const [busy, setBusy] = useState<string | null>(null)
  const [actionError, setActionError] = useState<string | null>(null)

  const load = useCallback(
    () =>
      organizadoresApi.listar(authRequest, estado, page, PAGE_SIZE).then(
        (ok): Loaded => ({ ok }),
        (error): Loaded => ({
          failure: erroOrganizador(error).status === 403 ? 'forbidden' : 'error',
        }),
      ),
    [authRequest, estado, page],
  )

  useEffect(() => {
    if (!signedIn) {
      return
    }
    let active = true
    void load().then((result) => active && setLoaded(result))
    return () => {
      active = false
    }
  }, [signedIn, load])

  if (user === undefined) {
    return (
      <section>
        <h1>{TITLE}</h1>
        <p className="notice">Carregando…</p>
      </section>
    )
  }
  if (user === null) {
    return <LoginRequired title={TITLE} returnTo="/admin/organizadores" />
  }

  async function decide(solicitacao: Solicitacao, acao: Acao) {
    setBusy(solicitacao.id)
    setActionError(null)
    try {
      await organizadoresApi[acao](authRequest, solicitacao.id)
    } catch (error) {
      setActionError(mensagemDeErro(erroOrganizador(error), acao, solicitacao))
    } finally {
      setBusy(null)
    }
    setLoaded(await load())
  }

  function filter(value: EstadoOrganizador | null) {
    setEstado(value)
    setPage(0)
    setLoaded(null)
    setActionError(null)
  }

  if (loaded !== null && 'failure' in loaded && loaded.failure === 'forbidden') {
    return (
      <section>
        <h1>{TITLE}</h1>
        <p role="alert" className="error">
          {ACCESS_DENIED}
        </p>
      </section>
    )
  }
  return (
    <section>
      <h1>{TITLE}</h1>
      <p>
        <label>
          Situação{' '}
          <select
            value={estado ?? ''}
            onChange={(event) => filter((event.target.value || null) as EstadoOrganizador | null)}
          >
            {FILTROS.map((filtro) => (
              <option key={filtro.label} value={filtro.value ?? ''}>
                {filtro.label}
              </option>
            ))}
          </select>
        </label>
      </p>
      {actionError !== null && (
        <p role="alert" className="error">
          {actionError}
        </p>
      )}
      {loaded === null && <p className="notice">Carregando…</p>}
      {loaded !== null && 'failure' in loaded && (
        <p role="alert" className="error">
          Não foi possível carregar as solicitações.
        </p>
      )}
      {loaded !== null && 'ok' in loaded && (
        <Listing
          pagina={loaded.ok}
          busy={busy}
          onDecide={(solicitacao, acao) => void decide(solicitacao, acao)}
          onPage={(next) => {
            setPage(next)
            setLoaded(null)
          }}
        />
      )}
    </section>
  )
}

function mensagemDeErro(
  info: ReturnType<typeof erroOrganizador>,
  acao: Acao,
  solicitacao: Solicitacao,
): string {
  if (info.status === 403) {
    return ACCESS_DENIED
  }
  if (info.codigo === 'TRANSICAO_INVALIDA') {
    return `A solicitação de ${solicitacao.razaoSocial} já foi decidida por outra pessoa. A lista foi atualizada.`
  }
  if (info.codigo === 'PROVEDOR_INDISPONIVEL') {
    return 'O provedor de identidade está indisponível. Nada foi alterado; tente novamente em instantes.'
  }
  return `Não foi possível ${acao === 'aprovar' ? 'aprovar' : 'suspender'} a solicitação de ${solicitacao.razaoSocial}.`
}

function Listing({
  pagina,
  busy,
  onDecide,
  onPage,
}: {
  pagina: PaginaSolicitacoes
  busy: string | null
  onDecide: (solicitacao: Solicitacao, acao: Acao) => void
  onPage: (page: number) => void
}) {
  if (pagina.itens.length === 0) {
    return <p>Nenhuma solicitação nesta situação.</p>
  }
  return (
    <>
      <table>
        <thead>
          <tr>
            <th>Razão social</th>
            <th>CNPJ</th>
            <th>Responsável</th>
            <th>Solicitada em</th>
            <th>Situação</th>
            <th>Ações</th>
          </tr>
        </thead>
        <tbody>
          {pagina.itens.map((solicitacao) => (
            <tr key={solicitacao.id}>
              <td>{solicitacao.razaoSocial}</td>
              <td>{formatarCnpj(solicitacao.cnpj)}</td>
              <td>
                {solicitacao.responsavel.nome}
                <br />
                {solicitacao.responsavel.email} · {solicitacao.contato}
              </td>
              <td>{new Date(solicitacao.solicitadoEm).toLocaleDateString('pt-BR')}</td>
              <td>{ESTADO_LABELS[solicitacao.estado]}</td>
              <td>
                <div className="actions">
                  {solicitacao.estado !== 'APROVADO' && (
                    <button
                      type="button"
                      disabled={busy !== null}
                      aria-label={`Aprovar ${solicitacao.razaoSocial}`}
                      onClick={() => onDecide(solicitacao, 'aprovar')}
                    >
                      Aprovar
                    </button>
                  )}
                  {solicitacao.estado !== 'SUSPENSO' && (
                    <button
                      type="button"
                      className="secondary"
                      disabled={busy !== null}
                      aria-label={`Suspender ${solicitacao.razaoSocial}`}
                      onClick={() => onDecide(solicitacao, 'suspender')}
                    >
                      Suspender
                    </button>
                  )}
                </div>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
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
