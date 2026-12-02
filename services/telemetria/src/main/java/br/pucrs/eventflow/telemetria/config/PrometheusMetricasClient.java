package br.pucrs.eventflow.telemetria.config;

import br.pucrs.eventflow.telemetria.application.ColetorMetricasOperacionais;
import br.pucrs.eventflow.telemetria.domain.EstadoServico;
import br.pucrs.eventflow.telemetria.domain.LagConsumidor;
import br.pucrs.eventflow.telemetria.domain.PainelOperacional;
import br.pucrs.eventflow.telemetria.domain.PontoSerieOperacional;
import br.pucrs.eventflow.telemetria.domain.SaudeServico;
import br.pucrs.eventflow.telemetria.domain.TendenciaLag;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Queries the Prometheus HTTP API ({@code /api/v1/query} and {@code /api/v1/query_range}) to build
 * the live operational dashboard snapshot (US-44). Degrades gracefully when Prometheus is offline.
 */
@Component
class PrometheusMetricasClient implements ColetorMetricasOperacionais {

  private static final Logger LOG = LoggerFactory.getLogger(PrometheusMetricasClient.class);
  private static final String SERVICES_REGEX = "iam|inventario|checkout|emissao|telemetria";
  private static final List<ServiceSpec> SERVICOS =
      List.of(
          new ServiceSpec("iam", "IAM"),
          new ServiceSpec("inventario", "Inventário"),
          new ServiceSpec("checkout", "Checkout"),
          new ServiceSpec("emissao", "Emissão"),
          new ServiceSpec("telemetria", "Telemetria"));

  private final RestClient restClient;
  private final JsonMapper jsonMapper;

  PrometheusMetricasClient(
      @Value("${eventflow.telemetria.prometheus.url:http://localhost:9090}") String baseUrl,
      JsonMapper jsonMapper) {
    SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
    factory.setConnectTimeout(2000);
    factory.setReadTimeout(2000);
    this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    this.jsonMapper = jsonMapper;
  }

  @Override
  public PainelOperacional coletar(int janelaMinutos) {
    Instant now = Instant.now();
    try {
      double vazaoTotal =
          scalarQuery(
              "sum(rate(http_server_requests_seconds_count{application=~\""
                  + SERVICES_REGEX
                  + "\"}[1m]))");
      double latenciaP95Total =
          scalarQuery(
              "histogram_quantile(0.95, sum(rate("
                  + "http_server_requests_seconds_bucket{application=~\""
                  + SERVICES_REGEX
                  + "\"}[5m])) by (le)) * 1000");
      double errosTotal =
          scalarQuery(
              "(sum(rate(http_server_requests_seconds_count{application=~\""
                  + SERVICES_REGEX
                  + "\",status=~\"5..\"}[5m])) / clamp_min(sum(rate("
                  + "http_server_requests_seconds_count{application=~\""
                  + SERVICES_REGEX
                  + "\"}[5m])), 1e-9)) * 100");
      long lagTotal = Math.round(scalarQuery("sum(kafka_consumergroup_lag)"));
      long outboxPendentes = Math.round(scalarQuery("sum(eventflow_outbox_pending)"));
      long mensagensDlq =
          Math.round(
              scalarQuery(
                  "sum(kafka_topic_partition_current_offset{topic=~\".*\\\\.DLT\"}"
                      + " - kafka_topic_partition_oldest_offset{topic=~\".*\\\\.DLT\"})"));

      List<PontoSerieOperacional> serieVazao =
          rangeQuery(
              "sum(rate(http_server_requests_seconds_count{application=~\""
                  + SERVICES_REGEX
                  + "\"}[1m]))",
              now,
              janelaMinutos);
      List<PontoSerieOperacional> serieLatencia =
          rangeQuery(
              "histogram_quantile(0.95, sum(rate("
                  + "http_server_requests_seconds_bucket{application=~\""
                  + SERVICES_REGEX
                  + "\"}[5m])) by (le)) * 1000",
              now,
              janelaMinutos);

      List<SaudeServico> servicos = coletarServicos();
      List<LagConsumidor> lags = coletarLags();

      return new PainelOperacional(
          now,
          janelaMinutos,
          true,
          round1(vazaoTotal),
          round1(latenciaP95Total),
          round2(errosTotal),
          Math.max(0L, lagTotal),
          Math.max(0L, outboxPendentes),
          Math.max(0L, mensagensDlq),
          serieVazao,
          serieLatencia,
          servicos,
          lags);
    } catch (RestClientException ex) {
      LOG.warn("Prometheus unreachable while collecting operational metrics: {}", ex.getMessage());
      return PainelOperacional.indisponivel(now, janelaMinutos);
    }
  }

