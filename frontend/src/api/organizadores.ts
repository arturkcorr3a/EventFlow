import { ApiError } from './client'
import type { RequestOptions } from './client'

/** State of a producer's accreditation, as the IAM returns it. */
export type EstadoOrganizador = 'PENDENTE' | 'APROVADO' | 'SUSPENSO'

/** An accreditation request (GET /api/iam/organizadores/me and the Admin listing). */
export interface Solicitacao {
  id: string
  razaoSocial: string
  /** 14 characters, without mask. */
  cnpj: string
  contato: string
  estado: EstadoOrganizador
  solicitadoEm: string
  decididoEm: string | null
  responsavel: { nome: string; email: string }
}

/** What the producer sends. */
export interface DadosSolicitacao {
  razaoSocial: string
  cnpj: string
  contato: string
}

/** A page of results; `page` is 0-based. */
export interface PaginaSolicitacoes {
  itens: Solicitacao[]
  total: number
  page: number
  size: number
  totalPages: number
}

/** The authenticated call of the session (useAuth().authRequest): renews the token on 401. */
type AuthRequest = <T>(path: string, options?: RequestOptions) => Promise<T>

const OWN = '/api/iam/organizadores'
const ADMIN = '/api/iam/admin/organizadores'

/** Calls of the accreditation of organizers (US-15). */
export const organizadoresApi = {
  minhaSolicitacao: (request: AuthRequest) => request<Solicitacao>(`${OWN}/me`),
  solicitar: (request: AuthRequest, dados: DadosSolicitacao) =>
    request<Solicitacao>(OWN, { method: 'POST', body: dados }),
  listar: (request: AuthRequest, estado: EstadoOrganizador | null, page = 0, size = 20) => {
    const query = new URLSearchParams({ page: String(page), size: String(size) })
    if (estado !== null) {
      query.set('estado', estado)
    }
    return request<PaginaSolicitacoes>(`${ADMIN}?${query.toString()}`)
  },
  aprovar: (request: AuthRequest, id: string) =>
    request<Solicitacao>(`${ADMIN}/${id}/aprovar`, { method: 'POST' }),
  suspender: (request: AuthRequest, id: string) =>
    request<Solicitacao>(`${ADMIN}/${id}/suspender`, { method: 'POST' }),
}

/** What the SPA needs from a failed call. */
export interface ErroOrganizador {
  status?: number
  codigo?: string
  campos: string[]
}

/** Reads the status, the error code and the invalid fields of a failed call. */
export function erroOrganizador(error: unknown): ErroOrganizador {
  if (!(error instanceof ApiError)) {
    return { campos: [] }
  }
  const body = (error.body ?? {}) as { codigo?: string; campos?: string[] }
  return { status: error.status, codigo: body.codigo, campos: body.campos ?? [] }
}

/** Situation of a request, as the producer and the Admin read it. */
export const ESTADO_LABELS: Record<EstadoOrganizador, string> = {
  PENDENTE: 'Em análise',
  APROVADO: 'Aprovada',
  SUSPENSO: 'Suspensa',
}

/** CNPJ with the usual mask (12.345.678/0001-95); works for the alphanumeric one too. */
export function formatarCnpj(cnpj: string): string {
  if (cnpj.length !== 14) {
    return cnpj
  }
  return `${cnpj.slice(0, 2)}.${cnpj.slice(2, 5)}.${cnpj.slice(5, 8)}/${cnpj.slice(8, 12)}-${cnpj.slice(12)}`
}
