import { useCallback, useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { ESTADO_CONTA_LABELS, PAPEL_LABELS, erroUsuarios, usuariosApi } from '../../api/usuarios'
import type { Conta, PaginaContas, PapelGerenciavel } from '../../api/usuarios'
import { useAuth } from '../../auth/context'
import { LoginRequired } from '../organizador/LoginRequired'

const TITLE = 'Usuários'
const PAGE_SIZE = 20
const ACCESS_DENIED = 'Acesso negado: esta página é exclusiva de administradores.'

type Loaded = { ok: PaginaContas } | { failure: 'forbidden' | 'error' }

/** What the Admin does to an account. */
type Acao =
  | { tipo: 'atribuir' | 'remover'; papel: PapelGerenciavel }
  | { tipo: 'bloquear' | 'desbloquear' }

/**
 * The Admin searches the accounts, gives and takes the Operador and Admin roles, and blocks or
 * unblocks accounts (US-16). Access is decided by the API (403), not by the roles the SPA reads.
 */
export function UsuariosPage() {
  const { user, authRequest } = useAuth()
  const signedIn = user !== null && user !== undefined
  const [draft, setDraft] = useState('')
  const [busca, setBusca] = useState('')
  const [page, setPage] = useState(0)
  /** Counts the searches, so that searching the same text again reloads the list. */
  const [searches, setSearches] = useState(0)
  const [loaded, setLoaded] = useState<Loaded | null>(null)
  const [busy, setBusy] = useState(false)
  const [actionError, setActionError] = useState<string | null>(null)

  const load = useCallback(
    () =>
      usuariosApi.buscar(authRequest, busca, page, PAGE_SIZE).then(
        (ok): Loaded => ({ ok }),
        (error): Loaded => ({
          failure: erroUsuarios(error).status === 403 ? 'forbidden' : 'error',
        }),
      ),
    [authRequest, busca, page],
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
  }, [signedIn, load, searches])

  if (user === undefined) {
    return (
      <section>
        <h1>{TITLE}</h1>
        <p className="notice">Carregando…</p>
      </section>
    )
  }
  if (user === null) {
    return <LoginRequired title={TITLE} returnTo="/admin/usuarios" />
  }

  function search(event: FormEvent) {
    event.preventDefault()
    setBusca(draft)
    setPage(0)
    setSearches((count) => count + 1)
    setLoaded(null)
    setActionError(null)
  }

  async function act(conta: Conta, acao: Acao) {
    setBusy(true)
    setActionError(null)
    try {
      switch (acao.tipo) {
        case 'atribuir':
          await usuariosApi.atribuirPapel(authRequest, conta.id, acao.papel)
          break
        case 'remover':
          await usuariosApi.removerPapel(authRequest, conta.id, acao.papel)
          break
        case 'bloquear':
          await usuariosApi.bloquear(authRequest, conta.id)
          break
        case 'desbloquear':
          await usuariosApi.desbloquear(authRequest, conta.id)
          break
      }
    } catch (error) {
      setActionError(mensagemDeErro(erroUsuarios(error), conta))
    } finally {
      setBusy(false)
    }
    setLoaded(await load())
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
      <form role="search" onSubmit={search}>
        <label>
          Buscar por nome ou e-mail{' '}
          <input
            type="search"
            value={draft}
            maxLength={100}
            onChange={(event) => setDraft(event.target.value)}
          />
        </label>{' '}
        <button type="submit">Buscar</button>
      </form>
      {actionError !== null && (
        <p role="alert" className="error">
          {actionError}
        </p>
      )}
      {loaded === null && <p className="notice">Carregando…</p>}
      {loaded !== null && 'failure' in loaded && (
        <p role="alert" className="error">
          Não foi possível carregar as contas.
        </p>
      )}
      {loaded !== null && 'ok' in loaded && (
        <Listing
          pagina={loaded.ok}
          busy={busy}
          onAct={(conta, acao) => void act(conta, acao)}
          onPage={(next) => {
            setPage(next)
            setLoaded(null)
          }}
        />
      )}
    </section>
  )
}

function nomeDe(conta: Conta): string {
  return conta.nome ?? conta.email ?? conta.id
}

function mensagemDeErro(info: ReturnType<typeof erroUsuarios>, conta: Conta): string {
  if (info.status === 403) {
    return ACCESS_DENIED
  }
  switch (info.codigo) {
    case 'PROPRIA_CONTA':
      return 'Você não pode remover o próprio papel de Admin nem bloquear a própria conta.'
    case 'PAPEL_NAO_GERENCIAVEL':
      return 'Só os papéis Operador e Admin são alterados nesta página.'
    case 'USUARIO_NAO_ENCONTRADO':
      return `A conta de ${nomeDe(conta)} não existe mais. A lista foi atualizada.`
    case 'PROVEDOR_INDISPONIVEL':
      return 'O provedor de identidade está indisponível. Nada foi alterado; tente novamente em instantes.'
    default:
      return `Não foi possível alterar a conta de ${nomeDe(conta)}.`
  }
}

/** The role buttons of an account: give the role it lacks, take the one it has. */
function roleActions(conta: Conta): { label: string; acao: Acao }[] {
  return (['OPERADOR', 'ADMIN'] as const).map((papel) =>
    conta.papeis.includes(papel)
      ? { label: `Remover ${PAPEL_LABELS[papel]}`, acao: { tipo: 'remover', papel } }
      : { label: `Tornar ${PAPEL_LABELS[papel]}`, acao: { tipo: 'atribuir', papel } },
  )
}

function Listing({
  pagina,
  busy,
  onAct,
  onPage,
}: {
  pagina: PaginaContas
  busy: boolean
  onAct: (conta: Conta, acao: Acao) => void
  onPage: (page: number) => void
}) {
  if (pagina.itens.length === 0) {
    return <p>Nenhuma conta encontrada.</p>
  }
  return (
    <>
      <table>
        <thead>
          <tr>
            <th>Nome</th>
            <th>E-mail</th>
            <th>Papéis</th>
            <th>Situação</th>
            <th>Ações</th>
          </tr>
        </thead>
        <tbody>
          {pagina.itens.map((conta) => {
            const nome = nomeDe(conta)
            const bloqueada = conta.estado === 'BLOQUEADO'
            const actions = [
              ...roleActions(conta),
              bloqueada
                ? { label: 'Desbloquear', acao: { tipo: 'desbloquear' } as Acao }
                : { label: 'Bloquear', acao: { tipo: 'bloquear' } as Acao },
            ]
            return (
              <tr key={conta.id}>
                <td>{conta.nome ?? '—'}</td>
                <td>{conta.email ?? '—'}</td>
                <td>{conta.papeis.map((papel) => PAPEL_LABELS[papel]).join(', ') || '—'}</td>
                <td>{ESTADO_CONTA_LABELS[conta.estado]}</td>
                <td>
                  <div className="actions">
                    {actions.map(({ label, acao }) => (
                      <button
                        key={label}
                        type="button"
                        className={acao.tipo === 'bloquear' || acao.tipo === 'remover' ? 'secondary' : undefined}
                        disabled={busy}
                        aria-label={`${label}: ${nome}`}
                        onClick={() => onAct(conta, acao)}
                      >
                        {label}
                      </button>
                    ))}
                  </div>
                </td>
              </tr>
            )
          })}
        </tbody>
      </table>
      {pagina.totalPages > 1 && (
        <nav aria-label="Paginação">
          <button type="button" disabled={pagina.page === 0} onClick={() => onPage(pagina.page - 1)}>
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
