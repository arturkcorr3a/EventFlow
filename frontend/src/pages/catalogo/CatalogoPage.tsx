import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { Link } from 'react-router'
import { API_URL, FILTROS_VAZIOS, catalogoApi } from '../../api/catalogo'
import type { EventoPublico, FiltrosCatalogo } from '../../api/catalogo'
import type { Pagina } from '../../api/eventos'

type Result = { ok: Pagina<EventoPublico> } | { failure: true }

/** Public catalog: search by name, filters by city, category and period, and paging. */
export function CatalogoPage() {
  const [rascunho, setRascunho] = useState<FiltrosCatalogo>(FILTROS_VAZIOS)
  const [filtros, setFiltros] = useState<FiltrosCatalogo>(FILTROS_VAZIOS)
  const [page, setPage] = useState(0)
  const [result, setResult] = useState<Result | null>(null)

  useEffect(() => {
    let active = true
    catalogoApi.listar(filtros, page).then(
      (ok) => active && setResult({ ok }),
      () => active && setResult({ failure: true }),
    )
    return () => {
      active = false
    }
  }, [filtros, page])

  function aplicar(event: FormEvent) {
    event.preventDefault()
    setResult(null)
    setPage(0)
    setFiltros(rascunho)
  }

  const set = (campo: keyof FiltrosCatalogo) => (e: { target: { value: string } }) =>
    setRascunho({ ...rascunho, [campo]: e.target.value })

  return (
    <section>
      <h1>Catálogo de eventos</h1>
      <form onSubmit={aplicar} role="search">
        <label>
          Buscar por nome
          <input type="search" value={rascunho.q} onChange={set('q')} />
        </label>{' '}
        <label>
          Cidade
          <input value={rascunho.cidade} onChange={set('cidade')} />
        </label>{' '}
        <label>
          Categoria
          <input value={rascunho.categoria} onChange={set('categoria')} />
        </label>{' '}
        <label>
          De
          <input type="date" value={rascunho.de} onChange={set('de')} />
        </label>{' '}
        <label>
          Até
          <input type="date" value={rascunho.ate} onChange={set('ate')} />
        </label>{' '}
        <button type="submit">Buscar</button>
      </form>

      {result === null && <p className="notice">Carregando…</p>}
      {result !== null && 'failure' in result && (
        <p role="alert" className="error">
          Não foi possível carregar o catálogo.
        </p>
      )}
      {result !== null && 'ok' in result && <Listing pagina={result.ok} onPage={setPage} />}
    </section>
  )
}

function Listing({
  pagina,
  onPage,
}: {
  pagina: Pagina<EventoPublico>
  onPage: (page: number) => void
}) {
  if (pagina.itens.length === 0) {
    return <p>Nenhum evento encontrado.</p>
  }
  return (
    <>
      <ul className="event-list">
        {pagina.itens.map((e) => (
          <li key={e.id}>
            {e.imagemUrl && <img src={`${API_URL}${e.imagemUrl}`} alt="" width={120} />}{' '}
            <Link to={`/eventos/${e.id}`}>{e.nome}</Link>
            {' · '}
            {new Date(e.dataHora).toLocaleString('pt-BR')}
            {' · '}
            {e.local}, {e.cidade}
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