  private List<SaudeServico> coletarServicos() {
    Map<String, Double> upByApp = vectorByLabel("max by (application) (up)", "application");
    Map<String, Double> rateByApp =
        vectorByLabel(
            "sum by (application) (rate(http_server_requests_seconds_count[1m]))", "application");
    Map<String, Double> p95ByApp =
        vectorByLabel(
            "histogram_quantile(0.95, sum by (application, le)"
                + " (rate(http_server_requests_seconds_bucket[5m]))) * 1000",
            "application");
    Map<String, Double> errByApp =
        vectorByLabel(
            "(sum by (application) (rate(http_server_requests_seconds_count{status=~\"5..\"}[5m]))"
                + " / clamp_min(sum by (application)"
                + " (rate(http_server_requests_seconds_count[5m])), 1e-9)) * 100",
            "application");

    List<SaudeServico> list = new ArrayList<>();
    for (ServiceSpec spec : SERVICOS) {
      boolean up = upByApp.getOrDefault(spec.codigo(), 0.0) >= 1.0;
      Double vazao =
          rateByApp.containsKey(spec.codigo()) ? round1(rateByApp.get(spec.codigo())) : null;
      Double p95 = p95ByApp.containsKey(spec.codigo()) ? round1(p95ByApp.get(spec.codigo())) : null;
      double erros = round2(errByApp.getOrDefault(spec.codigo(), 0.0));
      EstadoServico estado = EstadoServico.classificar(up, p95, erros);
      list.add(new SaudeServico(spec.codigo(), spec.nome(), vazao, p95, erros, estado));
    }
    return list;
  }

  private List<LagConsumidor> coletarLags() {
    JsonNode current = queryRaw("sum by (topic, consumergroup) (kafka_consumergroup_lag)");
    JsonNode previous =
        queryRaw("sum by (topic, consumergroup) (kafka_consumergroup_lag offset 1m)");
    Map<String, Long> prevMap = new HashMap<>();
    for (JsonNode item : previous) {
      String key =
          item.path("metric").path("topic").asText("")
              + "|"
              + item.path("metric").path("consumergroup").asText("");
      prevMap.put(key, Math.round(parseSampleValue(item.path("value"))));
    }

    List<LagConsumidor> lags = new ArrayList<>();
    for (JsonNode item : current) {
      String topic = item.path("metric").path("topic").asText("");
      String group = item.path("metric").path("consumergroup").asText("");
      if (topic.isBlank() || group.isBlank()) {
        continue;
      }
      long lagAtual = Math.max(0L, Math.round(parseSampleValue(item.path("value"))));
      long lagAnterior = prevMap.getOrDefault(topic + "|" + group, lagAtual);
      TendenciaLag tendencia = TendenciaLag.classificar(lagAtual, lagAnterior);
      lags.add(new LagConsumidor(topic, group, lagAtual, tendencia));
    }
    lags.sort(Comparator.comparingLong(LagConsumidor::lag).reversed());
    return lags;
  }

  private double scalarQuery(String promQl) {
    JsonNode result = queryRaw(promQl);
    if (!result.isArray() || result.isEmpty()) {
      return 0.0;
    }
    return parseSampleValue(result.get(0).path("value"));
  }

  private Map<String, Double> vectorByLabel(String promQl, String label) {
    JsonNode result = queryRaw(promQl);
    Map<String, Double> map = new HashMap<>();
    for (JsonNode item : result) {
      String key = item.path("metric").path(label).asText("");
      if (!key.isBlank()) {
        double value = parseSampleValue(item.path("value"));
        if (Double.isFinite(value)) {
          map.put(key, value);
        }
      }
    }
    return map;
  }

  private List<PontoSerieOperacional> rangeQuery(String promQl, Instant end, int janelaMinutos) {
    Instant start = end.minusSeconds(janelaMinutos * 60L);
    long stepSeconds = Math.max(60L, (janelaMinutos * 60L) / 15L);
    String body =
        restClient
            .get()
            .uri(
                uriBuilder ->
                    uriBuilder
                        .path("/api/v1/query_range")
                        .queryParam("query", "{q}")
                        .queryParam("start", start.getEpochSecond())
                        .queryParam("end", end.getEpochSecond())
                        .queryParam("step", stepSeconds)
                        .build(promQl))
            .retrieve()
            .body(String.class);

    JsonNode result = parseResultArray(body);
    if (!result.isArray() || result.isEmpty()) {
      return List.of();
    }
    JsonNode values = result.get(0).path("values");
    List<PontoSerieOperacional> points = new ArrayList<>();
    for (JsonNode pair : values) {
      if (pair.isArray() && pair.size() >= 2) {
        long epochSec = Math.round(pair.get(0).asDouble());
        double val = parseNumeric(pair.get(1).asText("0"));
        points.add(new PontoSerieOperacional(Instant.ofEpochSecond(epochSec), round1(val)));
      }
    }
    return points;
  }

  private JsonNode queryRaw(String promQl) {
    String body =
        restClient
            .get()
            .uri(
                uriBuilder ->
                    uriBuilder.path("/api/v1/query").queryParam("query", "{q}").build(promQl))
            .retrieve()
            .body(String.class);
    return parseResultArray(body);
  }

  private JsonNode parseResultArray(String body) {
    if (body == null || body.isBlank()) {
      return jsonMapper.createArrayNode();
    }
    return jsonMapper.readTree(body).path("data").path("result");
  }

  private static double parseSampleValue(JsonNode valuePair) {
    if (valuePair == null || !valuePair.isArray() || valuePair.size() < 2) {
      return 0.0;
    }
    return parseNumeric(valuePair.get(1).asText("0"));
  }

  private static double parseNumeric(String raw) {
    try {
      double parsed = Double.parseDouble(raw);
      return Double.isFinite(parsed) && parsed >= 0.0 ? parsed : 0.0;
    } catch (NumberFormatException ex) {
      return 0.0;
    }
  }

  private static double round1(double value) {
    return Math.round(value * 10.0) / 10.0;
  }

  private static double round2(double value) {
    return Math.round(value * 100.0) / 100.0;
  }

  private record ServiceSpec(String codigo, String nome) {}
}
