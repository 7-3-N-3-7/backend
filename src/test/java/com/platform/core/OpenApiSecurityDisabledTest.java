package com.platform.core;

import com.platform.features.i18n.I18nSteps;
import org.junit.jupiter.api.Test;
import org.redisson.spring.starter.RedissonAutoConfigurationV2;
import org.redisson.spring.starter.RedissonAutoConfigurationV4;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.data.mongodb.autoconfigure.DataMongoAutoConfiguration;
import org.springframework.boot.data.mongodb.autoconfigure.DataMongoRepositoriesAutoConfiguration;
import org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration;
import org.springframework.boot.mongodb.autoconfigure.MongoAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.MOCK,
    properties = "app.openapi.public-enabled=false"
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({I18nSteps.I18nMockConfig.class, OpenApiSecurityDisabledTest.MockJwtConfig.class})
@EnableAutoConfiguration(exclude = {
    MongoAutoConfiguration.class,
    DataMongoAutoConfiguration.class,
    DataMongoRepositoriesAutoConfiguration.class,
    RedissonAutoConfigurationV2.class,
    RedissonAutoConfigurationV4.class,
    KafkaAutoConfiguration.class
})
class OpenApiSecurityDisabledTest {

    @TestConfiguration
    static class MockJwtConfig {
        @Bean
        @Primary
        public JwtDecoder disabledOpenApiJwtDecoder() {
            return token -> {
                throw new BadJwtException("Test JwtDecoder");
            };
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Test
    void blocksUnauthenticatedOpenApiDocsWhenPublicEnabledIsFalse() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isUnauthorized());
    }
}
