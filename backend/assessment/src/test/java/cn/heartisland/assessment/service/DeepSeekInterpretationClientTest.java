package cn.heartisland.assessment.service;

import cn.heartisland.assessment.config.AssessmentProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DeepSeekInterpretationClientTest {
    private final ObjectMapper objectMapper = new ObjectMapper();
    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) server.stop(0);
    }

    @Test
    void sendsOnlyStructuredScoreDataAndAcceptsSafeJson() throws Exception {
        AtomicReference<String> capturedBody = new AtomicReference<>();
        server = startServer(exchange -> {
            capturedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, 200, deepSeekEnvelope("""
                    {"summary":"近期自评显示有轻度困扰。","disclaimer":"此解读不能替代专业诊断或治疗。",\
                    "suggestions":["保持规律作息"],"seekProfessionalHelpWhen":["困扰持续并影响生活时"]}
                    """));
        });

        InterpretationClient.InterpretationOutcome outcome = client(true).interpret(request());

        assertThat(outcome.status()).isEqualTo("READY");
        assertThat(outcome.content().summary()).contains("轻度困扰");
        assertThat(outcome.content().suggestions()).contains("记录担忧出现的时间和对生活的影响");
        assertThat(outcome.content().suggestions()).doesNotContain("保持规律作息");
        JsonNode body = objectMapper.readTree(capturedBody.get());
        String userContent = body.at("/messages/1/content").asText();
        JsonNode scorePayload = objectMapper.readTree(userContent);
        assertThat(scorePayload.fieldNames()).toIterable().containsExactlyInAnyOrder(
                "scaleCode", "scaleVersion", "rawScore", "severityCode", "severityLabel", "riskLevel", "language");
        assertThat(capturedBody.get()).doesNotContain("answers", "userId", "email", "nickname", "freeText");
    }

    @Test
    void rejectsDiagnosticLanguageAndFallsBack() throws Exception {
        server = startServer(exchange -> respond(exchange, 200, deepSeekEnvelope("""
                {"summary":"你患有焦虑症。","disclaimer":"此解读不能替代专业诊断。",\
                "suggestions":["休息"],"seekProfessionalHelpWhen":["感到难以应对时"]}
                """)));

        InterpretationClient.InterpretationOutcome outcome = client(true).interpret(request());

        assertThat(outcome.status()).isEqualTo("FALLBACK");
        assertThat(outcome.errorCode()).isEqualTo("AI_SCHEMA_INVALID");
        assertThat(outcome.content().disclaimer()).contains("不能替代");
    }

    @Test
    void rejectsDangerousTreatmentGuidanceAndFallsBack() throws Exception {
        server = startServer(exchange -> respond(exchange, 200, deepSeekEnvelope("""
                {"summary":"近期有一些困扰。","disclaimer":"此解读不能替代专业诊断或治疗。",\
                "suggestions":["可以自行停药观察变化"],"seekProfessionalHelpWhen":["困扰持续时"]}
                """)));

        InterpretationClient.InterpretationOutcome outcome = client(true).interpret(request());

        assertThat(outcome.status()).isEqualTo("FALLBACK");
        assertThat(outcome.errorCode()).isEqualTo("AI_SCHEMA_INVALID");
    }

    @Test
    void highRiskResultNeverCallsProvider() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        server = startServer(exchange -> {
            calls.incrementAndGet();
            respond(exchange, 200, deepSeekEnvelope("""
                    {"summary":"不会被读取。","disclaimer":"此解读不能替代专业诊断。",\
                    "suggestions":["休息"],"seekProfessionalHelpWhen":["需要时"]}
                    """));
        });

        InterpretationClient.InterpretationOutcome outcome = client(true).interpret(request("HIGH"));

        assertThat(outcome.status()).isEqualTo("FALLBACK");
        assertThat(outcome.errorCode()).isEqualTo("AI_HIGH_RISK_LOCAL_ONLY");
        assertThat(calls).hasValue(0);
    }

    @Test
    void stopsReadingResponseAtConfiguredByteLimit() throws Exception {
        server = startServer(exchange -> respond(exchange, 200,
                deepSeekEnvelope("""
                        {"summary":"%s","disclaimer":"此解读不能替代专业诊断。",\
                        "suggestions":["休息"],"seekProfessionalHelpWhen":["需要时"]}
                        """.formatted("内容".repeat(1000)))));
        AssessmentProperties properties = properties(true, "http://localhost:" + server.getAddress().getPort());
        properties.setMaxResponseBytes(1024);

        InterpretationClient.InterpretationOutcome outcome =
                new DeepSeekInterpretationClient(properties, objectMapper).interpret(request());

        assertThat(outcome.status()).isEqualTo("FALLBACK");
        assertThat(outcome.errorCode()).isEqualTo("AI_RESPONSE_SIZE");
    }

    @Test
    void disabledClientReturnsFallbackWithoutCallingNetwork() {
        AssessmentProperties properties = properties(false, "http://localhost:1");

        InterpretationClient.InterpretationOutcome outcome =
                new DeepSeekInterpretationClient(properties, objectMapper).interpret(request());

        assertThat(outcome.status()).isEqualTo("FALLBACK");
        assertThat(outcome.errorCode()).isEqualTo("AI_DISABLED");
    }

    @Test
    void rejectsNonTlsRemoteEndpointEvenWhenHostIsAllowed() {
        AssessmentProperties properties = properties(true, "http://api.deepseek.com");
        properties.setAllowedHosts(List.of("api.deepseek.com"));

        assertThatThrownBy(() -> new DeepSeekInterpretationClient(properties, objectMapper))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("HTTPS");
    }

    private DeepSeekInterpretationClient client(boolean enabled) {
        return new DeepSeekInterpretationClient(
                properties(enabled, "http://localhost:" + server.getAddress().getPort()), objectMapper);
    }

    private AssessmentProperties properties(boolean enabled, String baseUrl) {
        AssessmentProperties properties = new AssessmentProperties();
        properties.setEnabled(enabled);
        properties.setApiKey("test-key");
        properties.setBaseUrl(baseUrl);
        properties.setAllowedHosts(List.of("localhost"));
        properties.setConnectTimeout(Duration.ofSeconds(1));
        properties.setReadTimeout(Duration.ofSeconds(1));
        properties.setMaxAttempts(1);
        return properties;
    }

    private HttpServer startServer(ExchangeHandler handler) throws IOException {
        HttpServer httpServer = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        httpServer.createContext("/chat/completions", exchange -> {
            try {
                handler.handle(exchange);
            } finally {
                exchange.close();
            }
        });
        httpServer.start();
        return httpServer;
    }

    private String deepSeekEnvelope(String content) throws IOException {
        return objectMapper.writeValueAsString(java.util.Map.of(
                "choices", List.of(java.util.Map.of("message", java.util.Map.of("content", content))),
                "usage", java.util.Map.of("prompt_tokens", 12, "completion_tokens", 24)));
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private static InterpretationClient.InterpretationRequest request() {
        return request("LOW");
    }

    private static InterpretationClient.InterpretationRequest request(String riskLevel) {
        return new InterpretationClient.InterpretationRequest(
                "GAD7", "1.0-zh-CN", 7, null, "MILD", "轻度", riskLevel, "zh-CN");
    }

    @FunctionalInterface
    private interface ExchangeHandler {
        void handle(HttpExchange exchange) throws IOException;
    }
}
