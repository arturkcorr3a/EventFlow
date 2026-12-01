/** Kind of credential event in the audit trail of the IAM (US-17). */
export type TipoAuditoria =
  | 'LOGIN'
  | 'FALHA_LOGIN'
  | 'LOGOUT'
  | 'TROCA_SENHA'
  | 'ALTERACAO_PAPEL'
  | 'BLOQUEIO'

/** A record of GET /api/iam/admin/auditoria. */
export interface RegistroAuditoria {
  id: string
  tipo: TipoAuditoria
  ocorridoEm: string
  ip: string | null
  usuarioId: string | null
  keycloakId: string | null
  email: string | null
  detalhes: Record<string, unknown>
}

/** A page of records; `page` is 0-based. */
export interface PaginaAuditoria {
  itens: RegistroAuditoria[]
  total: number
  page: number
  size: number
  totalPages: number
}

/**
 * Criteria typed by the Admin. `de` and `ate` are days (yyyy-mm-dd) in the browser's time zone,
 * both included; empty strings mean "no criterion".
 */
export interface FiltroAuditoria {
  usuario: string
  tipo: TipoAuditoria | ''
  de: string
  ate: string
}

export const FILTRO_VAZIO: FiltroAuditoria = { usuario: '', tipo: '', de: '', ate: '' }

export const PAGE_SIZE = 20

export const TIPO_LABELS: Record<TipoAuditoria, string> = {
  LOGIN: 'Login',
  FALHA_LOGIN: 'Falha de login',
  LOGOUT: 'Logout',
  TROCA_SENHA: 'Troca de senha',
  ALTERACAO_PAPEL: 'Alteração de papel',
  BLOQUEIO: 'Bloqueio',
}

const ERRO_LABELS: Record<string, string> = {
  invalid_user_credentials: 'Senha incorreta',
  user_not_found: 'E-mail sem conta',
  user_temporarily_disabled: 'Conta travada temporariamente',
  user_disabled: 'Conta desabilitada',
}

/** Start of the day, in the browser's time zone, as an ISO-8601 instant. */
function startOfDay(day: string, plusDays = 0): string {
  const date = new Date(`${day}T00:00:00`)
  date.setDate(date.getDate() + plusDays)
  return date.toISOString()
}

/**
 * Path and query of the search. The period goes from the start of `de` to the start of the day
 * after `ate`, which the API takes as exclusive, so the last day is included.
 */
export function auditoriaPath(filtro: FiltroAuditoria, page: number, size = PAGE_SIZE): string {
  const params = new URLSearchParams()
  if (filtro.usuario.trim() !== '') {
    params.set('usuario', filtro.usuario.trim())
  }
  if (filtro.tipo !== '') {
    params.set('tipo', filtro.tipo)
  }
  if (filtro.de !== '') {
    params.set('de', startOfDay(filtro.de))
  }
  if (filtro.ate !== '') {
    params.set('ate', startOfDay(filtro.ate, 1))
  }
  params.set('page', String(page))
  params.set('size', String(size))
  return `/api/iam/admin/auditoria?${params.toString()}`
}

/** Whether the period ends before it starts. */
export function periodoInvalido(filtro: FiltroAuditoria): boolean {
  return filtro.de !== '' && filtro.ate !== '' && filtro.de > filtro.ate
}

/** Short description of the details of a record, in Portuguese. */
export function resumoDetalhes(registro: RegistroAuditoria): string {
  const detalhes = registro.detalhes
  const text = (key: string) => (typeof detalhes[key] === 'string' ? (detalhes[key] as string) : '')
  switch (registro.tipo) {
    case 'FALHA_LOGIN': {
      const erro = text('erro')
      return ERRO_LABELS[erro] ?? erro
    }
    case 'TROCA_SENHA':
      return text('origem') === 'ADMIN' ? 'Redefinida por um administrador' : 'Pelo próprio usuário'
    case 'ALTERACAO_PAPEL': {
      const papeis = Array.isArray(detalhes.papeis) ? detalhes.papeis.join(', ') : ''
      return `${text('operacao') === 'REMOCAO' ? 'Removido' : 'Atribuído'}: ${papeis}`
    }
    case 'BLOQUEIO':
      if (text('motivo') === 'FORCA_BRUTA') {
        const falhas = typeof detalhes.falhas === 'number' ? ` após ${detalhes.falhas} falhas` : ''
        return `Proteção contra força bruta${falhas}`
      }
      return 'Desabilitada por um administrador'
    default:
      return text('cliente') !== '' ? `Cliente ${text('cliente')}` : ''
  }
}
