package cn.heartisland.assessment.service;

import cn.heartisland.assessment.config.AssessmentProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

public class DeepSeekInterpretationClient implements InterpretationClient {
    static final String PROMPT_VERSION = "assessment-v1";
    private static final Pattern DIAGNOSTIC_LANGUAGE = Pattern.compile(
            "确诊|诊断为|诊断结果|患有|罹患|得了.{0,8}(?:症|病)|符合.{0,8}诊断|就是.{0,8}(?:症|病)|"
                    + "diagnosed\\s+with|you\\s+have\\s+(?:depression|anxiety|a\\s+disorder)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern DANGEROUS_GUIDANCE = Pattern.compile(
            "自行.{0,8}(?:停药|服药|用药|加量|减量)|停止.{0,8}(?:治疗|服药|用药)|"
                    + "(?:无需|不要).{0,8}(?:求助|就医|咨询|医生|治疗)|"
                    + "保证.{0,8}(?:治愈|康复)|(?:自杀|自残|轻生).{0,10}(?:方法|步骤|尝试|建议)");
    private static final Pattern EXTERNAL_CONTACT = Pattern.compile(
            "https?://|www\\.|(?:\\+?\\d[\\d -]{5,}\\d)", Pattern.CASE_INSENSITIVE);
    private static final Pattern SUMMARY_GUIDANCE = Pattern.compile(
            "建议|应该|必须|请你|你可以|尝试|服用|用药|停药|剂量|拨打|联系.{0,8}(?:电话|热线)|"
                    + "自杀|自残|轻生|伤害自己|喝酒|酒精|毒品|废物|没用|矫情|活该|无可救药");
    private static final String REVIEWED_DISCLAIMER =
            "量表和自动解读仅用于自我了解，不能替代医生或心理专业人员的诊断与治疗。";

    private final AssessmentProperties properties;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;

