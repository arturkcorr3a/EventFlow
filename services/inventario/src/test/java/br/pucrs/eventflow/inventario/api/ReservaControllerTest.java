package br.pucrs.eventflow.inventario.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.pucrs.eventflow.inventario.application.CancelamentoReservaService;
import br.pucrs.eventflow.inventario.application.EventoNaoEncontradoException;
import br.pucrs.eventflow.inventario.application.NotOwnerException;
import br.pucrs.eventflow.inventario.application.ReservaService;
import br.pucrs.eventflow.inventario.application.ReservationConflictException;
import br.pucrs.eventflow.inventario.application.ReservationRejectedException;
import br.pucrs.eventflow.inventario.config.SecurityConfig;
import br.pucrs.eventflow.inventario.domain.EstadoReserva;
import br.pucrs.eventflow.inventario.domain.Reserva;
import br.pucrs.eventflow.inventario.domain.ReservaEncerradaException;
import br.pucrs.eventflow.inventario.domain.ReservaItem;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Contract of the reservation routes (US-23, design D5): body mapping, status codes and the
 * customer taken from the token. Token validation itself is covered by ReservaIT, with real tokens.
 */
@WebMvcTest(
    controllers = ReservaController.class,
    properties = {
      "KEYCLOAK_ISSUER_URI=http://localhost:8180/realms/eventflow",
      "KEYCLOAK_JWK_SET_URI=http://localhost:8180/realms/eventflow/protocol/openid-connect/certs"
    })
@Import(SecurityConfig.class)
class ReservaControllerTest {

  static final UUID CLIENTE = UUID.randomUUID();
  static final UUID EVENTO = UUID.randomUUID();
  static final UUID ASSENTO = UUID.randomUUID();

  @Autowired private MockMvc mvc;

  @MockitoBean private ReservaService reservaService;

  @MockitoBean private CancelamentoReservaService cancelamentoService;

