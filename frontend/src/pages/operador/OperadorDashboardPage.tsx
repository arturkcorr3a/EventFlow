import { useEffect, useState } from 'react'
import { ApiError } from '../../api/client'
import {
  obterPainelOperacional,
  type EstadoServico,
  type JanelaOperacional,
  type PainelOperacionalDados,
  type PerfilPainelOperacional,
  type PontoSerieOperacional,
  type TendenciaLag,
} from '../../api/painelOperacional'
import { useAuth } from '../../auth/context'

const INTERVALO_ATUALIZACAO_MS = 5000

const INTEIRO_FORMAT = new Intl.NumberFormat('pt-BR', { maximumFractionDigits: 0 })
const DECIMAL_FORMAT = new Intl.NumberFormat('pt-BR', {
  minimumFractionDigits: 1,
  maximumFractionDigits: 1,
})

const ESTADO_LABEL: Record<EstadoServico, string> = {
  SAUDAVEL: 'Saudável',
  ATENCAO: 'Atenção',
  CRITICO: 'Crítico',
  INDISPONIVEL: 'Indisponível',
}

const ESTADO_CLASS: Record<EstadoServico, string> = {
  SAUDAVEL: 'ops-badge--ok',
  ATENCAO: 'ops-badge--warn',
  CRITICO: 'ops-badge--danger',
  INDISPONIVEL: 'ops-badge--muted',
}

const TENDENCIA_LABEL: Record<TendenciaLag, string> = {
  SUBINDO: 'Subindo',
  ESTAVEL: 'Estável',
  CAINDO: 'Caindo',
}

const TENDENCIA_CLASS: Record<TendenciaLag, string> = {
  SUBINDO: 'ops-badge--warn',
  ESTAVEL: 'ops-badge--ok',
  CAINDO: 'ops-badge--ok',
}

function formatarHora(iso: string): string {
  const date = new Date(iso)
  if (Number.isNaN(date.getTime())) return iso
  return date.toLocaleTimeString('pt-BR', { hour: '2-digit', minute: '2-digit' })
}

function formatarVazao(valor: number | null): string {
  if (valor === null) return '—'
  return `${INTEIRO_FORMAT.format(Math.round(valor))} req/s`
}

function formatarLatencia(valor: number | null): string {
  if (valor === null) return '—'
  return `${INTEIRO_FORMAT.format(Math.round(valor))} ms`
}

function formatarPercentual(valor: number): string {
  return `${DECIMAL_FORMAT.format(valor)}%`
}

interface ChartProps {
  titulo: string
  pontos: PontoSerieOperacional[]
  variante?: 'default' | 'amber'
}

function SerieBarras({ titulo, pontos, variante = 'default' }: ChartProps) {
  const maxValor = Math.max(1, ...pontos.map((p) => p.valor))
  return (
    <section className="panel-section">
      <h2>{titulo}</h2>
      {pontos.length === 0 ? (
        <p className="notice">Aguardando amostras na janela selecionada.</p>
      ) : (
        <div className="bar-chart" role="img" aria-label={titulo}>
          {pontos.map((ponto) => {
            const alturaPct = Math.max(6, Math.round((ponto.valor / maxValor) * 100))
            return (
              <div key={ponto.instante} className="bar-column">
                <span className="bar-value">{INTEIRO_FORMAT.format(Math.round(ponto.valor))}</span>
                <div
                  className={`bar-fill ${variante === 'amber' ? 'bar-fill--amber' : ''}`}
                  style={{ height: `${alturaPct}%` }}
                  title={`${formatarHora(ponto.instante)}: ${ponto.valor}`}
                />
                <span className="bar-label">{formatarHora(ponto.instante)}</span>
              </div>
            )
          })}
        </div>
      )}
    </section>
  )
}

/**
 * Operational platform health dashboard (US-44, mockup A-01). Accessible on `/operador`
 * (OPERADOR) and `/admin/operacional` (ADMIN), refreshing automatically every 5 seconds.
 */
