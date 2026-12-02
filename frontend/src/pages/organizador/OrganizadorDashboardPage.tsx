import { useEffect, useState } from 'react'
import { ApiError } from '../../api/client'
import {
  buscarMetricasEvento,
  conectarMetricasWebSocket,
  listarEventosPainel,
  mesclarAtualizacao,
  type EstadoConexaoWs,
  type EventoPainel,
  type PainelOrganizadorDados,
} from '../../api/painelOrganizador'
import { useAuth } from '../../auth/context'

const reais = new Intl.NumberFormat('pt-BR', { style: 'currency', currency: 'BRL' })
const horaMinuto = new Intl.DateTimeFormat('pt-BR', { hour: '2-digit', minute: '2-digit' })

function formatPercent(ratio: number): string {
  return `${(ratio * 100).toFixed(1).replace('.', ',')}%`
}

/** Real-time sales dashboard for the authenticated Organizador (US-43.2, US-43.3). */
export function OrganizadorDashboardPage() {
  const { user, authRequest } = useAuth()
  const [eventos, setEventos] = useState<EventoPainel[] | null>(null)
  const [eventoSelecionado, setEventoSelecionado] = useState<string>('')
  const [painel, setPainel] = useState<PainelOrganizadorDados | null>(null)
  const [erro, setErro] = useState<string | null>(null)
  const [statusWs, setStatusWs] = useState<EstadoConexaoWs>('desconectado')

  useEffect(() => {
    let active = true
    listarEventosPainel(authRequest).then(
      (lista) => {
        if (!active) {
          return
        }
        setEventos(lista)
        setErro(null)
        if (lista.length > 0) {
          setEventoSelecionado((prev) => prev || lista[0].eventoId)
        }
      },
      (error) => {
        if (!active) {
          return
        }
        setEventos([])
        if (error instanceof ApiError && error.status === 403) {
          setErro('Você não tem permissão de Organizador.')
        } else {
          setErro('Não foi possível carregar os eventos do painel.')
        }
      },
    )
    return () => {
      active = false
    }
  }, [authRequest])

  useEffect(() => {
    if (!eventoSelecionado) {
      return
    }
    let active = true
    buscarMetricasEvento(authRequest, eventoSelecionado).then(
      (dados) => {
        if (!active) {
          return
        }
        setPainel(dados)
        setErro(null)
      },
      (error) => {
        if (!active) {
          return
        }
        setPainel(null)
        if (error instanceof ApiError && error.status === 403) {
          setErro('Você não tem permissão de Organizador.')
        } else {
          setErro('Não foi possível carregar as métricas do evento.')
        }
      },
    )
    return () => {
      active = false
    }
  }, [authRequest, eventoSelecionado])

  useEffect(() => {
    if (!eventoSelecionado || !user?.accessToken) {
      return
    }
    return conectarMetricasWebSocket(eventoSelecionado, user.accessToken, {
      onStatus: setStatusWs,
      onUpdate: (update) => {
        setPainel((atual) => (atual ? mesclarAtualizacao(atual, update) : atual))
      },
    })
  }, [eventoSelecionado, user?.accessToken])

  const painelAtual = painel && painel.eventoId === eventoSelecionado ? painel : null
  const carregandoPainel = eventoSelecionado !== '' && painelAtual === null && erro === null

  const maxVendas = painelAtual
    ? Math.max(1, ...painelAtual.janelas.map((j) => Math.max(j.ingressosVendidos, j.pedidosPagos)))
    : 1

  return (
    <section>
      <div className="dashboard-header">
        <div>
          <h1>Painel do organizador</h1>
          <p className="notice">Acompanhe vendas, receita, conversão e ocupação em tempo real.</p>
        </div>
        {eventoSelecionado && (
          <span
            className={`status-pill status-${statusWs}`}
            aria-label="Estado da conexão em tempo real"
          >
            {statusWs === 'conectado'
              ? 'Ao vivo'
              : statusWs === 'conectando'
                ? 'Conectando…'
                : 'Desconectado'}
          </span>
        )}
      </div>

      {erro && (
        <p role="alert" className="error">
          {erro}
        </p>
      )}

      {eventos === null && !erro && <p className="notice">Carregando…</p>}

      {eventos !== null && eventos.length === 0 && !erro && (
        <p className="notice">Você ainda não possui eventos publicados com métricas.</p>
      )}

      {eventos !== null && eventos.length > 0 && (
        <div className="filters">
          <label>
            Evento
            <select
              aria-label="Evento"
              value={eventoSelecionado}
              onChange={(e) => setEventoSelecionado(e.target.value)}
            >
              {eventos.map((e) => (
                <option key={e.eventoId} value={e.eventoId}>
                  {e.nome}
                </option>
              ))}
            </select>
          </label>
        </div>
      )}

      {carregandoPainel && <p className="notice">Carregando métricas…</p>}

      {painelAtual && (
        <>
          <div className="kpi-grid" aria-label="Indicadores de vendas">
            <article className="kpi-card">
              <span className="kpi-label">Ingressos vendidos</span>
              <strong className="kpi-value">{painelAtual.acumulado.ingressosVendidos}</strong>
            </article>
            <article className="kpi-card">
              <span className="kpi-label">Receita</span>
              <strong className="kpi-value">{reais.format(painelAtual.acumulado.receita)}</strong>
            </article>
            <article className="kpi-card">
              <span className="kpi-label">Conversão visita→compra</span>
              <strong className="kpi-value">
                {formatPercent(painelAtual.acumulado.taxaConversao)}
              </strong>
            </article>
            <article className="kpi-card">
              <span className="kpi-label">Pedidos pagos</span>
              <strong className="kpi-value">{painelAtual.acumulado.pedidosPagos}</strong>
            </article>
            <article className="kpi-card">
              <span className="kpi-label">Visitas</span>
              <strong className="kpi-value">{painelAtual.acumulado.visitas}</strong>
            </article>
            <article className="kpi-card">
              <span className="kpi-label">Reservas (criadas / exp. / canc.)</span>
              <strong className="kpi-value">
                {painelAtual.acumulado.reservasCriadas} / {painelAtual.acumulado.reservasExpiradas}{' '}
                / {painelAtual.acumulado.reservasCanceladas}
              </strong>
            </article>
          </div>

          <section className="dashboard-panel" aria-label="Vendas por minuto">
            <h2>Vendas por minuto</h2>
            {painelAtual.janelas.length === 0 ? (
              <p className="notice">Ainda não há movimentação registrada para este evento.</p>
            ) : (
              <div className="bar-chart" role="list">
                {painelAtual.janelas.map((j) => {
                  const valor = Math.max(j.ingressosVendidos, j.pedidosPagos)
                  const altura = Math.max(8, Math.round((valor / maxVendas) * 100))
                  const rotuloHora = horaMinuto.format(new Date(j.janelaInicio))
                  return (
                    <div
                      key={j.janelaInicio}
                      className="bar-column"
                      role="listitem"
                      aria-label={`${rotuloHora}: ${j.ingressosVendidos} ingressos, ${j.pedidosPagos} pedidos pagos`}
                    >
                      <span className="bar-value">{valor}</span>
                      <div className="bar-fill" style={{ height: `${altura}%` }} />
                      <span className="bar-label">{rotuloHora}</span>
                    </div>
                  )
                })}
              </div>
            )}
          </section>

          <section className="dashboard-panel" aria-label="Ocupação por setor">
            <h2>Ocupação por setor</h2>
            {painelAtual.acumulado.ocupacaoSetores.length === 0 ? (
              <p className="notice">Nenhum setor registrado para este evento.</p>
            ) : (
              <div className="table-wrapper">
                <table className="records">
                  <thead>
                    <tr>
                      <th>Setor</th>
                      <th>Vendidos</th>
                      <th>Capacidade</th>
                      <th>Ocupação</th>
                    </tr>
                  </thead>
                  <tbody>
                    {painelAtual.acumulado.ocupacaoSetores.map((setor) => {
                      const pct = Math.min(100, Math.round(setor.taxaOcupacao * 100))
                      return (
                        <tr key={setor.setorId}>
                          <td>{setor.nome || setor.setorId}</td>
                          <td>{setor.lugaresVendidos}</td>
                          <td>{setor.capacidade}</td>
                          <td>
                            <div className="occupancy-cell">
                              <div className="occupancy-track" aria-hidden="true">
                                <div className="occupancy-bar" style={{ width: `${pct}%` }} />
                              </div>
                              <span>{formatPercent(setor.taxaOcupacao)}</span>
                            </div>
                          </td>
                        </tr>
                      )
                    })}
                  </tbody>
                </table>
              </div>
            )}
          </section>
        </>
      )}
    </section>
  )
}
