import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { Link, useParams } from 'react-router'
import { erroInfo } from '../../api/eventos'
import { SITUACAO_LABELS, lotesApi } from '../../api/lotes'
import type { Lote } from '../../api/lotes'
import { mapaApi } from '../../api/mapa'
import type { SetorDoMapa } from '../../api/mapa'
import { useAuth } from '../../auth/context'
import { LoginRequired } from './LoginRequired'

const MENSAGENS_409: Record<string, string> = {
  CAPACIDADE_EXCEDIDA: 'A soma dos lotes passa a capacidade do setor.',
  PERIODO_SOBREPOSTO: 'O período se sobrepõe a outro lote do setor.',
  LOTE_COM_VENDAS: 'O lote já tem reservas ou vendas e não pode ser alterado.',
}

const reais = new Intl.NumberFormat('pt-BR', { style: 'currency', currency: 'BRL' })

interface FormState {
  setorId: string
  nome: string
  preco: string
  quantidade: string
  inicioVenda: string
  fimVenda: string
}

const EMPTY: FormState = {
  setorId: '',
  nome: '',
  preco: '',
  quantidade: '',
  inicioVenda: '',
  fimVenda: '',
}

function toIso(value: string): string {
  return value === '' ? '' : new Date(value).toISOString()
}

