import { ApiError, api } from './client'

/** Life-cycle state of an event, as the Inventário returns it. */
export type EstadoEvento = 'RASCUNHO' | 'PUBLICADO' | 'ENCERRADO' | 'CANCELADO'

/** Fields the organizer edits; dates are ISO 8601 instants. */
export interface DadosEvento {
  nome: string
  descricao: string
  categoria: string
  dataHora: string
  local: string
  cidade: string
  aberturaVendasEm: string
}

/** An event of the organizer (GET /api/inventario/organizador/eventos). */
export interface Evento extends DadosEvento {
  id: string
  imagemUrl: string | null
  estado: EstadoEvento
  criadoEm: string
}

/** A page of results; `page` is 0-based. */
export interface Pagina<T> {
  itens: T[]
  total: number
  page: number
  size: number
  totalPages: number
}

const BASE = '/api/inventario/organizador/eventos'

function auth(token: string) {
  return { Authorization: `Bearer ${token}` }
}

/** Calls of the organizer's event management. Every call carries the access token. */
export const eventosApi = {
  listar: (token: string, page = 0, size = 10) =>
    api.request<Pagina<Evento>>(`${BASE}?page=${page}&size=${size}`, {
      headers: auth(token),
    }),
  consultar: (token: string, id: string) =>
    api.request<Evento>(`${BASE}/${id}`, { headers: auth(token) }),
  criar: (token: string, dados: DadosEvento) =>
    api.request<Evento>(BASE, {
      method: 'POST',
      body: dados,
      headers: auth(token),
    }),
  alterar: (token: string, id: string, dados: DadosEvento) =>
    api.request<Evento>(`${BASE}/${id}`, {
      method: 'PUT',
      body: dados,
      headers: auth(token),
    }),
  publicar: (token: string, id: string) =>
    api.request<Evento>(`${BASE}/${id}/publicar`, {
      method: 'POST',
      headers: auth(token),
    }),
  encerrar: (token: string, id: string) =>
    api.request<Evento>(`${BASE}/${id}/encerrar`, {
      method: 'POST',
      headers: auth(token),
    }),
  cancelar: (token: string, id: string) =>
    api.request<Evento>(`${BASE}/${id}/cancelar`, {
      method: 'POST',
      headers: auth(token),
    }),
  enviarImagem: (token: string, id: string, arquivo: File) => {
    const form = new FormData()
    form.append('arquivo', arquivo)
    return api.request<Evento>(`${BASE}/${id}/imagem`, {
      method: 'PUT',
      body: form,
      headers: auth(token),
    })
  },
}

/** What the SPA needs from a failed call. */
export interface ErroInfo {
  status?: number
  codigo?: string
  campos: string[]
  pendencias: string[]
  problemas: string[]
  assentos: string[]
}

/** Reads the status, the error code and the field or publication details of a failed call. */
export function erroInfo(error: unknown): ErroInfo {
  if (!(error instanceof ApiError)) {
    return { campos: [], pendencias: [], problemas: [], assentos: [] }
  }
  const body = (error.body ?? {}) as {
    codigo?: string
    campos?: string[]
    pendencias?: string[]
    problemas?: string[]
    assentos?: string[]
  }
  return {
    status: error.status,
    codigo: body.codigo,
    campos: body.campos ?? [],
    pendencias: body.pendencias ?? [],
    problemas: body.problemas ?? [],
    assentos: body.assentos ?? [],
  }
}

export const ESTADO_LABELS: Record<EstadoEvento, string> = {
  RASCUNHO: 'Rascunho',
  PUBLICADO: 'Publicado',
  ENCERRADO: 'Encerrado',
  CANCELADO: 'Cancelado',
}

export const PENDENCIA_LABELS: Record<string, string> = {
  SEM_IMAGEM: 'Envie uma imagem do evento.',
  DATA_PASSADA: 'A data e a hora do evento precisam estar no futuro.',
  SEM_MAPA: 'Defina o mapa de assentos (ao menos um setor).',
  SEM_LOTE: 'Crie ao menos um lote de venda.',
}

export const CAMPO_LABELS: Record<string, string> = {
  nome: 'Nome',
  descricao: 'Descrição',
  categoria: 'Categoria',
  dataHora: 'Data e hora',
  local: 'Local',
  cidade: 'Cidade',
  aberturaVendasEm: 'Abertura das vendas',
}
