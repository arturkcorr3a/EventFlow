import type { AuthContextValue } from '../auth/context'

export interface EventoPainel {
  eventoId: string
  nome: string
}

export interface SetorOcupacao {
  setorId: string
  nome: string
  capacidade: number
  lugaresVendidos: number
  taxaOcupacao: number
}

export interface JanelaMetrica {
  janelaInicio: string
  visitas: number
  ingressosVendidos: number
  receita: number
  reservasCriadas: number
  reservasExpiradas: number
  reservasCanceladas: number
  pedidosPagos: number
  taxaConversao: number
}

export interface MetricasAcumuladas {
  visitas: number
  ingressosVendidos: number
  receita: number
  reservasCriadas: number
  reservasExpiradas: number
  reservasCanceladas: number
  pedidosPagos: number
  taxaConversao: number
  ocupacaoSetores: SetorOcupacao[]
}

export interface PainelOrganizadorDados {
  eventoId: string
  eventoNome: string
  acumulado: MetricasAcumuladas
  janelas: JanelaMetrica[]
}

export interface AtualizacaoMetrica {
  eventoId: string
  janelaInicio: string
  janela: JanelaMetrica
  acumulado: MetricasAcumuladas
}

export type EstadoConexaoWs = 'conectando' | 'conectado' | 'desconectado'

const BASE_HTTP = (import.meta.env.VITE_API_URL ?? 'http://localhost:8080').replace(/\/+$/, '')

export function listarEventosPainel(
  authRequest: AuthContextValue['authRequest'],
): Promise<EventoPainel[]> {
  return authRequest<EventoPainel[]>('/api/telemetria/organizador/eventos')
}

export function buscarMetricasEvento(
  authRequest: AuthContextValue['authRequest'],
  eventoId: string,
): Promise<PainelOrganizadorDados> {
  return authRequest<PainelOrganizadorDados>(
    `/api/telemetria/organizador/eventos/${encodeURIComponent(eventoId)}/metricas`,
  )
}

/** Applies a real-time WebSocket update onto the current dashboard state without reloading. */
export function mesclarAtualizacao(
  atual: PainelOrganizadorDados,
  update: AtualizacaoMetrica,
): PainelOrganizadorDados {
  if (atual.eventoId !== update.eventoId) {
    return atual
  }
  const existe = atual.janelas.some((j) => j.janelaInicio === update.janela.janelaInicio)
  const janelas = existe
    ? atual.janelas.map((j) =>
        j.janelaInicio === update.janela.janelaInicio ? update.janela : j,
      )
    : [...atual.janelas, update.janela].sort((a, b) =>
        a.janelaInicio.localeCompare(b.janelaInicio),
      )
  return {
    ...atual,
    acumulado: update.acumulado,
    janelas,
  }
}

export interface WsSubscriptionOptions {
  baseUrl?: string
  createSocket?: (url: string) => WebSocket
}

/**
 * Opens a WebSocket subscription for live metric updates of an organizer's event (US-43.3).
 * Returns a cleanup function that closes the socket.
 */
export function conectarMetricasWebSocket(
  eventoId: string,
  accessToken: string,
  callbacks: {
    onUpdate: (update: AtualizacaoMetrica) => void
    onStatus?: (status: EstadoConexaoWs) => void
  },
  options: WsSubscriptionOptions = {},
): () => void {
  const baseHttp = (options.baseUrl ?? BASE_HTTP).replace(/\/+$/, '')
  const baseWs = baseHttp.replace(/^http/i, 'ws')
  const url =
    `${baseWs}/api/telemetria/organizador/eventos/${encodeURIComponent(eventoId)}/ws` +
    `?access_token=${encodeURIComponent(accessToken)}`

  const factory =
    options.createSocket ??
    (typeof WebSocket !== 'undefined' ? (u: string) => new WebSocket(u) : null)

  if (!factory) {
    callbacks.onStatus?.('desconectado')
    return () => {}
  }

  callbacks.onStatus?.('conectando')
  let active = true
  let socket: WebSocket | null = null
  try {
    socket = factory(url)
  } catch {
    callbacks.onStatus?.('desconectado')
    return () => {}
  }

  socket.onopen = () => {
    if (active) {
      callbacks.onStatus?.('conectado')
    }
  }
  socket.onmessage = (event: MessageEvent) => {
    if (!active || typeof event.data !== 'string') {
      return
    }
    try {
      const parsed = JSON.parse(event.data) as AtualizacaoMetrica
      callbacks.onUpdate(parsed)
    } catch {
      // Ignore malformed messages without disrupting the dashboard.
    }
  }
  socket.onerror = () => {
    if (active) {
      callbacks.onStatus?.('desconectado')
    }
  }
  socket.onclose = () => {
    if (active) {
      callbacks.onStatus?.('desconectado')
    }
  }

  return () => {
    active = false
    if (socket && (socket.readyState === 0 || socket.readyState === 1)) {
      socket.close()
    }
  }
}
