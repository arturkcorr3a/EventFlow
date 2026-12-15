package br.pucrs.eventflow.telemetria.application;

import br.pucrs.eventflow.telemetria.domain.AtualizacaoMetrica;
import br.pucrs.eventflow.telemetria.domain.EventoNavegacao;
import br.pucrs.eventflow.telemetria.domain.EventoReserva;
import br.pucrs.eventflow.telemetria.domain.IncrementoMetrica;
import br.pucrs.eventflow.telemetria.domain.IngressosEmitidos;
import br.pucrs.eventflow.telemetria.domain.ItemPedidoPago;
import br.pucrs.eventflow.telemetria.domain.JanelaMetrica;
import br.pucrs.eventflow.telemetria.domain.MetricaJanela;
import br.pucrs.eventflow.telemetria.domain.MetricasAcumuladas;
import br.pucrs.eventflow.telemetria.domain.PedidoPago;
import br.pucrs.eventflow.telemetria.domain.TipoNavegacao;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Continuous 1-minute window aggregator hooked into {@link IngestaoEventosService}'s ACID
 * transaction (US-42.2, US-42.3). Uses event time for window bucketing and broadcasts snapshots
 * strictly after commit.
 */
@Service
public class AgregadorMetricasService implements ManipuladorEventoDominio {

  private static final Logger log = LoggerFactory.getLogger(AgregadorMetricasService.class);

  private final MetricasRepository repositorio;
  private final List<PublicadorAtualizacaoMetrica> publicadores;

  /** Creates the continuous metrics aggregator. */
  public AgregadorMetricasService(
      MetricasRepository repositorio, List<PublicadorAtualizacaoMetrica> publicadores) {
    this.repositorio = repositorio;
    this.publicadores = List.copyOf(publicadores);
  }

  @Override
  public void aoRegistrarNavegacao(EventoNavegacao evento) {
    if (evento.tipo() != TipoNavegacao.VISUALIZACAO_EVENTO) {
      return;
    }
    Instant janela = JanelaMetrica.de(evento.ocorridoEm()).inicio();
    repositorio.incrementarJanela(evento.eventoId(), janela, IncrementoMetrica.visita());
    notificarAposCommit(evento.eventoId(), janela);
  }

  @Override
  public void aoAlterarReserva(EventoReserva evento) {
    Instant instante;
    IncrementoMetrica delta;
    switch (evento.estado()) {
      case ATIVA -> {
        instante = evento.criadaEm();
        delta = IncrementoMetrica.reservaCriada();
      }
      case EXPIRADA -> {
        instante = evento.encerradaEm() != null ? evento.encerradaEm() : evento.expiraEm();
        delta = IncrementoMetrica.reservaExpirada();
      }
      case CANCELADA -> {
        instante = evento.encerradaEm() != null ? evento.encerradaEm() : evento.criadaEm();
        delta = IncrementoMetrica.reservaCancelada();
      }
      default -> throw new IllegalStateException("Unexpected state: " + evento.estado());
    }
    Instant janela = JanelaMetrica.de(instante).inicio();
    repositorio.incrementarJanela(evento.eventoId(), janela, delta);
    notificarAposCommit(evento.eventoId(), janela);
  }

  @Override
  public void aoPagarPedido(PedidoPago evento) {
    Instant janela = JanelaMetrica.de(evento.pagoEm()).inicio();
    repositorio.incrementarJanela(
        evento.eventoId(), janela, IncrementoMetrica.pedidoPago(evento.valorTotal()));

    Map<UUID, Integer> porSetor = new LinkedHashMap<>();
    for (ItemPedidoPago item : evento.itens()) {
      porSetor.merge(item.setorId(), 1, Integer::sum);
    }
    for (Map.Entry<UUID, Integer> entry : porSetor.entrySet()) {
      repositorio.incrementarSetor(evento.eventoId(), entry.getKey(), janela, entry.getValue());
    }
    notificarAposCommit(evento.eventoId(), janela);
  }

  @Override
  public void aoEmitirIngressos(IngressosEmitidos evento) {
    Instant janela = JanelaMetrica.de(evento.emitidoEm()).inicio();
    repositorio.incrementarJanela(
        evento.eventoId(), janela, IncrementoMetrica.ingressosEmitidos(evento.ingressos().size()));
    notificarAposCommit(evento.eventoId(), janela);
  }

  /** Returns the accumulated totals, conversion and sector occupancy for an event. */
  public MetricasAcumuladas consultarAcumulado(UUID eventoId) {
    return MetricasAcumuladas.de(
        eventoId,
        repositorio.listarJanelas(eventoId, null, null),
        repositorio.listarOcupacaoSetores(eventoId));
  }

  /** Returns the 1-minute historical window series for an event. */
  public List<MetricaJanela> consultarHistorico(UUID eventoId, Instant de, Instant ate) {
    return repositorio.listarJanelas(eventoId, de, ate);
  }

  private void notificarAposCommit(UUID eventoId, Instant janelaInicio) {
    if (publicadores.isEmpty()) {
      return;
    }
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(
          new TransactionSynchronization() {
            @Override
            public void afterCommit() {
              publicarSnapshot(eventoId, janelaInicio);
            }
          });
    } else {
      publicarSnapshot(eventoId, janelaInicio);
    }
  }

  private void publicarSnapshot(UUID eventoId, Instant janelaInicio) {
    repositorio
        .buscarJanela(eventoId, janelaInicio)
        .ifPresent(
            janela -> {
              MetricasAcumuladas acumulado = consultarAcumulado(eventoId);
              AtualizacaoMetrica atualizacao =
                  new AtualizacaoMetrica(eventoId, janelaInicio, janela, acumulado);
              for (PublicadorAtualizacaoMetrica publicador : publicadores) {
                try {
                  publicador.publicar(atualizacao);
                } catch (RuntimeException error) {
                  log.warn(
                      "Failed to broadcast metric update for event {}: {}",
                      eventoId,
                      error.getMessage());
                }
              }
            });
  }
}
