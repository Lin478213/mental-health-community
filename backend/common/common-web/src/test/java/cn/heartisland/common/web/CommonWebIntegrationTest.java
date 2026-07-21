package cn.heartisland.common.web;

import cn.heartisland.common.core.error.ErrorCode;
import cn.heartisland.common.core.page.SortDirection;
import cn.heartisland.common.core.trace.TraceContextView;
import cn.heartisland.common.core.trace.TraceId;
import cn.heartisland.common.web.config.CommonWebProperties;
import cn.heartisland.common.web.error.BusinessException;
import cn.heartisland.common.web.error.RateLimitedException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.models.OpenAPI;
import jakarta.servlet.MultipartConfigElement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(
        classes = CommonWebIntegrationTest.TestApplication.class,
        properties = {
                "spring.autoconfigure.exclude=cn.heartisland.common.log.config.CommonLogAutoConfiguration",
                "heart-island.web.allowed-origins[0]=https://client.example",
                "heart-island.web.max-request-body-size=96MB"
        }
)
@AutoConfigureMockMvc
@Import(CommonWebIntegrationTest.WebTestConfiguration.class)
class CommonWebIntegrationTest {

    private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private OpenAPI openApi;

    @Autowired
    private CommonWebProperties properties;

    @Autowired
    private MultipartConfigElement multipartConfigElement;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void validationErrorsUseCanonicalEnvelopeAndTraceHeader() throws Exception {
        mockMvc.perform(post("/test/validation")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("X-Trace-Id", TRACE_ID))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.code").value("COMMON-400-001"))
                .andExpect(jsonPath("$.message").value("请求参数不正确"))
                .andExpect(jsonPath("$.data").doesNotExist())
                .andExpect(jsonPath("$.traceId").value(TRACE_ID));
    }

    @Test
    void domainStatusIsParsedFromStableErrorCodeWithoutLeakingDetails() throws Exception {
        mockMvc.perform(get("/test/business"))
                .andExpect(status().isConflict())
                .andExpect(header().string("X-Trace-Id", TRACE_ID))
                .andExpect(jsonPath("$.code").value("COUNSELING-409-001"))
                .andExpect(jsonPath("$.message").value("时间槽已被占用"))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("secret appointment SQL")
                )));
    }

    @Test
    void unexpectedFailuresAndMissingResourcesStaySanitized() throws Exception {
        mockMvc.perform(get("/test/unexpected"))
                .andExpect(status().isInternalServerError())
                .andExpect(header().string("X-Trace-Id", TRACE_ID))
                .andExpect(jsonPath("$.code").value("COMMON-500-001"))
                .andExpect(content().string(org.hamcrest.Matchers.not(
                        org.hamcrest.Matchers.containsString("C:\\secrets\\master.key")
                )));

        mockMvc.perform(get("/does-not-exist"))
                .andExpect(status().isNotFound())
                .andExpect(header().string("X-Trace-Id", TRACE_ID))
                .andExpect(jsonPath("$.code").value("COMMON-404-001"));
    }

    @Test
    void rateLimitIncludesRetryAfterAndCanonicalBody() throws Exception {
        mockMvc.perform(get("/test/rate-limit"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "7"))
                .andExpect(header().string("X-Trace-Id", TRACE_ID))
                .andExpect(jsonPath("$.code").value("COMMON-429-001"));
    }

    @Test
    void corsAllowsConfiguredOriginAndRejectsUnknownOrigin() throws Exception {
        mockMvc.perform(options("/test/validation")
                        .header("Origin", "https://client.example")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "X-Reauth-Token"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "https://client.example"))
                .andExpect(header().string("Access-Control-Allow-Credentials", "true"))
                .andExpect(header().string("Access-Control-Allow-Headers",
                        org.hamcrest.Matchers.containsStringIgnoringCase("X-Reauth-Token")));

        mockMvc.perform(options("/test/validation")
                        .header("Origin", "https://untrusted.example")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }

    @Test
    void autoConfigurationPublishesOpenApiPaginationEnumsAndRequestSizeContracts() throws Exception {
        assertThat(openApi.getComponents().getSecuritySchemes()).containsKey("bearer-jwt");
        assertThat(openApi.getComponents().getSchemas()).containsKeys("ApiResponse", "PageResponse");
        assertThat(openApi.getComponents().getSchemas().get("ApiResponse").getRequired())
                .containsExactly("code", "message", "data", "traceId", "timestamp");
        assertThat(openApi.getComponents().getSchemas().get("PageResponse").getRequired())
                .containsExactly("items", "page", "size", "totalElements", "totalPages");
        assertThat(objectMapper.writeValueAsString(SortDirection.ASC)).isEqualTo("\"ASC\"");
        assertThat(objectMapper.readValue("\"DESC\"", SortDirection.class)).isEqualTo(SortDirection.DESC);
        assertThat(properties.getMaxRequestBodySize().toMegabytes()).isEqualTo(96);
        assertThat(multipartConfigElement.getMaxRequestSize()).isEqualTo(96L * 1024 * 1024);
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class TestApplication {
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class WebTestConfiguration {
        @Bean
        TraceContextView fixedTraceContextView() {
            return () -> Optional.of(TraceId.of(TRACE_ID));
        }

        @Bean
        TestController testController() {
            return new TestController();
        }
    }

    @RestController
    static class TestController {
        @PostMapping("/test/validation")
        void validate(@Valid @RequestBody TestRequest request) {
        }

        @GetMapping("/test/business")
        void business() {
            throw new BusinessException(TestErrorCode.APPOINTMENT_CONFLICT, "secret appointment SQL");
        }

        @GetMapping("/test/unexpected")
        void unexpected() {
            throw new RuntimeException("C:\\secrets\\master.key");
        }

        @GetMapping("/test/rate-limit")
        void rateLimit() {
            throw new RateLimitedException(7);
        }
    }

    record TestRequest(@NotBlank String name) {
    }

    enum TestErrorCode implements ErrorCode {
        APPOINTMENT_CONFLICT("COUNSELING-409-001", "时间槽已被占用");

        private final String code;
        private final String message;

        TestErrorCode(String code, String message) {
            this.code = code;
            this.message = message;
        }

        @Override
        public String code() {
            return code;
        }

        @Override
        public String message() {
            return message;
        }
    }
}
