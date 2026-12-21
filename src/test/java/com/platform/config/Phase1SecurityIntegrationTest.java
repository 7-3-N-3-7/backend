package com.platform.config;

import com.platform.features.i18n.I18nSteps;
import org.junit.jupiter.api.Test;
import org.redisson.spring.starter.RedissonAutoConfigurationV2;
import org.redisson.spring.starter.RedissonAutoConfigurationV4;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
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
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Instant;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({I18nSteps.I18nMockConfig.class, Phase1SecurityIntegrationTest.MockJwtConfig.class})
@EnableAutoConfiguration(exclude = {
    MongoAutoConfiguration.class,
    DataMongoAutoConfiguration.class,
    DataMongoRepositoriesAutoConfiguration.class,
    RedissonAutoConfigurationV2.class,
    RedissonAutoConfigurationV4.class,
    KafkaAutoConfiguration.class
})
class Phase1SecurityIntegrationTest {

    @TestConfiguration
    static class MockJwtConfig {
        @Bean
        @Primary
        public JwtDecoder phase1SecurityTestJwtDecoder() {
            return token -> {
                throw new BadJwtException("Test JwtDecoder");
            };
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Value("${app.security.bff-hmac-secret}")
    private String bffHmacSecret;

    private MockHttpServletRequestBuilder withSignedBffHeaders(
            MockHttpServletRequestBuilder builder,
            UUID userUuid,
            String username,
            String fullName,
            String email,
            String roles,
            long epochSeconds
    ) {
        String ts = String.valueOf(epochSeconds);
        String canonical = SecurityConfig.buildCanonicalBffPayload(
                userUuid.toString(), username, fullName, email, roles, ts
        );
        String signature = SecurityConfig.computeHmacSha256Hex(bffHmacSecret, canonical);
        return builder
                .header(SecurityConfig.HEADER_USER_UUID, userUuid.toString())
                .header(SecurityConfig.HEADER_USERNAME, username)
                .header(SecurityConfig.HEADER_FULL_NAME, fullName)
                .header(SecurityConfig.HEADER_EMAIL, email)
                .header(SecurityConfig.HEADER_ROLES, roles)
                .header(SecurityConfig.HEADER_TIMESTAMP, ts)
                .header(SecurityConfig.HEADER_SIGNATURE, signature);
    }

    @Test
    void postUsersRejectsClientAndProviderWith403AndAllowsAdminWithoutPasswordField() throws Exception {
        String uniqueSuffix = UUID.randomUUID().toString().substring(0, 8);
        String payload = "{\"username\":\"sec_user_" + uniqueSuffix + "\",\"role\":\"CLIENT\"}";
        long now = Instant.now().getEpochSecond();

        // CLIENT -> 403 Forbidden
        mockMvc.perform(withSignedBffHeaders(
                        post("/api/v1/users").contentType(MediaType.APPLICATION_JSON).content(payload),
                        UUID.randomUUID(), "klient_1", "Klient En", "k1@ex.dk", "client", now))
                .andExpect(status().isForbidden());

        // PROVIDER -> 403 Forbidden
        mockMvc.perform(withSignedBffHeaders(
                        post("/api/v1/users").contentType(MediaType.APPLICATION_JSON).content(payload),
                        UUID.randomUUID(), "terapeut_1", "Terapeut En", "t1@ex.dk", "therapist", now))
                .andExpect(status().isForbidden());

        // ADMIN -> 201 Created without any password field in response
        mockMvc.perform(withSignedBffHeaders(
                        post("/api/v1/users").contentType(MediaType.APPLICATION_JSON).content(payload),
                        UUID.randomUUID(), "admin_1", "Admin En", "a1@ex.dk", "admin", now))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.username").value("sec_user_" + uniqueSuffix))
                .andExpect(jsonPath("$.role").value("CLIENT"))
                .andExpect(content().string(not(containsString("\"password\""))));
    }

    @Test
    void bffHmacFilterRejectsUnsignedForgedAndExpiredHeadersAndAcceptsValidSignature() throws Exception {
        UUID userUuid = UUID.randomUUID();
        long now = Instant.now().getEpochSecond();

        // Unsigned X-Auth-* headers -> 401 RFC 7807
        mockMvc.perform(get("/api/v1/user/profile")
                        .header(SecurityConfig.HEADER_USER_UUID, userUuid.toString())
                        .header(SecurityConfig.HEADER_ROLES, "admin"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));

        // Forged signature -> 401
        mockMvc.perform(get("/api/v1/user/profile")
                        .header(SecurityConfig.HEADER_USER_UUID, userUuid.toString())
                        .header(SecurityConfig.HEADER_USERNAME, "spoof")
                        .header(SecurityConfig.HEADER_ROLES, "admin")
                        .header(SecurityConfig.HEADER_TIMESTAMP, String.valueOf(now))
                        .header(SecurityConfig.HEADER_SIGNATURE, "0000000000000000000000000000000000000000000000000000000000000000"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));

        // Expired timestamp (> 300s skew) -> 401
        mockMvc.perform(withSignedBffHeaders(
                        get("/api/v1/user/profile"),
                        userUuid, "anders", "Anders Sand", "anders@ex.dk", "client", now - 360))
                .andExpect(status().isUnauthorized());

        // Valid HMAC-SHA256 signature -> 200 OK
        mockMvc.perform(withSignedBffHeaders(
                        get("/api/v1/user/profile"),
                        userUuid, "anders", "Anders Sand", "anders@ex.dk", "client", now))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userUuid").value(userUuid.toString()))
                .andExpect(jsonPath("$.email").value("anders@ex.dk"))
                .andExpect(jsonPath("$.primaryRole").value("CLIENT"));
    }
}
