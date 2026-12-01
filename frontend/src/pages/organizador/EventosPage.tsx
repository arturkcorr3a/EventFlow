import { useEffect, useState } from 'react'
import { Link } from 'react-router'
import { ESTADO_LABELS, erroInfo, eventosApi } from '../../api/eventos'
import type { Evento, Pagina } from '../../api/eventos'
import { useAuth } from '../../auth/context'
import { LoginRequired } from './LoginRequired'

type Result =
  | { token: string; page: number; ok: Pagina<Evento> }
  | { token: string; page: number; failure: 'forbidden' | 'error' }

/** List of the events of the authenticated organizer, with paging. */
export function EventosPage() {
  const { user } = useAuth()
  const token = user?.accessToken
  const [page, setPage] = useState(0)
  const [result, setResult] = useState<Result | null>(null)

  useEffect(() => {
    if (token === undefined) {
      return
    }
    let active = true
    eventosApi.listar(token, page).then(
      (ok) => active && setResult({ token, page, ok }),
      (error) =>
        active &&
        setResult({
          token,
          page,
          failure: erroInfo(error).status === 403 ? 'forbidden' : 'error',
        }),
    )
    return () => {
      active = false
    }
  }, [token, page])

  if (user === undefined) {
    return (
      <section>
        <h1>Meus eventos</h1>
        <p className="notice">Carregando…</p>
      </section>
    )
  }
  if (user === null) {
    return <LoginRequired title="Meus eventos" returnTo="/organizador/eventos" />
  }

  const current = result !== null && result.token === token && result.page === page ? result : null
  return (
    <section>
      <h1>Meus eventos</h1>
      <p>
        <Link to="/organizador/eventos/novo">Novo evento</Link>
      </p>
      {current === null && <p className="notice">Carregando…</p>}
      {current !== null && 'failure' in current && (
        <p role="alert" className="error">
          {current.failure === 'forbidden'
            ? 'Você não tem permissão de Organizador.'
            : 'Não foi possível carregar os eventos.'}
        </p>
      )}
      {current !== null && 'ok' in current && <Listing pagina={current.ok} onPage={setPage} />}
    </section>
  )
}

function Listing({ pagina, onPage }: { pagina: Pagina<Evento>; onPage: (page: number) => void }) {
  if (pagina.itens.length === 0) {
    return <p>Você ainda não tem eventos. Crie o primeiro em “Novo evento”.</p>
  }
  return (
    <>
      <ul className="event-list">
        {pagina.itens.map((evento) => (
          <li key={evento.id}>
            <Link to={`/organizador/eventos/${evento.id}`}>{evento.nome}</Link>
            {' · '}
            {new Date(evento.dataHora).toLocaleString('pt-BR')}
            {' · '}
            {evento.local}
            {' · '}
            <strong>{ESTADO_LABELS[evento.estado]}</strong>
          </li>
        ))}
      </ul>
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