export function OperadorDashboardPage({
  perfil = 'operador',
}: {
  perfil?: PerfilPainelOperacional
}) {
  const { authRequest } = useAuth()
  const [janela, setJanela] = useState<JanelaOperacional>(15)
  const [painel, setPainel] = useState<PainelOperacionalDados | null>(null)
  const [erro, setErro] = useState<string | null>(null)
  const [carregado, setCarregado] = useState(false)

  useEffect(() => {
    let ativo = true

    const carregar = () => {
      obterPainelOperacional(authRequest, perfil, janela)
        .then((dados) => {
          if (!ativo) return
          setPainel(dados)
          setErro(null)
          setCarregado(true)
        })
        .catch((err) => {
          if (!ativo) return
          if (err instanceof ApiError && err.status === 403) {
            setErro('Você não tem permissão para acessar o painel operacional.')
          } else {
            setErro('Não foi possível carregar os indicadores operacionais.')
          }
          setCarregado(true)
        })
    }

    carregar()
    const timer = window.setInterval(carregar, INTERVALO_ATUALIZACAO_MS)
    return () => {
      ativo = false
      window.clearInterval(timer)
    }
  }, [authRequest, perfil, janela])

  const lagSubindo = painel?.lags.find((item) => item.tendencia === 'SUBINDO') ?? null

  return (
    <section className="dashboard-page">
      <div className="dashboard-header">
        <div>
          <h1>{perfil === 'admin' ? 'Painel operacional' : 'Painel do operador'}</h1>
          <p className="dashboard-subtitle">Saúde dos serviços em tempo real</p>
        </div>
        <div className="ops-controls">
          <span
            className={`ws-badge ws-badge--${painel?.fonteDisponivel ? 'conectado' : 'desconectado'}`}
            aria-live="polite"
          >
            {painel?.fonteDisponivel ? 'Ao vivo' : 'Fonte indisponível'}
          </span>
          <label htmlFor="janela-operacional">
            Janela
            <select
              id="janela-operacional"
              value={janela}
              onChange={(e) => setJanela(Number(e.target.value) as JanelaOperacional)}
            >
              <option value={15}>Últimos 15 min</option>
              <option value={30}>Últimos 30 min</option>
              <option value={60}>Últimos 60 min</option>
            </select>
          </label>
        </div>
      </div>

      {erro && (
        <p className="error" role="alert">
          {erro}
        </p>
      )}

      {!carregado && <p className="notice">Carregando indicadores operacionais…</p>}

      {painel && (
        <>
          {!painel.fonteDisponivel && (
            <p className="notice">
              Prometheus indisponível no momento. Os indicadores voltarão automaticamente assim que o
              serviço responder.
            </p>
          )}

          <div className="kpi-grid ops-kpi-grid" aria-label="Indicadores operacionais">
            <article className="kpi-card">
              <span className="kpi-label">Vazão das APIs</span>
              <strong className="kpi-value">{formatarVazao(painel.vazaoReqPorSegundo)}</strong>
            </article>
            <article className="kpi-card">
              <span className="kpi-label">Latência p95</span>
              <strong className="kpi-value">{formatarLatencia(painel.latenciaP95Ms)}</strong>
            </article>
            <article className="kpi-card">
              <span className="kpi-label">Taxa de erros</span>
              <strong className="kpi-value">
                {formatarPercentual(painel.taxaErrosPercentual)}
              </strong>
            </article>
            <article className="kpi-card">
              <span className="kpi-label">Lag dos consumidores Kafka</span>
              <strong className="kpi-value">
                {INTEIRO_FORMAT.format(painel.lagKafkaTotal)} msgs
              </strong>
              {lagSubindo && (
                <span className="ops-kpi-hint ops-kpi-hint--warn">
                  subindo em {lagSubindo.grupoConsumidor}
                </span>
              )}
            </article>
            <article className="kpi-card">
              <span className="kpi-label">Linhas pendentes no Outbox</span>
              <strong className="kpi-value">
                {INTEIRO_FORMAT.format(painel.outboxPendentes)}
              </strong>
            </article>
            <article className="kpi-card">
              <span className="kpi-label">Mensagens na DLQ</span>
              <strong className="kpi-value">{INTEIRO_FORMAT.format(painel.mensagensDlq)}</strong>
              {painel.mensagensDlq > 0 && (
                <span className="ops-kpi-hint ops-kpi-hint--danger">verificar DLQ</span>
              )}
            </article>
          </div>

          <div className="ops-charts">
            <SerieBarras titulo="Vazão (req/s)" pontos={painel.serieVazao} />
            <SerieBarras
              titulo="Latência p95 (ms)"
              pontos={painel.serieLatenciaP95Ms}
              variante="amber"
            />
          </div>

          <section className="panel-section">
            <h2>Saúde por serviço</h2>
            <table className="data-table">
              <thead>
                <tr>
                  <th>Serviço</th>
                  <th>Vazão</th>
                  <th>Latência p95</th>
                  <th>Erros</th>
                  <th>Estado</th>
                </tr>
              </thead>
              <tbody>
                {painel.servicos.map((servico) => (
                  <tr key={servico.codigo}>
                    <td>{servico.nome}</td>
                    <td>{formatarVazao(servico.vazaoReqPorSegundo)}</td>
                    <td>{formatarLatencia(servico.latenciaP95Ms)}</td>
                    <td>{formatarPercentual(servico.taxaErrosPercentual)}</td>
                    <td>
                      <span className={`ops-badge ${ESTADO_CLASS[servico.estado]}`}>
                        {ESTADO_LABEL[servico.estado]}
                      </span>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </section>

          <section className="panel-section">
            <h2>Lag por tópico e grupo consumidor</h2>
            {painel.lags.length === 0 ? (
              <p className="notice">Nenhum grupo consumidor reportou lag na janela atual.</p>
            ) : (
              <table className="data-table">
                <thead>
                  <tr>
                    <th>Tópico · Grupo consumidor</th>
                    <th>Lag</th>
                    <th>Tendência</th>
                  </tr>
                </thead>
                <tbody>
                  {painel.lags.map((item) => (
                    <tr key={`${item.topico}-${item.grupoConsumidor}`}>
                      <td>
                        {item.topico} · {item.grupoConsumidor}
                      </td>
                      <td>{INTEIRO_FORMAT.format(item.lag)}</td>
                      <td>
                        <span className={`ops-badge ${TENDENCIA_CLASS[item.tendencia]}`}>
                          {TENDENCIA_LABEL[item.tendencia]}
                        </span>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
          </section>
        </>
      )}
    </section>
  )
}
