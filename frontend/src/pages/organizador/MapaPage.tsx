import { useEffect, useState } from 'react'
import { Link, useParams } from 'react-router'
import { erroInfo } from '../../api/eventos'
import { mapaApi } from '../../api/mapa'
import type { MapaRequest, SetorDoMapa, SetorRequest, TipoSetor } from '../../api/mapa'
import { useAuth } from '../../auth/context'
import { LoginRequired } from './LoginRequired'

/** A sector in the editor: numbers are kept as text while typing. */
interface SetorEdit {
  nome: string
  tipo: TipoSetor
  capacidade: string
  filas: string
  assentosPorFila: string
  /** Rows described one by one (imported or loaded); kept and sent as they are. */
  detalhe?: { rotulo: string; assentos: number }[]
}

const NOVO: SetorEdit = {
  nome: '',
  tipo: 'PISTA',
  capacidade: '',
  filas: '',
  assentosPorFila: '',
}

function rotuloPlanilha(indice: number): string {
  let rotulo = ''
  let n = indice
  do {
    rotulo = String.fromCharCode(65 + (n % 26)) + rotulo
    n = Math.floor(n / 26) - 1
  } while (n >= 0)
  return rotulo
}

/** Loaded sector to editor: uniform rows labelled A, B, ... are shown as a grid. */
function fromApi(s: SetorDoMapa): SetorEdit {
  if (s.tipo === 'PISTA') {
    return { ...NOVO, nome: s.nome, tipo: 'PISTA', capacidade: String(s.capacidade) }
  }
  const uniform =
    s.filas.length > 0 &&
    s.filas.every((f, i) => f.rotulo === rotuloPlanilha(i) && f.assentos === s.filas[0].assentos)
  return uniform
    ? {
        ...NOVO,
        nome: s.nome,
        tipo: 'NUMERADO',
        filas: String(s.filas.length),
        assentosPorFila: String(s.filas[0].assentos),
      }
    : { ...NOVO, nome: s.nome, tipo: 'NUMERADO', detalhe: s.filas }
}

/** Imported body sector to editor. */
function fromRequest(s: SetorRequest): SetorEdit {
  return {
    nome: s.nome ?? '',
    tipo: s.tipo === 'NUMERADO' ? 'NUMERADO' : 'PISTA',
    capacidade: s.capacidade === undefined ? '' : String(s.capacidade),
    filas: s.grade ? String(s.grade.filas) : '',
    assentosPorFila: s.grade ? String(s.grade.assentosPorFila) : '',
    detalhe: s.filas,
  }
}

function toRequest(s: SetorEdit): SetorRequest {
  if (s.tipo === 'PISTA') {
    return { nome: s.nome, tipo: 'PISTA', capacidade: Number(s.capacidade) }
  }
  if (s.detalhe) {
    return { nome: s.nome, tipo: 'NUMERADO', filas: s.detalhe }
  }
  return {
    nome: s.nome,
    tipo: 'NUMERADO',
    grade: { filas: Number(s.filas), assentosPorFila: Number(s.assentosPorFila) },
  }
}

/** Capacity the editor shows for a sector: seats of a numbered one, capacity of a pista. */
function total(s: SetorEdit): number {
  if (s.tipo === 'PISTA') {
    return Number(s.capacidade) || 0
  }
  if (s.detalhe) {
    return s.detalhe.reduce((soma, f) => soma + f.assentos, 0)
  }
  return (Number(s.filas) || 0) * (Number(s.assentosPorFila) || 0)
}

