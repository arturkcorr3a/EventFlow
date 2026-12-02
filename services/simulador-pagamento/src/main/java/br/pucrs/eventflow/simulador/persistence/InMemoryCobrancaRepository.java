package br.pucrs.eventflow.simulador.persistence;

import br.pucrs.eventflow.simulador.application.CobrancaRepository;
import br.pucrs.eventflow.simulador.domain.Cobranca;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Repository;

/** Charges kept in memory; a restart discards them (design D2). */
@Repository
public class InMemoryCobrancaRepository implements CobrancaRepository {

  private final Map<UUID, Cobranca> cobrancas = new ConcurrentHashMap<>();

  @Override
  public void save(Cobranca cobranca) {
    cobrancas.put(cobranca.transacaoId(), cobranca);
  }

  @Override
  public Optional<Cobranca> findById(UUID transacaoId) {
    return Optional.ofNullable(cobrancas.get(transacaoId));
  }
}
