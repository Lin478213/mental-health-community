package cn.heartisland.common.web.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

import java.util.List;

/**
 * OpenAPI auto-configuration that registers a {@code Bearer} security scheme matching
 * the JWT authentication transport defined by {@code plan.md} section 6.4 (Access JWT in
 * {@code Authorization: Bearer <token>}).
 *
 * <p>The bean also publishes the canonical {@link cn.heartisland.common.core.response.ApiResponse}
 * shape as a reusable schema named {@code ApiResponse} so business modules can declare
 * {@code $ref: '#/components/schemas/ApiResponse'} without redefining the envelope in
 * each controller. Errors always surface as {@code ApiResponse} with the
 * {@code code/message/traceId/timestamp} pair; {@code data} is null on error responses.
 */
@AutoConfiguration
@ConditionalOnClass(OpenAPI.class)
public class OpenApiAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(OpenAPI.class)
    public OpenAPI heartIslandOpenApi() {
        // The reusable ApiResponse schema communicates the contract: every JSON endpoint
        // returns this envelope. data is left as an open object so business modules wrap
        // their own schema under data.
        Schema<?> apiResponseSchema = new ObjectSchema()
                .addProperty("code", new StringSchema().description("Stable error code, 'OK' on success."))
                .addProperty("message", new StringSchema().description("User-facing message in Simplified Chinese."))
                .addProperty("data", new ObjectSchema()
                        .nullable(true)
                        .description("Response payload, null on errors."))
                .addProperty("traceId", new StringSchema().description("32 lowercase hex characters W3C TraceId."))
                .addProperty("timestamp", new StringSchema().description("ISO-8601 UTC instant."))
                .required(List.of("code", "message", "data", "traceId", "timestamp"))
                .description("统一响应信封；错误响应 data 为 null 并携带稳定 code 与 traceId。");
        Schema<?> pageResponseSchema = new ObjectSchema()
                .addProperty("items", new ArraySchema()
                        .items(new ObjectSchema())
                        .description("当前页数据，元素 schema 由业务接口指定。"))
                .addProperty("page", new IntegerSchema().description("页码，从 1 开始。"))
                .addProperty("size", new IntegerSchema().description("每页数量，范围 1 到 100。"))
                .addProperty("totalElements", new IntegerSchema()
                        .format("int64")
                        .description("满足条件的数据总数。"))
                .addProperty("totalPages", new IntegerSchema().description("总页数，无数据时为 0。"))
                .required(List.of("items", "page", "size", "totalElements", "totalPages"))
                .description("页码分页响应；动态流和消息历史仍应使用业务定义的稳定游标模型。");

        Info info = new Info()
                .title("心岛 (Heart Island) API")
                .version("v1")
                .description("心理健康互助社区后端接口。所有 JSON 接口统一返回 ApiResponse 信封；错误响应在保留 ApiResponse 结构的同时携带稳定错误码与 32 位 TraceId。");
        Components components = new Components()
                .addSchemas("ApiResponse", apiResponseSchema)
                .addSchemas("PageResponse", pageResponseSchema)
                .addSecuritySchemes("bearer-jwt", new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")
                        .description("Access JWT via Authorization: Bearer <token>."));
        return new OpenAPI()
                .info(info)
                .components(components);
    }
}