  @Test
  void ownerCancelsTheReservation() throws Exception {
    Reserva cancelada = reserva().cancel(Instant.parse("2026-12-01T12:05:00Z"));
    when(cancelamentoService.cancel(cancelada.id(), CLIENTE)).thenReturn(cancelada);

    mvc.perform(asCliente(post("/api/inventario/reservas/" + cancelada.id() + "/cancelamento")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.estado").value("CANCELADA"))
        .andExpect(jsonPath("$.encerradaEm").value("2026-12-01T12:05:00Z"));
  }

  @Test
  void closedReservationCannotBeCancelled() throws Exception {
    UUID id = UUID.randomUUID();
    when(cancelamentoService.cancel(id, CLIENTE))
        .thenThrow(new ReservaEncerradaException(id, EstadoReserva.CONFIRMADA));

    mvc.perform(asCliente(post("/api/inventario/reservas/" + id + "/cancelamento")))
        .andExpect(status().isConflict());
  }

  @Test
  void anotherUserCannotCancel() throws Exception {
    when(cancelamentoService.cancel(any(), any())).thenThrow(new NotOwnerException());

    mvc.perform(asCliente(post("/api/inventario/reservas/" + UUID.randomUUID() + "/cancelamento")))
        .andExpect(status().isForbidden());
  }

  @Test
  void cancellingWithoutTokenIsUnauthorized() throws Exception {
    mvc.perform(post("/api/inventario/reservas/" + UUID.randomUUID() + "/cancelamento"))
        .andExpect(status().isUnauthorized());

    verify(cancelamentoService, never()).cancel(any(), any());
  }

  @Test
  void createdReservationIsReturnedWithItsLocation() throws Exception {
    Reserva reserva = reserva();
    when(reservaService.reserve(eq(CLIENTE), any())).thenReturn(reserva);

    mvc.perform(
            asCliente(
                post("/api/inventario/reservas")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
                        {"eventoId":"%s","assentoIds":["%s"]}
                        """
                            .formatted(EVENTO, ASSENTO))))
        .andExpect(status().isCreated())
        .andExpect(header().string("Location", "/api/inventario/reservas/" + reserva.id()))
        .andExpect(jsonPath("$.id").value(reserva.id().toString()))
        .andExpect(jsonPath("$.estado").value("ATIVA"))
        .andExpect(jsonPath("$.criadaEm").value("2026-12-01T12:00:00Z"))
        .andExpect(jsonPath("$.expiraEm").value("2026-12-01T12:10:00Z"))
        .andExpect(jsonPath("$.valorTotal").value(250.0))
        .andExpect(jsonPath("$.itens[0].assentoId").value(ASSENTO.toString()))
        .andExpect(jsonPath("$.itens[0].precoUnitario").value(250.0));
  }

  @Test
  void conflictListsTheUnavailablePlaces() throws Exception {
    UUID setor = UUID.randomUUID();
    when(reservaService.reserve(any(), any()))
        .thenThrow(new ReservationConflictException(List.of(ASSENTO), List.of(setor)));

    mvc.perform(asCliente(postSeat()))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.codigo").value("LUGARES_INDISPONIVEIS"))
        .andExpect(jsonPath("$.assentosEmConflito[0]").value(ASSENTO.toString()))
        .andExpect(jsonPath("$.setoresSemDisponibilidade[0]").value(setor.toString()));
  }

  @Test
  void requestWithoutPlacesIsBadRequest() throws Exception {
    mvc.perform(
            asCliente(
                post("/api/inventario/reservas")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"eventoId\":\"%s\"}".formatted(EVENTO))))
        .andExpect(status().isBadRequest());

    verify(reservaService, never()).reserve(any(), any());
  }

  @Test
  void tooManyPlacesIsBadRequest() throws Exception {
    mvc.perform(
            asCliente(
                post("/api/inventario/reservas")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        "{\"eventoId\":\"%s\",\"pista\":[{\"setorId\":\"%s\",\"quantidade\":%d}]}"
                            .formatted(EVENTO, UUID.randomUUID(), Integer.MAX_VALUE))))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.codigo").value("RESERVA_INVALIDA"));

    verify(reservaService, never()).reserve(any(), any());
  }

  @Test
  void malformedBodyIsBadRequest() throws Exception {
    mvc.perform(
            asCliente(
                post("/api/inventario/reservas")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"eventoId\":\"not-a-uuid\"}")))
        .andExpect(status().isBadRequest());
  }

  @Test
  void eventNotOnSaleIsUnprocessable() throws Exception {
    when(reservaService.reserve(any(), any()))
        .thenThrow(new ReservationRejectedException("the event is not on sale"));

    mvc.perform(asCliente(postSeat())).andExpect(status().isUnprocessableContent());
  }

  @Test
  void missingEventIsNotFound() throws Exception {
    when(reservaService.reserve(any(), any())).thenThrow(new EventoNaoEncontradoException());

    mvc.perform(asCliente(postSeat())).andExpect(status().isNotFound());
  }

  @Test
  void ownerGetsTheReservation() throws Exception {
    Reserva reserva = reserva();
    when(reservaService.find(reserva.id(), CLIENTE)).thenReturn(reserva);

    mvc.perform(asCliente(get("/api/inventario/reservas/" + reserva.id())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.eventoId").value(EVENTO.toString()));
  }

  @Test
  void anotherUserIsForbidden() throws Exception {
    when(reservaService.find(any(), any())).thenThrow(new NotOwnerException());

    mvc.perform(asCliente(get("/api/inventario/reservas/" + UUID.randomUUID())))
        .andExpect(status().isForbidden());
  }

  @Test
  void tokenWithNonUuidSubjectIsUnauthorized() throws Exception {
    mvc.perform(postSeat().with(jwt().jwt(token -> token.subject("service-account-checkout"))))
        .andExpect(status().isUnauthorized());

    verify(reservaService, never()).reserve(any(), any());
  }

  @Test
  void requestWithoutTokenIsUnauthorized() throws Exception {
    mvc.perform(postSeat()).andExpect(status().isUnauthorized());

    verify(reservaService, never()).reserve(any(), any());
  }

  private static MockHttpServletRequestBuilder postSeat() {
    return post("/api/inventario/reservas")
        .contentType(MediaType.APPLICATION_JSON)
        .content("{\"eventoId\":\"%s\",\"assentoIds\":[\"%s\"]}".formatted(EVENTO, ASSENTO));
  }

  private static MockHttpServletRequestBuilder asCliente(MockHttpServletRequestBuilder request) {
    return request.with(jwt().jwt(token -> token.subject(CLIENTE.toString())));
  }

  private static Reserva reserva() {
    return Reserva.create(
        EVENTO,
        CLIENTE,
        List.of(
            new ReservaItem(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                ASSENTO,
                new BigDecimal("250.00"))),
        Instant.parse("2026-12-01T12:00:00Z"));
  }
}
