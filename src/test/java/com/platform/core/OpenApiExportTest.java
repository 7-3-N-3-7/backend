package com.platform.core;

import com.fasterxml.jackson.core.util.DefaultIndenter;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.platform.features.i18n.I18nSteps;
import org.junit.jupiter.api.Test;
import org.redisson.spring.starter.RedissonAutoConfigurationV2;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.data.mongo.MongoDataAutoConfiguration;
import org.springframework.boot.autoconfigure.data.mongo.MongoRepositoriesAutoConfiguration;
import org.springframework.boot.autoconfigure.kafka.KafkaAutoConfiguration;
import org.springframework.boot.autoconfigure.mongo.MongoAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({I18nSteps.I18nMockConfig.class, OpenApiExportTest.MockJwtConfig.class})
@EnableAutoConfiguration(exclude = {
    MongoAutoConfiguration.class,
    MongoDataAutoConfiguration.class,
    MongoRepositoriesAutoConfiguration.class,
    RedissonAutoConfigurationV2.class,
    KafkaAutoConfiguration.class
})
class OpenApiExportTest {

    @TestConfiguration
    static class MockJwtConfig {
        @Bean
        @Primary
        public JwtDecoder openApiTestJwtDecoder() {
            return token -> {
                throw new BadJwtException("Test JwtDecoder");
            };
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Test
    void exportsDeterministicOpenApiSpecificationAndVerifiesTypedSchemas() throws Exception {
        MvcResult result = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andReturn();

        String rawJson = result.getResponse().getContentAsString(StandardCharsets.UTF_8);

        ObjectMapper mapper = new ObjectMapper()
                .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
        Object parsed = mapper.readValue(rawJson, Object.class);
        DefaultPrettyPrinter printer = new DefaultPrettyPrinter()
                .withObjectIndenter(new DefaultIndenter("  ", "\n"))
                .withArrayIndenter(new DefaultIndenter("  ", "\n"));
        String deterministicJson = mapper.writer(printer).writeValueAsString(parsed)
                .replace("\r\n", "\n") + "\n";

        Path outputDir = Files.exists(Path.of("backend", "pom.xml"))
                ? Path.of("backend", "target", "openapi")
                : Path.of("target", "openapi");
        Files.createDirectories(outputDir);
        Path outputFile = outputDir.resolve("openapi.json");
        Files.writeString(outputFile, deterministicJson, StandardCharsets.UTF_8);

        JsonNode root = mapper.readTree(deterministicJson);
        assertTrue(root.path("openapi").asText().startsWith("3."), "Expected OpenAPI 3.x spec");

        JsonNode paths = root.path("paths");
        for (String expectedPath : List.of(
                "/api/v1/user/profile",
                "/api/v1/management/kpis",
                "/api/v1/psychotraumatology/tests",
                "/api/v1/appointments",
                "/api/v1/journals/client/{clientUuid}",
                "/api/v1/i18n/locales",
                "/api/v1/clinic/directory",
                "/api/v1/finance/vipps/config"
        )) {
            assertTrue(paths.has(expectedPath), "Missing OpenAPI path: " + expectedPath);
        }

        JsonNode schemas = root.path("components").path("schemas");
        for (String expectedSchema : List.of(
                "UserDto",
                "UserProfileDto",
                "ManagementKpiDto",
                "PsychotraumatologyTestDto",
                "AppointmentDto",
                "TimefoldScheduleResponseDto",
                "ClientJournalBundleDto",
                "LocaleSummaryDto",
                "TranslationEntryDto",
                "ClinicDirectoryDto",
                "ClientFinanceOverviewDto",
                "GeneralLedgerSummaryDto",
                "VippsConfigDto",
                "VippsCheckoutReceiptDto"
        )) {
            assertTrue(schemas.has(expectedSchema), "Missing component schema: " + expectedSchema);
        }

        // Verify typed finance/clinic/journal endpoints use $ref schemas rather than untyped Map<String, Object>
        JsonNode overviewSchema = paths.path("/api/v1/clinic/client/{clientUuid}/overview")
                .path("get").path("responses").path("200")
                .path("content").path("*/*").path("schema");
        JsonNode overviewJsonSchema = overviewSchema.isMissingNode()
                ? paths.path("/api/v1/clinic/client/{clientUuid}/overview")
                    .path("get").path("responses").path("200")
                    .path("content").path("application/json").path("schema")
                : overviewSchema;
        assertFalse(overviewJsonSchema.path("$ref").asText("").isBlank(),
                "Expected $ref schema on /api/v1/clinic/client/{clientUuid}/overview");
    }
}
