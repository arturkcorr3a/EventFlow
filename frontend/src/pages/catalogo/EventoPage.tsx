import { useEffect, useState } from 'react'
import { useParams } from 'react-router'
import { API_URL, catalogoApi } from '../../api/catalogo'
import type { DetalheEvento } from '../../api/catalogo'
import { erroInfo } from '../../api/eventos'
import { telemetria } from '../../api/telemetria'

const reais = new Intl.NumberFormat('pt-BR', { style: 'currency', currency: 'BRL' })

type Result = { ok: DetalheEvento } | { failure: 'notfound' | 'error' }

/** Public page of an event: its data and, per sector, the lot on sale with price and availability. */
export function EventoPage() {
  const { eventoId } = useParams()
  const [result, setResult] = useState<{ id: string; r: Result } | null>(null)

  useEffect(() => {
    if (eventoId === undefined) {
      return
    }
    let active = true
    catalogoApi.detalhe(eventoId).then(
      (ok) => {
        if (!active) {
          return
        }
        setResult({ id: eventoId, r: { ok } })
        telemetria.trackVisualizacaoEvento(ok.evento.id)
      },
      (error) =>
        active &&
        setResult({
          id: eventoId,
          r: { failure: erroInfo(error).status === 404 ? 'notfound' : 'error' },
        }),
    )
    return () => {
      active = false
    }
  }, [eventoId])

  const current = result !== null && result.id === eventoId ? result.r : null

  if (current === null) {
    return (
      <section>
        <h1>Evento</h1>
        <p className="notice">Carregando…</p>
      </section>
    )
  }
  if ('failure' in current) {
    return (
      <section>
        <h1>Evento</h1>
        <p role="alert" className="error">
          {current.failure === 'notfound'
            ? 'Evento não encontrado.'
            : 'Não foi possível carregar o evento.'}
        </p>
      </section>
    )
  }

  const { evento, setores } = current.ok
  return (
    <section>
      <h1>{evento.nome}</h1>
      {evento.imagemUrl && (
        <img src={`${API_URL}${evento.imagemUrl}`} alt={`Imagem de ${evento.nome}`} width={320} />
      )}
      <p>{evento.descricao}</p>
      <p>
        {new Date(evento.dataHora).toLocaleString('pt-BR')} · {evento.local}, {evento.cidade}
      </p>
      <h2>Setores</h2>
      <ul>
        {setores.map((s) => (
          <li key={s.id}>
            <strong>{s.nome}</strong>{' '}
            {s.loteVigente ? (
              <>
                {s.loteVigente.nome}: {reais.format(s.loteVigente.preco)} ·{' '}
                {s.loteVigente.quantidadeDisponivel} ingressos ·{' '}
              </>
            ) : null}
            {s.disponivel ? 'Disponível' : s.loteVigente ? 'Esgotado' : 'Indisponível'}
          </li>
        ))}
      </ul>
    </section>
  )
}
