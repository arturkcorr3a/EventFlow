import { act, fireEvent, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import * as painelApi from '../../api/painelOrganizador'
import type { AtualizacaoMetrica, PainelOrganizadorDados } from '../../api/painelOrganizador'
import { createTestAuth } from '../../test/auth'
import { renderApp } from '../../test/render'

const EVENTO_1 = '11111111-1111-4111-8111-111111111111'
const EVENTO_2 = '22222222-2222-4222-8222-222222222222'

const DADOS_1: PainelOrganizadorDados = {
  eventoId: EVENTO_1,
  eventoNome: 'Festival de Verão',
  acumulado: {
    visitas: 20,
    ingressosVendidos: 8,
    receita: 1200,
    reservasCriadas: 6,
    reservasExpiradas: 1,
    reservasCanceladas: 0,
    pedidosPagos: 4,
    taxaConversao: 0.2,
    ocupacaoSetores: [
      { setorId: 's1', nome: 'Pista', capacidade: 100, lugaresVendidos: 8, taxaOcupacao: 0.08 },
    ],
  },
  janelas: [
    {
      janelaInicio: '2026-12-01T15:00:00Z',
      visitas: 20,
      ingressosVendidos: 8,
      receita: 1200,
      reservasCriadas: 6,
      reservasExpiradas: 1,
      reservasCanceladas: 0,
      pedidosPagos: 4,
      taxaConversao: 0.2,
    },
  ],
}

const DADOS_2: PainelOrganizadorDados = {
  eventoId: EVENTO_2,
  eventoNome: 'Show Acústico',
  acumulado: {
    visitas: 5,
    ingressosVendidos: 1,
    receita: 90,
    reservasCriadas: 1,
    reservasExpiradas: 0,
    reservasCanceladas: 0,
    pedidosPagos: 1,
    taxaConversao: 0.2,
    ocupacaoSetores: [],
  },
  janelas: [],
}

afterEach(() => {
  vi.restoreAllMocks()
})

describe('OrganizadorDashboardPage', () => {
  it('renders KPIs, per-minute sales chart and sector occupancy and updates live over WebSocket', async () => {
    let onUpdateCb: ((u: AtualizacaoMetrica) => void) | undefined
    let onStatusCb: ((s: painelApi.EstadoConexaoWs) => void) | undefined

    vi.spyOn(painelApi, 'conectarMetricasWebSocket').mockImplementation((_id, _tok, callbacks) => {
      onUpdateCb = callbacks.onUpdate
      onStatusCb = callbacks.onStatus
      callbacks.onStatus?.('conectado')
      return () => {}
    })

    const auth = createTestAuth({ session: true, roles: ['ORGANIZADOR'] })
    auth.iam.routes['GET /api/telemetria/organizador/eventos'] = () =>
      new Response(
        JSON.stringify([
          { eventoId: EVENTO_1, nome: 'Festival de Verão' },
          { eventoId: EVENTO_2, nome: 'Show Acústico' },
        ]),
        { status: 200, headers: { 'Content-Type': 'application/json' } },
      )
    auth.iam.routes[`GET /api/telemetria/organizador/eventos/${EVENTO_1}/metricas`] = () =>
      new Response(JSON.stringify(DADOS_1), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      })
    auth.iam.routes[`GET /api/telemetria/organizador/eventos/${EVENTO_2}/metricas`] = () =>
      new Response(JSON.stringify(DADOS_2), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      })

    renderApp('/organizador', auth)

    expect(await screen.findByText(/R\$\s?1\.200,00/)).toBeInTheDocument()
    expect(screen.getByText('20,0%')).toBeInTheDocument()
    expect(screen.getByText('Pista')).toBeInTheDocument()
    expect(screen.getByText('8,0%')).toBeInTheDocument()
    expect(screen.getByText('Ao vivo')).toBeInTheDocument()

    // Live WebSocket update refreshes KPIs without reload.
    act(() => {
      onStatusCb?.('conectado')
      onUpdateCb?.({
        eventoId: EVENTO_1,
        janelaInicio: '2026-12-01T15:01:00Z',
        janela: {
          janelaInicio: '2026-12-01T15:01:00Z',
          visitas: 5,
          ingressosVendidos: 2,
          receita: 300,
          reservasCriadas: 1,
          reservasExpiradas: 0,
          reservasCanceladas: 0,
          pedidosPagos: 1,
          taxaConversao: 0.2,
        },
        acumulado: {
          ...DADOS_1.acumulado,
          visitas: 25,
          ingressosVendidos: 10,
          receita: 1500,
          pedidosPagos: 5,
          taxaConversao: 0.2,
        },
      })
    })

    expect(screen.getByText(/R\$\s?1\.500,00/)).toBeInTheDocument()

    // Switching the event loads the second event's metrics.
    fireEvent.change(screen.getByLabelText('Evento'), { target: { value: EVENTO_2 } })
    expect(await screen.findByText(/R\$\s?90,00/)).toBeInTheDocument()
  })

  it('shows empty state when the organizer has no published events', async () => {
    const auth = createTestAuth({ session: true, roles: ['ORGANIZADOR'] })
    auth.iam.routes['GET /api/telemetria/organizador/eventos'] = () =>
      new Response(JSON.stringify([]), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      })

    renderApp('/organizador', auth)

    expect(
      await screen.findByText('Você ainda não possui eventos publicados com métricas.'),
    ).toBeInTheDocument()
  })
})
