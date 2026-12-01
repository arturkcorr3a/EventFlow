package br.pucrs.eventflow.iam.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Request and decisions of the gestao-organizadores spec, at the domain level (design D1). */
class OrganizadorTest {

  private static final UUID USUARIO_ID = UUID.randomUUID();
  private static final Instant SOLICITADO = Instant.parse("2026-11-30T12:00:00Z");
  private static final Instant DECIDIDO = Instant.parse("2026-12-01T09:00:00Z");
  private static final Instant DECIDIDO_DE_NOVO = Instant.parse("2026-12-02T09:00:00Z");

  @Test
  void newRequestIsPendingWithoutDecision() {
    Organizador organizador =
        Organizador.solicitar(
            USUARIO_ID,
            "  Produtora Sul Ltda ",
            "11.222.333/0001-81",
            " ana@example.com ",
            SOLICITADO);

    assertThat(organizador.id()).isNotNull();
    assertThat(organizador.usuarioId()).isEqualTo(USUARIO_ID);
    assertThat(organizador.razaoSocial()).isEqualTo("Produtora Sul Ltda");
    assertThat(organizador.cnpj().value()).isEqualTo("11222333000181");
    assertThat(organizador.contato()).isEqualTo("ana@example.com");
    assertThat(organizador.estado()).isEqualTo(EstadoOrganizador.PENDENTE);
    assertThat(organizador.solicitadoEm()).isEqualTo(SOLICITADO);
    assertThat(organizador.decididoEm()).isNull();
    assertThat(organizador.temPapelOrganizador()).isFalse();
  }

  @Test
  void missingBlankOrLongFieldsAreReportedTogether() {
    String longText = "x".repeat(Organizador.MAX_TEXT_LENGTH + 1);

    assertThatThrownBy(() -> Organizador.solicitar(USUARIO_ID, " ", null, longText, SOLICITADO))
        .isInstanceOfSatisfying(
            SolicitacaoInvalidaException.class,
            e -> assertThat(e.campos()).containsExactly("razaoSocial", "cnpj", "contato"));
  }

  @Test
  void fieldsAtTheLengthLimitAreAccepted() {
    String limit = "x".repeat(Organizador.MAX_TEXT_LENGTH);

    Organizador organizador =
        Organizador.solicitar(USUARIO_ID, limit, "11222333000181", limit, SOLICITADO);

    assertThat(organizador.razaoSocial()).hasSize(Organizador.MAX_TEXT_LENGTH);
  }

  @Test
  void presentButInvalidCnpjIsACnpjError() {
    assertThatThrownBy(
            () ->
                Organizador.solicitar(
                    USUARIO_ID, "Produtora", "11.222.333/0001-82", "contato", SOLICITADO))
        .isInstanceOf(CnpjInvalidoException.class);
  }

  @Test
  void pendingCanBeApproved() {
    Organizador aprovado = pendente().aprovar(DECIDIDO);

    assertThat(aprovado.estado()).isEqualTo(EstadoOrganizador.APROVADO);
    assertThat(aprovado.decididoEm()).isEqualTo(DECIDIDO);
    assertThat(aprovado.solicitadoEm()).isEqualTo(SOLICITADO);
    assertThat(aprovado.temPapelOrganizador()).isTrue();
  }

  @Test
  void pendingCanBeSuspended() {
    Organizador suspenso = pendente().suspender(DECIDIDO);

    assertThat(suspenso.estado()).isEqualTo(EstadoOrganizador.SUSPENSO);
    assertThat(suspenso.decididoEm()).isEqualTo(DECIDIDO);
    assertThat(suspenso.temPapelOrganizador()).isFalse();
  }

  @Test
  void approvedCanBeSuspendedAndApprovedAgain() {
    Organizador suspenso = pendente().aprovar(DECIDIDO).suspender(DECIDIDO_DE_NOVO);
    Organizador reaprovado = suspenso.aprovar(DECIDIDO_DE_NOVO.plusSeconds(60));

    assertThat(suspenso.estado()).isEqualTo(EstadoOrganizador.SUSPENSO);
    assertThat(suspenso.decididoEm()).isEqualTo(DECIDIDO_DE_NOVO);
    assertThat(reaprovado.estado()).isEqualTo(EstadoOrganizador.APROVADO);
    assertThat(reaprovado.decididoEm()).isEqualTo(DECIDIDO_DE_NOVO.plusSeconds(60));
    assertThat(reaprovado.id()).isEqualTo(suspenso.id());
  }

  @Test
  void approvingTwiceIsRefused() {
    Organizador aprovado = pendente().aprovar(DECIDIDO);

    assertThatThrownBy(() -> aprovado.aprovar(DECIDIDO_DE_NOVO))
        .isInstanceOf(TransicaoInvalidaException.class);
  }

  @Test
  void suspendingTwiceIsRefused() {
    Organizador suspenso = pendente().suspender(DECIDIDO);

    assertThatThrownBy(() -> suspenso.suspender(DECIDIDO_DE_NOVO))
        .isInstanceOf(TransicaoInvalidaException.class);
  }

  @Test
  void decidedRequestRequiresDecisionInstant() {
    assertThatThrownBy(
            () ->
                new Organizador(
                    UUID.randomUUID(),
                    USUARIO_ID,
                    "Produtora",
                    new Cnpj("11222333000181"),
                    "contato",
                    EstadoOrganizador.APROVADO,
                    SOLICITADO,
                    null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static Organizador pendente() {
    return Organizador.solicitar(
        USUARIO_ID, "Produtora Sul Ltda", "11222333000181", "ana@example.com", SOLICITADO);
  }
}
