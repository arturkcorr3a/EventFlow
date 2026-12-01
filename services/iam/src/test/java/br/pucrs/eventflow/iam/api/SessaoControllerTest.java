package br.pucrs.eventflow.iam.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.pucrs.eventflow.iam.application.IdentityProviderUnavailableException;
import br.pucrs.eventflow.iam.application.InvalidSessionException;
import br.pucrs.eventflow.iam.application.SessaoService;
import br.pucrs.eventflow.iam.application.SessaoTokens;
import br.pucrs.eventflow.iam.config.SecurityConfig;
import br.pucrs.eventflow.iam.domain.TokenSessao;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** Status, body and cookie of the session routes; the use case is a test double. */
@WebMvcTest(
    controllers = SessaoController.class,
    properties = {
      "KEYCLOAK_ISSUER_URI=http://localhost:8180/realms/eventflow",
      "KEYCLOAK_JWK_SET_URI=http://localhost:8180/realms/eventflow/protocol/openid-connect/certs"
    })
// The real security chains: the session routes must work without a bearer token.
@Import({SessaoCookie.class, SecurityConfig.class})
class SessaoControllerTest {

  private static final String START_BODY =
      """
      {"code":"code-1","codeVerifier":"verifier-1",
       "redirectUri":"http://localhost:5173/auth/callback"}
      """;

  @Autowired private MockMvc mvc;

  @MockitoBean private SessaoService sessaoService;

  @Test
  void startAnswersTheAccessTokenAndSetsTheSessionCookie() throws Exception {
    SessaoTokens tokens = tokens();
    when(sessaoService.start("code-1", "verifier-1", "http://localhost:5173/auth/callback"))
        .thenReturn(tokens);

    MvcResult result =
        mvc.perform(
                post("/api/iam/sessao").contentType(MediaType.APPLICATION_JSON).content(START_BODY))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.accessToken").value("access-1"))
            .andExpect(jsonPath("$.expiresIn").value(300))
            .andReturn();

    String cookie = result.getResponse().getHeader(HttpHeaders.SET_COOKIE);
    assertThat(cookie)
        .startsWith("eventflow_sessao=" + tokens.token().value() + ";")
        .contains("Path=/api/iam/sessao")
        .contains("Max-Age=1800")
        .contains("HttpOnly")
        .contains("SameSite=Strict")
        .doesNotContain("Secure");
    assertThat(result.getResponse().getContentAsString())
        .doesNotContain("refresh")
        .doesNotContain(tokens.token().value());
  }

  @Test
  void startWithoutCodeVerifierOrRedirectIsBadRequest() throws Exception {
    for (String body :
        new String[] {
          "{\"codeVerifier\":\"v\",\"redirectUri\":\"http://spa/cb\"}",
          "{\"code\":\"c\",\"redirectUri\":\"http://spa/cb\"}",
          "{\"code\":\"c\",\"codeVerifier\":\"v\"}",
          ""
        }) {
      mvc.perform(post("/api/iam/sessao").contentType(MediaType.APPLICATION_JSON).content(body))
          .andExpect(status().isBadRequest())
          .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
    }
    verifyNoInteractions(sessaoService);
  }

  @Test
  void startWithRefusedCodeIsUnauthorizedWithoutCookie() throws Exception {
    when(sessaoService.start(anyString(), anyString(), anyString()))
        .thenThrow(new InvalidSessionException("invalid_grant"));

    mvc.perform(post("/api/iam/sessao").contentType(MediaType.APPLICATION_JSON).content(START_BODY))
        .andExpect(status().isUnauthorized())
        .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
  }

  @Test
  void startWithProviderDownIsServiceUnavailable() throws Exception {
    when(sessaoService.start(anyString(), anyString(), anyString()))
        .thenThrow(new IdentityProviderUnavailableException("down", null));

    mvc.perform(post("/api/iam/sessao").contentType(MediaType.APPLICATION_JSON).content(START_BODY))
        .andExpect(status().isServiceUnavailable());
  }

  @Test
  void renewReplacesTheCookie() throws Exception {
    SessaoTokens tokens = tokens();
    when(sessaoService.renew(new TokenSessao("old-value"))).thenReturn(tokens);

    mvc.perform(
            post("/api/iam/sessao/renovacao").cookie(new Cookie("eventflow_sessao", "old-value")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.accessToken").value("access-1"))
        .andExpect(
            header()
                .string(
                    HttpHeaders.SET_COOKIE,
                    org.hamcrest.Matchers.startsWith(
                        "eventflow_sessao=" + tokens.token().value() + ";")));
  }

  @Test
  void renewWithoutCookieIsUnauthorizedAndClearsTheCookie() throws Exception {
    mvc.perform(post("/api/iam/sessao/renovacao"))
        .andExpect(status().isUnauthorized())
        .andExpect(header().string(HttpHeaders.SET_COOKIE, clearedCookie()));
    verifyNoInteractions(sessaoService);
  }

  @Test
  void renewOfInvalidSessionIsUnauthorizedAndClearsTheCookie() throws Exception {
    when(sessaoService.renew(any())).thenThrow(new InvalidSessionException("unknown"));

    mvc.perform(post("/api/iam/sessao/renovacao").cookie(new Cookie("eventflow_sessao", "x")))
        .andExpect(status().isUnauthorized())
        .andExpect(header().string(HttpHeaders.SET_COOKIE, clearedCookie()));
  }

  @Test
  void renewWithProviderDownKeepsTheCookie() throws Exception {
    when(sessaoService.renew(any()))
        .thenThrow(new IdentityProviderUnavailableException("down", null));

    mvc.perform(post("/api/iam/sessao/renovacao").cookie(new Cookie("eventflow_sessao", "x")))
        .andExpect(status().isServiceUnavailable())
        .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
  }

  @Test
  void renewNeedsNoBearerTokenAndIgnoresStaleOnes() throws Exception {
    when(sessaoService.renew(any())).thenReturn(tokens());

    mvc.perform(
            post("/api/iam/sessao/renovacao")
                .header(HttpHeaders.AUTHORIZATION, "Bearer expired-or-garbage")
                .cookie(new Cookie("eventflow_sessao", "x")))
        .andExpect(status().isOk());
  }

  @Test
  void logoutEndsTheSessionAndClearsTheCookie() throws Exception {
    mvc.perform(delete("/api/iam/sessao").cookie(new Cookie("eventflow_sessao", "value-1")))
        .andExpect(status().isNoContent())
        .andExpect(header().string(HttpHeaders.SET_COOKIE, clearedCookie()));
    verify(sessaoService).end(new TokenSessao("value-1"));
  }

  @Test
  void logoutWithoutCookieIsNoContent() throws Exception {
    mvc.perform(delete("/api/iam/sessao"))
        .andExpect(status().isNoContent())
        .andExpect(header().string(HttpHeaders.SET_COOKIE, clearedCookie()));
    verify(sessaoService, never()).end(any());
  }

  @Test
  void otherRoutesStillRequireBearerToken() throws Exception {
    mvc.perform(get("/api/iam/me")).andExpect(status().isUnauthorized());
  }

  private static SessaoTokens tokens() {
    return new SessaoTokens(
        TokenSessao.generate(), "access-1", Duration.ofMinutes(5), Duration.ofMinutes(30));
  }

  private static org.hamcrest.Matcher<String> clearedCookie() {
    return org.hamcrest.Matchers.allOf(
        org.hamcrest.Matchers.startsWith("eventflow_sessao=;"),
        org.hamcrest.Matchers.containsString("Max-Age=0"),
        org.hamcrest.Matchers.containsString("Path=/api/iam/sessao"));
  }
}