/** Lots of an event: list with situation, creation form and removal. */
export function LotesPage() {
  const { eventoId } = useParams()
  const { user } = useAuth()
  const token = user?.accessToken
  const [lotes, setLotes] = useState<Lote[]>([])
  const [setores, setSetores] = useState<SetorDoMapa[]>([])
  const [loading, setLoading] = useState(true)
  const [form, setForm] = useState<FormState>(EMPTY)
  const [message, setMessage] = useState<string | null>(null)
  const [problemas, setProblemas] = useState<string[]>([])

  const [version, setVersion] = useState(0)

  useEffect(() => {
    if (token === undefined || eventoId === undefined) {
      return
    }
    let active = true
    Promise.all([lotesApi.listar(token, eventoId), mapaApi.consultar(token, eventoId)]).then(
      ([lista, mapa]) => {
        if (active) {
          setLotes(lista.lotes)
          setSetores(mapa.setores)
          setForm((atual) =>
            atual.setorId === '' && mapa.setores.length > 0
              ? { ...atual, setorId: mapa.setores[0].id }
              : atual,
          )
          setLoading(false)
        }
      },
      (failure) => {
        if (active) {
          setMessage(
            erroInfo(failure).status === 403
              ? 'Você não tem permissão de Organizador.'
              : 'Não foi possível carregar os lotes.',
          )
          setLoading(false)
        }
      },
    )
    return () => {
      active = false
    }
  }, [token, eventoId, version])

  if (user === undefined) {
    return (
      <section>
        <h1>Lotes de venda</h1>
        <p className="notice">Carregando…</p>
      </section>
    )
  }
  if (user === null || token === undefined || eventoId === undefined) {
    return (
      <LoginRequired
        title="Lotes de venda"
        returnTo={`/organizador/eventos/${eventoId ?? ''}/lotes`}
      />
    )
  }

  function show(failure: unknown, fallback: string) {
    const info = erroInfo(failure)
    setProblemas(info.problemas)
    if (info.status === 400) {
      setMessage('O lote tem problemas:')
    } else if (info.codigo && MENSAGENS_409[info.codigo]) {
      setMessage(MENSAGENS_409[info.codigo])
    } else if (info.status === 403) {
      setMessage('Você não tem permissão de Organizador.')
    } else {
      setMessage(fallback)
    }
  }

  async function create(event: FormEvent) {
    event.preventDefault()
    setMessage(null)
    setProblemas([])
    try {
      await lotesApi.criar(token as string, eventoId as string, {
        setorId: form.setorId,
        nome: form.nome,
        preco: Number(form.preco),
        quantidade: Number(form.quantidade),
        inicioVenda: toIso(form.inicioVenda),
        fimVenda: toIso(form.fimVenda),
      })
      setForm({ ...EMPTY, setorId: form.setorId })
      setVersion((v) => v + 1)
    } catch (failure) {
      show(failure, 'Não foi possível criar o lote.')
    }
  }

  async function remove(lote: Lote) {
    if (!window.confirm(`Remover o lote “${lote.nome}”?`)) {
      return
    }
    setMessage(null)
    setProblemas([])
    try {
      await lotesApi.remover(token as string, eventoId as string, lote.id)
      setVersion((v) => v + 1)
    } catch (failure) {
      show(failure, 'Não foi possível remover o lote.')
    }
  }

  const set = (campo: keyof FormState) => (e: { target: { value: string } }) =>
    setForm({ ...form, [campo]: e.target.value })

  if (loading) {
    return (
      <section>
        <h1>Lotes de venda</h1>
        <p className="notice">Carregando…</p>
      </section>
    )
  }

  return (
    <section>
      <h1>Lotes de venda</h1>
      <p>
        <Link to={`/organizador/eventos/${eventoId}`}>Voltar ao evento</Link>
      </p>
      {lotes.length === 0 ? (
        <p>Este evento ainda não tem lotes.</p>
      ) : (
        <table>
          <thead>
            <tr>
              <th>Setor</th>
              <th>Lote</th>
              <th>Preço</th>
              <th>Vendidos / disponíveis</th>
              <th>Período</th>
              <th>Situação</th>
              <th></th>
            </tr>
          </thead>
          <tbody>
            {lotes.map((l) => (
              <tr key={l.id}>
                <td>{l.setorNome}</td>
                <td>{l.nome}</td>
                <td>{reais.format(l.preco)}</td>
                <td>
                  {l.quantidade - l.quantidadeDisponivel} / {l.quantidadeDisponivel}
                </td>
                <td>
                  {new Date(l.inicioVenda).toLocaleString('pt-BR')} a{' '}
                  {new Date(l.fimVenda).toLocaleString('pt-BR')}
                </td>
                <td>{SITUACAO_LABELS[l.situacao]}</td>
                <td>
                  <button type="button" onClick={() => void remove(l)}>
                    Remover {l.nome}
                  </button>
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}

      <h2>Novo lote</h2>
      {setores.length === 0 ? (
        <p>
          Defina o mapa de assentos antes de criar lotes:{' '}
          <Link to={`/organizador/eventos/${eventoId}/mapa`}>Mapa de assentos</Link>.
        </p>
      ) : (
        <form onSubmit={(e) => void create(e)}>
          <p>
            <label>
              Setor
              <select value={form.setorId} onChange={set('setorId')}>
                {setores.map((s) => (
                  <option key={s.id} value={s.id}>
                    {s.nome} ({s.capacidade})
                  </option>
                ))}
              </select>
            </label>
          </p>
          <p>
            <label>
              Nome do lote
              <input value={form.nome} onChange={set('nome')} />
            </label>
          </p>
          <p>
            <label>
              Preço (R$)
              <input type="number" min={0} step="0.01" value={form.preco} onChange={set('preco')} />
            </label>
          </p>
          <p>
            <label>
              Quantidade
              <input type="number" min={1} value={form.quantidade} onChange={set('quantidade')} />
            </label>
          </p>
          <p>
            <label>
              Início da venda
              <input type="datetime-local" value={form.inicioVenda} onChange={set('inicioVenda')} />
            </label>
          </p>
          <p>
            <label>
              Fim da venda
              <input type="datetime-local" value={form.fimVenda} onChange={set('fimVenda')} />
            </label>
          </p>
          <button type="submit">Criar lote</button>
        </form>
      )}
      {message !== null && (
        <p role="alert" className="error">
          {message}
        </p>
      )}
      {problemas.length > 0 && (
        <ul>
          {problemas.map((p) => (
            <li key={p}>{p}</li>
          ))}
        </ul>
      )}
    </section>
  )
}
