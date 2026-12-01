import { ApiError } from './client'
import type { RequestOptions } from './client'
import type { Papel } from '../auth/roles'

/** Situation of an account, as the IAM returns it. */
export type EstadoConta = 'ATIVO' | 'BLOQUEADO'

/** An account in the Admin's search (GET /api/iam/admin/usuarios). */
export interface Conta {
  /** Id of the account in Keycloak (the `sub` of its tokens). */
  id: string
  nome: string | null
  email: string | null
  estado: EstadoConta
  /** Effective platform roles. */
  papeis: Papel[]
}

/** A page of results; `page` is 0-based. */
export interface PaginaContas {
  itens: Conta[]
  total: number
  page: number
  size: number
  totalPages: number
}

/** The roles the Admin gives and takes in this page; the others change elsewhere. */
export type PapelGerenciavel = 'OPERADOR' | 'ADMIN'

/** The authenticated call of the session (useAuth().authRequest): renews the token on 401. */
type AuthRequest = <T>(path: string, options?: RequestOptions) => Promise<T>

const ADMIN = '/api/iam/admin/usuarios'

/** Path of the search: the text (when not blank), the page and its size. */
export function buscaPath(busca: string, page: number, size: number): string {
  const query = new URLSearchParams()
  if (busca.trim() !== '') {
    query.set('busca', busca.trim())
  }
  query.set('page', String(page))
  query.set('size', String(size))
  return `${ADMIN}?${query.toString()}`
}

/** Calls of the user management (US-16). */
export const usuariosApi = {
  buscar: (request: AuthRequest, busca: string, page = 0, size = 20) =>
    request<PaginaContas>(buscaPath(busca, page, size)),
  atribuirPapel: (request: AuthRequest, id: string, papel: PapelGerenciavel) =>
    request<void>(`${ADMIN}/${id}/papeis/${papel}`, { method: 'PUT' }),
  removerPapel: (request: AuthRequest, id: string, papel: PapelGerenciavel) =>
    request<void>(`${ADMIN}/${id}/papeis/${papel}`, { method: 'DELETE' }),
  bloquear: (request: AuthRequest, id: string) =>
    request<void>(`${ADMIN}/${id}/bloquear`, { method: 'POST' }),
  desbloquear: (request: AuthRequest, id: string) =>
    request<void>(`${ADMIN}/${id}/desbloquear`, { method: 'POST' }),
}

/** Status and error code of a failed call. */
export function erroUsuarios(error: unknown): { status?: number; codigo?: string } {
  if (!(error instanceof ApiError)) {
    return {}
  }
  const body = (error.body ?? {}) as { codigo?: string }
  return { status: error.status, codigo: body.codigo }
}

/** Names of the roles, as the Admin reads them. */
export const PAPEL_LABELS: Record<Papel, string> = {
  CLIENTE: 'Cliente',
  ORGANIZADOR: 'Organizador',
  OPERADOR: 'Operador',
  ADMIN: 'Admin',
}

/** Situation of an account, as the Admin reads it. */
export const ESTADO_CONTA_LABELS: Record<EstadoConta, string> = {
  ATIVO: 'Ativa',
  BLOQUEADO: 'Bloqueada',
}
