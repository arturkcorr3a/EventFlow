package br.pucrs.eventflow.simulador.application;

import br.pucrs.eventflow.simulador.domain.Cobranca;
import java.util.Optional;
import java.util.UUID;

/** Storage of the charges received by the simulator. */
public interface CobrancaRepository {

  /** Stores a charge, replacing one with the same identifier. */
  void save(Cobranca cobranca);

  /** Charge with the given identifier, if any. */
  Optional<Cobranca> findById(UUID transacaoId);
}
