import type { AuthContextValue } from '../auth/context'

export type EstadoServico = 'SAUDAVEL' | 'ATENCAO' | 'CRITICO' | 'INDISPONIVEL'
export type TendenciaLag = 'SUBINDO' | 'ESTAVEL' | 'CAINDO'
export type JanelaOperacional = 15 | 30 | 60
export type PerfilPainelOperacional = 'operador' | 'admin'

export interface PontoSerieOperacional {
  instante: string
  valor: number
}

export interface SaudeServico {
  codigo: string
  nome: string
  vazaoReqPorSegundo: number | null
  latenciaP95Ms: number | null
  taxaErrosPercentual: number
  estado: EstadoServico
}

export interface LagConsumidor {
  topico: string
  grupoConsumidor: string
  lag: number
  tendencia: TendenciaLag
}

export interface PainelOperacionalDados {
  coletadoEm: string
  janelaMinutos: number
  fonteDisponivel: boolean
  vazaoReqPorSegundo: number
  latenciaP95Ms: number
  taxaErrosPercentual: number
  lagKafkaTotal: number
  outboxPendentes: number
  mensagensDlq: number
  serieVazao: PontoSerieOperacional[]
  serieLatenciaP95Ms: PontoSerieOperacional[]
  servicos: SaudeServico[]
  lags: LagConsumidor[]
}

/** Fetches the consolidated operational dashboard snapshot for Operador or Admin (US-44). */
export function obterPainelOperacional(
  authRequest: AuthContextValue['authRequest'],
  perfil: PerfilPainelOperacional,
  janelaMinutos: JanelaOperacional = 15,
): Promise<PainelOperacionalDados> {
  const prefix = perfil === 'admin' ? '/api/telemetria/admin/painel' : '/api/telemetria/operador/painel'
  return authRequest<PainelOperacionalDados>(`${prefix}?janelaMinutos=${janelaMinutos}`)
}
