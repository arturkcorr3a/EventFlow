import { fireEvent, screen, waitFor } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { createTestAuth } from '../../test/auth'
import { renderApp } from '../../test/render'

const SAMPLE_DASHBOARD = {
  coletadoEm: '2026-12-01T15:00:00Z',
  janelaMinutos: 15,
  fonteDisponivel: true,
  vazaoReqPorSegundo: 2340,
  latenciaP95Ms: 182,
  taxaErrosPercentual: 0.4,
  lagKafkaTotal: 1920,
  outboxPendentes: 38,
  mensagensDlq: 3,
  serieVazao: [
    { instante: '2026-12-01T14:55:00Z', valor: 1800 },
    { instante: '2026-12-01T15:00:00Z', valor: 2340 },
  ],
  serieLatenciaP95Ms: [
    { instante: '2026-12-01T14:55:00Z', valor: 150 },
    { instante: '2026-12-01T15:00:00Z', valor: 182 },
  ],
  servicos: [
    {
      codigo: 'iam',
      nome: 'IAM',
      vazaoReqPorSegundo: 210,
      latenciaP95Ms: 95,
      taxaErrosPercentual: 0.1,
      estado: 'SAUDAVEL',
    },
    {
      codigo: 'checkout',
      nome: 'Checkout',
      vazaoReqPorSegundo: 620,
      latenciaP95Ms: 260,
      taxaErrosPercentual: 1.2,
      estado: 'ATENCAO',
    },
  ],
  lags: [
    {
      topico: 'checkout.pedidos',
      grupoConsumidor: 'emissao',
      lag: 1840,
      tendencia: 'SUBINDO',
    },
  ],
}

describe('OperadorDashboardPage', () => {
  it('renders KPIs, services health table and Kafka lag table on /operador', async () => {
    const auth = createTestAuth({ session: true, roles: ['OPERADOR'] })
    auth.iam.routes['GET /api/telemetria/operador/painel'] = () =>
      new Response(JSON.stringify(SAMPLE_DASHBOARD), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      })

    renderApp('/operador', auth)

    expect(await screen.findByRole('heading', { name: 'Painel do operador' })).toBeInTheDocument()
    expect(await screen.findByText(/2\.340 req\/s/)).toBeInTheDocument()
    expect(screen.getByText('182 ms')).toBeInTheDocument()
    expect(screen.getByText('0,4%')).toBeInTheDocument()
    expect(screen.getByText(/1\.920 msgs/)).toBeInTheDocument()
    expect(screen.getByText('38')).toBeInTheDocument()
    expect(screen.getByText('3')).toBeInTheDocument()
    expect(screen.getByText('Atenção')).toBeInTheDocument()
    expect(screen.getByText(/checkout\.pedidos · emissao/)).toBeInTheDocument()
    expect(screen.getByText('Subindo')).toBeInTheDocument()
  })

  it('allows Admin to access the operational dashboard from /admin', async () => {
    const auth = createTestAuth({ session: true, roles: ['ADMIN'] })
    auth.iam.routes['GET /api/telemetria/admin/painel'] = () =>
      new Response(JSON.stringify(SAMPLE_DASHBOARD), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      })

    renderApp('/admin', auth)

    const link = await screen.findByRole('link', { name: 'Painel operacional' })
    fireEvent.click(link)

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: 'Painel operacional' })).toBeInTheDocument()
      expect(screen.getByText(/2\.340 req\/s/)).toBeInTheDocument()
    })
  })
})
