import { api } from './client'

export type SituacaoLote = 'VIGENTE' | 'AGUARDANDO' | 'ESGOTADO' | 'ENCERRADO'

/** A lot as the API returns it. */
export interface Lote {
  id: string
  setorId: string
  setorNome: string
  nome: string
  ordem: number
  preco: number
  quantidade: number
  quantidadeDisponivel: number
  inicioVenda: string
  fimVenda: string
  situacao: SituacaoLote
}

export interface LoteRequest {
  setorId: string
  nome: string
  preco: number
  quantidade: number
  inicioVenda: string
  fimVenda: string
}

const base = (eventoId: string) => `/api/inventario/organizador/eventos/${eventoId}/lotes`

function auth(token: string) {
  return { Authorization: `Bearer ${token}` }
}

/** Calls of the lots of an event. */
export const lotesApi = {
  listar: (token: string, eventoId: string) =>
    api.request<{ lotes: Lote[] }>(base(eventoId), { headers: auth(token) }),
  criar: (token: string, eventoId: string, lote: LoteRequest) =>
    api.request<Lote>(base(eventoId), { method: 'POST', body: lote, headers: auth(token) }),
  remover: (token: string, eventoId: string, loteId: string) =>
    api.request<void>(`${base(eventoId)}/${loteId}`, { method: 'DELETE', headers: auth(token) }),
}

export const SITUACAO_LABELS: Record<SituacaoLote, string> = {
  VIGENTE: 'Em venda',
  AGUARDANDO: 'Aguardando',
  ESGOTADO: 'Esgotado',
  ENCERRADO: 'Encerrado',
}
