package br.pucrs.eventflow.iam.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import br.pucrs.eventflow.iam.domain.Sessao;
import br.pucrs.eventflow.iam.domain.TokenSessao;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class SessaoServiceTest {

  private static final String SUB = "f3b1c3d2-0000-4000-8000-000000000001";
  private static final ProviderTokens TOKENS =
      new ProviderTokens(
          "access-1", Duration.ofMinutes(5), "refresh-1", Duration.ofMinutes(30), SUB);
  private static final ProviderTokens RENEWED =
      new ProviderTokens(
          "access-2", Duration.ofMinutes(5), "refresh-2", Duration.ofMinutes(30), SUB);

  private final SessaoRepository repository = mock(SessaoRepository.class);
  private final IdentityProvider provider = mock(IdentityProvider.class);
  private final SessaoService service = new SessaoService(repository, provider);

  @Test
  void startStoresTheRefreshTokenUnderNewToken() {
    when(provider.exchangeCode("code", "verifier", "http://spa/auth/callback")).thenReturn(TOKENS);

    SessaoTokens result = service.start("code", "verifier", "http://spa/auth/callback");

    ArgumentCaptor<Sessao> saved = ArgumentCaptor.forClass(Sessao.class);
    verify(repository).save(eq(result.token()), saved.capture());
    assertThat(saved.getValue()).isEqualTo(new Sessao("refresh-1", SUB, Duration.ofMinutes(30)));
    assertThat(result.accessToken()).isEqualTo("access-1");
    assertThat(result.accessTokenValidity()).isEqualTo(Duration.ofMinutes(5));
    assertThat(result.validade()).isEqualTo(Duration.ofMinutes(30));
  }

  @Test
  void startWithRefusedCodeStoresNothing() {
    when(provider.exchangeCode(anyString(), anyString(), anyString()))
        .thenThrow(new InvalidSessionException("invalid_grant"));

    assertThatThrownBy(() -> service.start("used", "verifier", "http://spa/auth/callback"))
        .isInstanceOf(InvalidSessionException.class);
    verifyNoInteractions(repository);
  }

  @Test
  void renewRotatesTheToken() {
    TokenSessao old = TokenSessao.generate();
    when(repository.take(old))
        .thenReturn(Optional.of(new Sessao("refresh-1", SUB, Duration.ofMinutes(20))));
    when(provider.refresh("refresh-1")).thenReturn(RENEWED);

    SessaoTokens result = service.renew(old);

    assertThat(result.token()).isNotEqualTo(old);
    assertThat(result.accessToken()).isEqualTo("access-2");
    verify(repository).save(result.token(), new Sessao("refresh-2", SUB, Duration.ofMinutes(30)));
    verify(repository, never()).save(eq(old), any());
    verify(repository, never()).saveIfAbsent(any(), any());
  }

  @Test
  void renewWithoutSessionIsInvalid() {
    TokenSessao unknown = TokenSessao.generate();
    when(repository.take(unknown)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.renew(unknown)).isInstanceOf(InvalidSessionException.class);
    verifyNoInteractions(provider);
  }

  @Test
  void renewRefusedByTheProviderIsInvalidAndDropsTheSession() {
    TokenSessao old = TokenSessao.generate();
    when(repository.take(old))
        .thenReturn(Optional.of(new Sessao("refresh-1", SUB, Duration.ofMinutes(20))));
    when(provider.refresh("refresh-1")).thenThrow(new InvalidSessionException("invalid_grant"));

    assertThatThrownBy(() -> service.renew(old)).isInstanceOf(InvalidSessionException.class);
    verify(repository, never()).save(any(), any());
    verify(repository, never()).saveIfAbsent(any(), any());
  }

  @Test
  void renewWithProviderDownPutsTheSessionBack() {
    TokenSessao old = TokenSessao.generate();
    Sessao sessao = new Sessao("refresh-1", SUB, Duration.ofMinutes(20));
    when(repository.take(old)).thenReturn(Optional.of(sessao));
    when(provider.refresh("refresh-1"))
        .thenThrow(new IdentityProviderUnavailableException("down", new RuntimeException()));

    assertThatThrownBy(() -> service.renew(old))
        .isInstanceOf(IdentityProviderUnavailableException.class);
    verify(repository).saveIfAbsent(old, sessao);
    verify(repository, never()).save(any(), any());
  }

  @Test
  void endRemovesTheSessionAndLogsOutInTheProvider() {
    TokenSessao token = TokenSessao.generate();
    when(repository.take(token))
        .thenReturn(Optional.of(new Sessao("refresh-1", SUB, Duration.ofMinutes(20))));

    service.end(token);

    verify(provider).logout("refresh-1");
  }

  @Test
  void endWithoutSessionDoesNotCallTheProvider() {
    TokenSessao token = TokenSessao.generate();
    when(repository.take(token)).thenReturn(Optional.empty());

    service.end(token);

    verifyNoInteractions(provider);
  }

  @Test
  void endIgnoresProviderFailure() {
    TokenSessao token = TokenSessao.generate();
    when(repository.take(token))
        .thenReturn(Optional.of(new Sessao("refresh-1", SUB, Duration.ofMinutes(20))));
    doThrow(new IdentityProviderUnavailableException("down", new RuntimeException()))
        .when(provider)
        .logout("refresh-1");

    service.end(token);

    verify(provider).logout("refresh-1");
  }
}
