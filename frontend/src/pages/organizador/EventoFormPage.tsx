import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { Link, useNavigate, useParams } from 'react-router'
import {
  CAMPO_LABELS,
  ESTADO_LABELS,
  PENDENCIA_LABELS,
  erroInfo,
  eventosApi,
} from '../../api/eventos'
import type { DadosEvento, Evento } from '../../api/eventos'
import { useAuth } from '../../auth/context'
import { LoginRequired } from './LoginRequired'

const EMPTY: DadosEvento = {
  nome: '',
  descricao: '',
  categoria: '',
  dataHora: '',
  local: '',
  cidade: '',
  aberturaVendasEm: '',
}

/** ISO instant to the value of a datetime-local input (browser time zone). */
function toInput(iso: string): string {
  if (iso === '') {
    return ''
  }
  const d = new Date(iso)
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`
}

/** Value of a datetime-local input to an ISO instant; empty stays empty so the API names the field. */
function toIso(value: string): string {
  return value === '' ? '' : new Date(value).toISOString()
}

/** Creation form at /organizador/eventos/novo and edit page at /organizador/eventos/:eventoId. */
export function EventoFormPage() {
  const { eventoId } = useParams()
  const { user } = useAuth()
  const navigate = useNavigate()
  const token = user?.accessToken
  const [evento, setEvento] = useState<Evento | null>(null)
  const [dados, setDados] = useState<DadosEvento>(EMPTY)
  const [loading, setLoading] = useState(eventoId !== undefined)
  const [message, setMessage] = useState<string | null>(null)
  const [campos, setCampos] = useState<string[]>([])
  const [pendencias, setPendencias] = useState<string[]>([])

  useEffect(() => {
    if (eventoId === undefined || token === undefined) {
      return
    }
    let active = true
    eventosApi.consultar(token, eventoId).then(
      (loaded) => {
        if (active) {
          setEvento(loaded)
          setDados({
            ...loaded,
            dataHora: toInput(loaded.dataHora),
            aberturaVendasEm: toInput(loaded.aberturaVendasEm),
          })
          setLoading(false)
        }
      },
      () => {
        if (active) {
          setMessage('Não foi possível carregar o evento.')
          setLoading(false)
        }
      },
    )
    return () => {
      active = false
    }
  }, [eventoId, token])

  if (user === undefined) {
    return (
      <section>
        <h1>Evento</h1>
        <p className="notice">Carregando…</p>
      </section>
    )
  }
  if (user === null || token === undefined) {
    return (
      <LoginRequired
        title="Evento"
        returnTo={eventoId ? `/organizador/eventos/${eventoId}` : '/organizador/eventos/novo'}
      />
    )
  }

  const readOnly = evento !== null && evento.estado !== 'RASCUNHO'

  function show(failure: unknown, fallback: string) {
    const info = erroInfo(failure)
    setCampos(info.campos)
    setPendencias(info.pendencias)
    if (info.status === 403) {
      setMessage('Você não tem permissão de Organizador.')
    } else if (info.status === 404) {
      setMessage('Evento não encontrado.')
    } else if (info.campos.length > 0) {
      setMessage('Corrija os campos indicados.')
    } else if (info.pendencias.length > 0) {
      setMessage('O evento ainda não pode ser publicado:')
    } else if (info.status === 409) {
      setMessage('Essa operação não é permitida no estado atual do evento.')
    } else if (info.status === 413 || info.status === 415) {
      setMessage(
        info.status === 413
          ? 'A imagem deve ter no máximo 2 MiB.'
          : 'Envie uma imagem PNG, JPEG ou WebP.',
      )
    } else {
      setMessage(fallback)
    }
  }

  function reset() {
    setMessage(null)
    setCampos([])
    setPendencias([])
  }

  function body(): DadosEvento {
    return {
      ...dados,
      dataHora: toIso(dados.dataHora),
      aberturaVendasEm: toIso(dados.aberturaVendasEm),
    }
  }

  async function save(event: FormEvent) {
    event.preventDefault()
    reset()
    try {
      if (evento === null) {
        const created = await eventosApi.criar(token as string, body())
        navigate(`/organizador/eventos/${created.id}`)
      } else {
        setEvento(await eventosApi.alterar(token as string, evento.id, body()))
        setMessage('Alterações salvas.')
      }
    } catch (failure) {
      show(failure, 'Não foi possível salvar o evento.')
    }
  }

  async function act(call: (t: string, id: string) => Promise<Evento>, fallback: string) {
    if (evento === null) {
      return
    }
    reset()
    try {
      setEvento(await call(token as string, evento.id))
    } catch (failure) {
      show(failure, fallback)
    }
  }

  async function cancel() {
    if (window.confirm('Cancelar este evento? Essa ação não pode ser desfeita.')) {
      await act(eventosApi.cancelar, 'Não foi possível cancelar o evento.')
    }
  }

  async function upload(file: File | undefined) {
    if (evento === null || file === undefined) {
      return
    }
    reset()
    try {
      setEvento(await eventosApi.enviarImagem(token as string, evento.id, file))
    } catch (failure) {
      show(failure, 'Não foi possível enviar a imagem.')
    }
  }

  if (loading) {
    return (
      <section>
        <h1>Evento</h1>
        <p className="notice">Carregando…</p>
      </section>
    )
  }

  const field = (name: keyof DadosEvento, type = 'text') => (
    <p key={name}>
      <label>
        {CAMPO_LABELS[name]}
        <input
          type={type}
          name={name}
          value={dados[name]}
          disabled={readOnly}
          aria-invalid={campos.includes(name) || undefined}
          onChange={(e) => setDados({ ...dados, [name]: e.target.value })}
        />
      </label>
      {campos.includes(name) && (
        <span role="alert" className="error">
          {' '}
          {CAMPO_LABELS[name]} inválido.
        </span>
      )}
    </p>
  )

  return (
    <section>
      <h1>{evento === null ? 'Novo evento' : evento.nome}</h1>
      {evento !== null && (
        <p>
          Estado: <strong>{ESTADO_LABELS[evento.estado]}</strong>
        </p>
      )}
      <form onSubmit={(e) => void save(e)}>
        {field('nome')}
        <p>
          <label>
            Descrição
            <textarea
              name="descricao"
              value={dados.descricao}
              disabled={readOnly}
              aria-invalid={campos.includes('descricao') || undefined}
              onChange={(e) => setDados({ ...dados, descricao: e.target.value })}
            />
          </label>
          {campos.includes('descricao') && (
            <span role="alert" className="error">
              {' '}
              Descrição inválida.
            </span>
          )}
        </p>
        {field('categoria')}
        {field('dataHora', 'datetime-local')}
        {field('local')}
        {field('cidade')}
        {field('aberturaVendasEm', 'datetime-local')}
        {!readOnly && <button type="submit">Salvar</button>}
      </form>

      {evento !== null && (
        <>
          <h2>Imagem</h2>
          {evento.imagemUrl && (
            <p>
              <img
                src={`${import.meta.env.VITE_API_URL ?? 'http://localhost:8080'}${evento.imagemUrl}`}
                alt={`Imagem de ${evento.nome}`}
                width={240}
              />
            </p>
          )}
          {!readOnly && (
            <p>
              <label>
                Enviar imagem (PNG, JPEG ou WebP, até 2 MiB)
                <input
                  type="file"
                  accept="image/png,image/jpeg,image/webp"
                  onChange={(e) => void upload(e.target.files?.[0])}
                />
              </label>
            </p>
          )}
          <h2>Mapa de assentos</h2>
          <p>
            <Link to={`/organizador/eventos/${evento.id}/mapa`}>Mapa de assentos</Link>
          </p>
          <h2>Lotes de venda</h2>
          <p>
            <Link to={`/organizador/eventos/${evento.id}/lotes`}>Lotes de venda</Link>
          </p>
          <h2>Ações</h2>
          <p>
            {evento.estado === 'RASCUNHO' && (
              <button
                type="button"
                onClick={() => void act(eventosApi.publicar, 'Não foi possível publicar o evento.')}
              >
                Publicar
              </button>
            )}{' '}
            {evento.estado === 'PUBLICADO' && (
              <button
                type="button"
                onClick={() => void act(eventosApi.encerrar, 'Não foi possível encerrar o evento.')}
              >
                Encerrar
              </button>
            )}{' '}
            {(evento.estado === 'RASCUNHO' || evento.estado === 'PUBLICADO') && (
              <button type="button" onClick={() => void cancel()}>
                Cancelar evento
              </button>
            )}
          </p>
        </>
      )}

      {message !== null && (
        <p role="alert" className="error">
          {message}
        </p>
      )}
      {pendencias.length > 0 && (
        <ul>
          {pendencias.map((p) => (
            <li key={p}>{PENDENCIA_LABELS[p] ?? p}</li>
          ))}
        </ul>
      )}
    </section>
  )
}