/** Seat map editor of an event: pista and numbered sectors (grid), and JSON import. */
export function MapaPage() {
  const { eventoId } = useParams()
  const { user } = useAuth()
  const token = user?.accessToken
  const [setores, setSetores] = useState<SetorEdit[]>([])
  const [loading, setLoading] = useState(true)
  const [message, setMessage] = useState<string | null>(null)
  const [problemas, setProblemas] = useState<string[]>([])
  const [json, setJson] = useState('')
  const [saved, setSaved] = useState(false)

  useEffect(() => {
    if (token === undefined || eventoId === undefined) {
      return
    }
    let active = true
    mapaApi.consultar(token, eventoId).then(
      (mapa) => {
        if (active) {
          setSetores(mapa.setores.map(fromApi))
          setLoading(false)
        }
      },
      (error) => {
        if (active) {
          setMessage(
            erroInfo(error).status === 403
              ? 'Você não tem permissão de Organizador.'
              : 'Não foi possível carregar o mapa.',
          )
          setLoading(false)
        }
      },
    )
    return () => {
      active = false
    }
  }, [token, eventoId])

  if (user === undefined) {
    return (
      <section>
        <h1>Mapa de assentos</h1>
        <p className="notice">Carregando…</p>
      </section>
    )
  }
  if (user === null || token === undefined || eventoId === undefined) {
    return (
      <LoginRequired
        title="Mapa de assentos"
        returnTo={`/organizador/eventos/${eventoId ?? ''}/mapa`}
      />
    )
  }

  function change(index: number, patch: Partial<SetorEdit>) {
    setSaved(false)
    setSetores((atuais) => atuais.map((s, i) => (i === index ? { ...s, ...patch } : s)))
  }

  async function save() {
    setMessage(null)
    setProblemas([])
    setSaved(false)
    try {
      const mapa: MapaRequest = { setores: setores.map(toRequest) }
      const result = await mapaApi.definir(token as string, eventoId as string, mapa)
      setSetores(result.setores.map(fromApi))
      setSaved(true)
    } catch (failure) {
      const info = erroInfo(failure)
      setProblemas(info.problemas)
      if (info.codigo === 'ASSENTO_EM_USO') {
        setMessage('Há assentos reservados ou vendidos que não podem ser removidos.')
        setProblemas(info.assentos)
      } else if (info.status === 400) {
        setMessage('O mapa tem problemas:')
      } else if (info.status === 409) {
        setMessage('O mapa não pode ser alterado no estado atual do evento.')
      } else if (info.status === 403) {
        setMessage('Você não tem permissão de Organizador.')
      } else if (info.status === 404) {
        setMessage('Evento não encontrado.')
      } else {
        setMessage('Não foi possível salvar o mapa.')
      }
    }
  }

  function importJson() {
    setMessage(null)
    setProblemas([])
    try {
      const parsed = JSON.parse(json) as { setores?: SetorRequest[] }
      if (parsed === null || typeof parsed !== 'object' || !Array.isArray(parsed.setores)) {
        throw new Error('shape')
      }
      setSetores(parsed.setores.map(fromRequest))
      setSaved(false)
    } catch {
      setMessage('O JSON informado não é válido.')
    }
  }

  if (loading) {
    return (
      <section>
        <h1>Mapa de assentos</h1>
        <p className="notice">Carregando…</p>
      </section>
    )
  }

  return (
    <section>
      <h1>Mapa de assentos</h1>
      <p>
        <Link to={`/organizador/eventos/${eventoId}`}>Voltar ao evento</Link>
      </p>
      {setores.length === 0 && <p>Este evento ainda não tem setores.</p>}
      <ul className="setores">
        {setores.map((s, i) => (
          <li key={i}>
            <label>
              Nome do setor
              <input
                value={s.nome}
                onChange={(e) => change(i, { nome: e.target.value })}
                aria-label={`Nome do setor ${i + 1}`}
              />
            </label>{' '}
            <label>
              Tipo
              <select
                value={s.tipo}
                aria-label={`Tipo do setor ${i + 1}`}
                onChange={(e) =>
                  change(i, { tipo: e.target.value as TipoSetor, detalhe: undefined })
                }
              >
                <option value="PISTA">Pista</option>
                <option value="NUMERADO">Numerado</option>
              </select>
            </label>{' '}
            {s.tipo === 'PISTA' ? (
              <label>
                Capacidade
                <input
                  type="number"
                  min={1}
                  value={s.capacidade}
                  aria-label={`Capacidade do setor ${i + 1}`}
                  onChange={(e) => change(i, { capacidade: e.target.value })}
                />
              </label>
            ) : s.detalhe ? (
              <span>{s.detalhe.length} filas descritas uma a uma</span>
            ) : (
              <>
                <label>
                  Filas
                  <input
                    type="number"
                    min={1}
                    value={s.filas}
                    aria-label={`Filas do setor ${i + 1}`}
                    onChange={(e) => change(i, { filas: e.target.value })}
                  />
                </label>{' '}
                <label>
                  Assentos por fila
                  <input
                    type="number"
                    min={1}
                    value={s.assentosPorFila}
                    aria-label={`Assentos por fila do setor ${i + 1}`}
                    onChange={(e) => change(i, { assentosPorFila: e.target.value })}
                  />
                </label>
              </>
            )}{' '}
            <strong>
              {s.tipo === 'PISTA' ? 'Capacidade' : 'Assentos'}: {total(s)}
            </strong>{' '}
            <button type="button" onClick={() => setSetores(setores.filter((_, j) => j !== i))}>
              Remover setor {i + 1}
            </button>
          </li>
        ))}
      </ul>
      <p>
        <button type="button" onClick={() => setSetores([...setores, { ...NOVO }])}>
          Adicionar setor
        </button>{' '}
        <button type="button" onClick={() => void save()}>
          Salvar mapa
        </button>
      </p>
      {saved && <p className="notice">Mapa salvo.</p>}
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

      <h2>Importar JSON</h2>
      <p>
        <label>
          JSON do mapa
          <textarea value={json} onChange={(e) => setJson(e.target.value)} rows={6} />
        </label>
      </p>
      <p>
        <button type="button" onClick={importJson}>
          Importar JSON
        </button>
      </p>
    </section>
  )
}