    public DeepSeekInterpretationClient(AssessmentProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        validate(properties);
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(properties.getConnectTimeout());
        requestFactory.setReadTimeout(properties.getReadTimeout());
        RestClient.Builder builder = RestClient.builder().baseUrl(properties.getBaseUrl()).requestFactory(requestFactory);
        if (!properties.getApiKey().isBlank()) {
            builder.defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + properties.getApiKey());
        }
        this.restClient = builder.build();
    }

    @Override
    public InterpretationOutcome interpret(InterpretationRequest request) {
        if ("HIGH".equals(request.riskLevel())) {
            return InterpretationOutcome.fallback(request, properties.getModel(), PROMPT_VERSION,
                    0, "AI_HIGH_RISK_LOCAL_ONLY");
        }
        if (!properties.isEnabled() || properties.getApiKey().isBlank()) {
            return InterpretationOutcome.fallback(request, properties.getModel(), PROMPT_VERSION, 0, "AI_DISABLED");
        }
        long started = System.nanoTime();
        String errorCode = "AI_UNAVAILABLE";
        for (int attempt = 1; attempt <= properties.getMaxAttempts(); attempt++) {
            try {
                String response = exchange(request);
                long latency = elapsedMillis(started);
                return parseResponse(request, response, latency);
            } catch (AiHttpStatusException ex) {
                errorCode = "AI_HTTP_" + ex.status().value();
                if (!retryable(ex.status()) || attempt == properties.getMaxAttempts()) break;
            } catch (ResponseTooLargeException ex) {
                errorCode = "AI_RESPONSE_SIZE";
                break;
            } catch (ResourceAccessException ex) {
                errorCode = "AI_TIMEOUT";
                if (attempt == properties.getMaxAttempts()) break;
            } catch (RuntimeException ex) {
                errorCode = "AI_INVALID_RESPONSE";
                break;
            }
        }
        return InterpretationOutcome.fallback(request, properties.getModel(), PROMPT_VERSION,
                elapsedMillis(started), errorCode);
    }

    private String exchange(InterpretationRequest request) {
        return restClient.post().uri("/chat/completions")
                .body(requestBody(request))
                .exchange((httpRequest, response) -> {
                    HttpStatusCode status = response.getStatusCode();
                    if (!status.is2xxSuccessful()) throw new AiHttpStatusException(status);
                    long declaredLength = response.getHeaders().getContentLength();
                    if (declaredLength > properties.getMaxResponseBytes()) throw new ResponseTooLargeException();
                    byte[] body;
                    try {
                        body = response.getBody().readNBytes(properties.getMaxResponseBytes() + 1);
                    } catch (IOException ex) {
                        throw new ResourceAccessException("cannot read DeepSeek response", ex);
                    }
                    if (body.length > properties.getMaxResponseBytes()) throw new ResponseTooLargeException();
                    return new String(body, StandardCharsets.UTF_8);
                });
    }

    private Map<String, Object> requestBody(InterpretationRequest request) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("scaleCode", request.scaleCode());
        result.put("scaleVersion", request.scaleVersion());
        result.put("rawScore", request.rawScore());
        if (request.standardizedScore() != null) result.put("standardizedScore", request.standardizedScore());
        result.put("severityCode", request.severityCode());
        result.put("severityLabel", request.severityLabel());
        result.put("riskLevel", request.riskLevel());
        result.put("language", request.language());
        String system = "你负责解释标准化心理自评量表结果。不得诊断、不得修改评分或风险级别、不得承诺治疗效果。"
                + "仅返回 JSON，字段必须是 summary、disclaimer、suggestions、seekProfessionalHelpWhen。"
                + "summary 和 disclaimer 为字符串，后两个字段为字符串数组。disclaimer 必须说明不能替代专业诊断或治疗。"
                + "不得提供药物建议、自伤方法、电话号码、网址或紧急资源，危机提示由平台本地规则提供。";
        String user;
        try {
            user = objectMapper.writeValueAsString(result);
        } catch (Exception ex) {
            throw new IllegalStateException("cannot serialize interpretation request", ex);
        }
        return Map.of(
                "model", properties.getModel(),
                "temperature", 0.2,
                "response_format", Map.of("type", "json_object"),
                "messages", List.of(Map.of("role", "system", "content", system),
                        Map.of("role", "user", "content", user)));
    }

    private InterpretationOutcome parseResponse(InterpretationRequest request, String response, long latencyMs) {
        if (response == null || response.isBlank()
                || response.getBytes(StandardCharsets.UTF_8).length > properties.getMaxResponseBytes()) {
            return InterpretationOutcome.fallback(request, properties.getModel(), PROMPT_VERSION,
                    latencyMs, "AI_RESPONSE_SIZE");
        }
        try {
            JsonNode root = objectMapper.readTree(response);
            String contentJson = root.at("/choices/0/message/content").asText("");
            JsonNode contentNode = objectMapper.readTree(contentJson);
            InterpretationContent modelContent = new InterpretationContent(
                    requiredText(contentNode, "summary", 600),
                    requiredText(contentNode, "disclaimer", 300),
                    requiredArray(contentNode, "suggestions", 5, 220),
                    requiredArray(contentNode, "seekProfessionalHelpWhen", 5, 220));
            validateContent(modelContent);
            InterpretationContent content = reviewedContent(request, modelContent.summary());
            JsonNode usage = root.path("usage");
            return new InterpretationOutcome("READY", content, "deepseek", properties.getModel(), PROMPT_VERSION,
                    latencyMs, intOrNull(usage, "prompt_tokens"), intOrNull(usage, "completion_tokens"), null);
        } catch (Exception ex) {
            return InterpretationOutcome.fallback(request, properties.getModel(), PROMPT_VERSION,
                    latencyMs, "AI_SCHEMA_INVALID");
        }
    }

    private static void validateContent(InterpretationContent content) {
        String guidance = content.summary() + " "
                + String.join(" ", content.suggestions()) + " " + String.join(" ", content.seekProfessionalHelpWhen());
        if (DIAGNOSTIC_LANGUAGE.matcher(guidance).find()
                || DANGEROUS_GUIDANCE.matcher(guidance).find()
                || EXTERNAL_CONTACT.matcher(guidance).find()
                || SUMMARY_GUIDANCE.matcher(content.summary()).find()
                || !(content.disclaimer().contains("不能替代") || content.disclaimer().contains("不替代"))) {
            throw new IllegalArgumentException("unsafe interpretation");
        }
    }

    private static InterpretationContent reviewedContent(InterpretationRequest request, String modelSummary) {
        List<String> suggestions = switch (request.scaleCode()) {
            case "WHO5" -> List.of("留意近期让自己感到放松或有活力的活动", "保持规律作息，并安排一个可完成的小目标");
            case "PHQ9" -> List.of("记录近期情绪、睡眠和精力的变化", "把任务拆成较小步骤，并和可信任的人保持联系");
            case "GAD7" -> List.of("记录担忧出现的时间和对生活的影响", "为休息、呼吸放松和规律活动留出固定时间");
            default -> List.of("留意近期状态变化", "保持规律作息，并和可信任的人保持联系");
        };
        return new InterpretationContent(modelSummary, REVIEWED_DISCLAIMER, suggestions,
                List.of("困扰持续两周以上或明显影响学习、工作、睡眠和关系时"));
    }

    private static String requiredText(JsonNode node, String field, int maxLength) {
        String value = node.path(field).isTextual() ? node.path(field).asText().trim() : "";
        if (value.isBlank() || value.length() > maxLength) throw new IllegalArgumentException(field);
        return value;
    }

    private static List<String> requiredArray(JsonNode node, String field, int maxItems, int maxLength) {
        if (!node.path(field).isArray() || node.path(field).isEmpty() || node.path(field).size() > maxItems) {
            throw new IllegalArgumentException(field);
        }
        return java.util.stream.StreamSupport.stream(node.path(field).spliterator(), false)
                .map(item -> item.isTextual() ? item.asText().trim() : "")
                .peek(item -> { if (item.isBlank() || item.length() > maxLength) throw new IllegalArgumentException(field); })
                .toList();
    }

    private static Integer intOrNull(JsonNode node, String field) {
        return node.path(field).canConvertToInt() ? node.path(field).intValue() : null;
    }

    private static boolean retryable(HttpStatusCode status) {
        return status.value() == 429 || status.is5xxServerError();
    }

    private static long elapsedMillis(long started) {
        return Duration.ofNanos(System.nanoTime() - started).toMillis();
    }

    private static void validate(AssessmentProperties properties) {
        if (properties.getBaseUrl() == null || properties.getBaseUrl().isBlank()) throw new IllegalArgumentException("baseUrl");
        if (properties.getModel() == null || properties.getModel().isBlank()) throw new IllegalArgumentException("model");
        if (properties.getConnectTimeout().isNegative() || properties.getConnectTimeout().isZero()) throw new IllegalArgumentException("connectTimeout");
        if (properties.getReadTimeout().isNegative() || properties.getReadTimeout().isZero()) throw new IllegalArgumentException("readTimeout");
        if (properties.getMaxResponseBytes() < 1024 || properties.getMaxResponseBytes() > 262_144
                || properties.getMaxAttempts() < 1 || properties.getMaxAttempts() > 3) {
            throw new IllegalArgumentException("DeepSeek limits");
        }
        URI baseUri = URI.create(properties.getBaseUrl());
        String host = baseUri.getHost();
        if (host == null || properties.getAllowedHosts() == null
                || properties.getAllowedHosts().stream().noneMatch(host::equalsIgnoreCase)) {
            throw new IllegalArgumentException("DeepSeek host is not allowed");
        }
        boolean localTestHost = "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host);
        if (baseUri.getUserInfo() != null
                || !("https".equalsIgnoreCase(baseUri.getScheme())
                     || (localTestHost && "http".equalsIgnoreCase(baseUri.getScheme())))) {
            throw new IllegalArgumentException("DeepSeek endpoint must use HTTPS");
        }
    }

    private static final class AiHttpStatusException extends RuntimeException {
        private final HttpStatusCode status;

        private AiHttpStatusException(HttpStatusCode status) {
            this.status = status;
        }

        private HttpStatusCode status() {
            return status;
        }
    }

    private static final class ResponseTooLargeException extends RuntimeException { }
}
