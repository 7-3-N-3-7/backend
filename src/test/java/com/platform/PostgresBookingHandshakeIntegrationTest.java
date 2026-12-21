package com.platform;

import com.platform.config.SecurityConfig;
import com.platform.features.i18n.I18nSteps;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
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
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.TemporalAdjusters;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers(disabledWithoutDocker = true)
@Import({I18nSteps.I18nMockConfig.class, PostgresBookingHandshakeIntegrationTest.MockJwtConfig.class})
@EnableAutoConfiguration(exclude = {
        MongoAutoConfiguration.class,
        DataMongoAutoConfiguration.class,
        DataMongoRepositoriesAutoConfiguration.class,
        RedissonAutoConfigurationV2.class,
        RedissonAutoConfigurationV4.class,
        KafkaAutoConfiguration.class
})
class PostgresBookingHandshakeIntegrationTest {

    @Container
    static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

    @DynamicPropertySource
    static void registerPostgresProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.datasource.driverClassName", () -> "org.postgresql.Driver");
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.properties.hibernate.dialect", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "create");
        registry.add("journal.git.repo-path", () -> "target/test-postgres-journal-repo");
    }

    @TestConfiguration
    static class MockJwtConfig {
        @Bean
        @Primary
        public JwtDecoder postgresTestJwtDecoder() {
            return token -> {
                throw new BadJwtException("Test JwtDecoder");
            };
        }
    }

    @LocalServerPort
    private int port;

    @Autowired
    private DataSource dataSource;

    @Value("${app.security.bff-hmac-secret}")
    private String bffHmacSecret;

    private RequestSpecification signedRequest(
            UUID userUuid,
            String username,
            String fullName,
            String email,
            String roles
    ) {
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String canonical = SecurityConfig.buildCanonicalBffPayload(
                userUuid.toString(), username, fullName, email, roles, ts
        );
        String signature = SecurityConfig.computeHmacSha256Hex(bffHmacSecret, canonical);
        return RestAssured.given()
                .port(port)
                .contentType(ContentType.JSON)
                .header(SecurityConfig.HEADER_USER_UUID, userUuid.toString())
                .header(SecurityConfig.HEADER_USERNAME, username)
                .header(SecurityConfig.HEADER_FULL_NAME, fullName)
                .header(SecurityConfig.HEADER_EMAIL, email)
                .header(SecurityConfig.HEADER_ROLES, roles)
                .header(SecurityConfig.HEADER_TIMESTAMP, ts)
                .header(SecurityConfig.HEADER_SIGNATURE, signature);
    }

    @Test
    void verifiesRealPostgres16MetadataClinicHandshakeGdprAndConcurrentBookingLock() throws Exception {
        // 1. Verify active database connection is genuinely PostgreSQL 16
        try (Connection conn = dataSource.getConnection()) {
            DatabaseMetaData meta = conn.getMetaData();
            String productName = meta.getDatabaseProductName();
            String productVersion = meta.getDatabaseProductVersion();
            assertTrue(productName != null && productName.contains("PostgreSQL"),
                    "Expected PostgreSQL metadata, got: " + productName);
            assertTrue(productVersion != null && productVersion.startsWith("16"),
                    "Expected PostgreSQL 16.x, got: " + productVersion);
        }

        UUID therapistUuid = UUID.randomUUID();
        UUID clientAUuid = UUID.randomUUID();
        UUID clientBUuid = UUID.randomUUID();

        // 2. Onboard clinic & therapist profile in PostgreSQL
        Map<String, Object> onboarding = new LinkedHashMap<>();
        onboarding.put("userUuid", therapistUuid.toString());
        onboarding.put("displayName", "Dr. Freja Lind");
        onboarding.put("cvrNumber", "39847261");
        onboarding.put("organisationName", "Nordic Trauma Clinic PG");
        onboarding.put("address", "Store Kongensgade 55");
        onboarding.put("postalCode", "1264");
        onboarding.put("phoneNumber", "+45 33 11 22 33");
        onboarding.put("email", "freja@nordicpg.dk");
        onboarding.put("iban", "DK5000400440116243");
        onboarding.put("currency", "DKK");
        onboarding.put("biography", "Specialpsykolog i psykotraumatologi");
        onboarding.put("workingHoursJson", "08:00-17:00");

        Response onboardResp = signedRequest(therapistUuid, "freja_pg", "Dr. Freja Lind", "freja@nordicpg.dk", "therapist")
                .body(onboarding)
                .post("/api/v1/clinic/therapist-onboarding");
        assertEquals(200, onboardResp.statusCode(), onboardResp.asString());
        String providerId = onboardResp.jsonPath().getString("id");
        String orgId = onboardResp.jsonPath().getString("organisationId");
        assertNotNull(providerId);
        assertNotNull(orgId);

        // 3. Create clinic service in PostgreSQL
        Map<String, Object> servicePayload = new LinkedHashMap<>();
        servicePayload.put("name", "EMDR Traumeterapi");
        servicePayload.put("description", "60 minutters traumesession");
        servicePayload.put("durationMinutes", 60);
        servicePayload.put("price", 1250.0);
        servicePayload.put("location", "København K");
        servicePayload.put("currency", "DKK");
        servicePayload.put("providerProfileId", providerId);
        servicePayload.put("organisationId", orgId);

        Response serviceResp = signedRequest(therapistUuid, "freja_pg", "Dr. Freja Lind", "freja@nordicpg.dk", "therapist")
                .body(servicePayload)
                .post("/api/v1/clinic/services");
        assertEquals(201, serviceResp.statusCode(), serviceResp.asString());
        String serviceId = serviceResp.jsonPath().getString("id");
        assertNotNull(serviceId);

        // 4. Persist Client A and Client B profiles in PostgreSQL
        Response clientAResp = RestAssured.given()
                .port(port)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "userId", clientAUuid,
                        "fullName", "Anna Klient A",
                        "dateOfBirth", "1991-03-14",
                        "homeAddress", "Nørrebrogade 10",
                        "postalCode", "2200",
                        "phoneNumber", "+45 20 11 11 11",
                        "email", "anna@example.dk"
                ))
                .post("/api/v1/public/client-profile");
        assertEquals(201, clientAResp.statusCode(), clientAResp.asString());

        Response clientBResp = RestAssured.given()
                .port(port)
                .contentType(ContentType.JSON)
                .body(Map.of(
                        "userId", clientBUuid,
                        "fullName", "Bo Klient B",
                        "dateOfBirth", "1988-07-22",
                        "homeAddress", "Vesterbrogade 20",
                        "postalCode", "1620",
                        "phoneNumber", "+45 20 22 22 22",
                        "email", "bo@example.dk"
                ))
                .post("/api/v1/public/client-profile");
        assertEquals(201, clientBResp.statusCode(), clientBResp.asString());

        // 5. Handshake lifecycle PENDING -> ACTIVE + GDPR client filtering against PostgreSQL
        Response pendingHandshake = signedRequest(clientAUuid, "anna_pg", "Anna Klient A", "anna@example.dk", "client")
                .body(Map.of(
                        "clientUuid", clientAUuid,
                        "clientName", "Anna Klient A",
                        "therapistUuid", therapistUuid,
                        "therapistName", "Dr. Freja Lind",
                        "organisationName", "Nordic Trauma Clinic PG",
                        "status", "PENDING"
                ))
                .post("/api/v1/clinic/handshakes");
        assertEquals(201, pendingHandshake.statusCode(), pendingHandshake.asString());
        assertEquals("PENDING", pendingHandshake.jsonPath().getString("status"));
        String handshakeId = pendingHandshake.jsonPath().getString("id");

        // While PENDING, GDPR filter must hide Client A and Client B from therapist
        Response clientsBeforeActive = signedRequest(therapistUuid, "freja_pg", "Dr. Freja Lind", "freja@nordicpg.dk", "therapist")
                .get("/api/v1/clinic/clients");
        assertEquals(200, clientsBeforeActive.statusCode());
        assertTrue(clientsBeforeActive.jsonPath().getList("$").isEmpty(),
                "Therapist must not see clients without ACTIVE handshake");

        // Approve handshake PENDING -> ACTIVE
        Response activeHandshake = signedRequest(therapistUuid, "freja_pg", "Dr. Freja Lind", "freja@nordicpg.dk", "therapist")
                .body(Map.of("status", "ACTIVE"))
                .patch("/api/v1/clinic/handshakes/" + handshakeId + "/status");
        assertEquals(200, activeHandshake.statusCode(), activeHandshake.asString());
        assertEquals("ACTIVE", activeHandshake.jsonPath().getString("status"));

        // After ACTIVE, GDPR filter exposes ONLY Client A (never Client B)
        Response clientsAfterActive = signedRequest(therapistUuid, "freja_pg", "Dr. Freja Lind", "freja@nordicpg.dk", "therapist")
                .get("/api/v1/clinic/clients");
        assertEquals(200, clientsAfterActive.statusCode());
        List<String> visibleNames = clientsAfterActive.jsonPath().getList("fullName", String.class);
        assertEquals(List.of("Anna Klient A"), visibleNames);
        assertFalse(visibleNames.contains("Bo Klient B"));

        // 6. Conflict-free Timefold booking + overlapping slot rejection (409 CONFLICT) in PostgreSQL
        LocalDate bookingDate = LocalDate.now().plusWeeks(3).with(TemporalAdjusters.next(DayOfWeek.TUESDAY));
        LocalDateTime slot1Start = LocalDateTime.of(bookingDate, LocalTime.of(10, 0));
        LocalDateTime slot1End = slot1Start.plusHours(1);

        Response firstBooking = signedRequest(clientAUuid, "anna_pg", "Anna Klient A", "anna@example.dk", "client")
                .body(Map.ofEntries(
                        Map.entry("clientUuid", clientAUuid),
                        Map.entry("therapistUuid", therapistUuid),
                        Map.entry("serviceId", serviceId),
                        Map.entry("clientName", "Anna Klient A"),
                        Map.entry("therapistName", "Dr. Freja Lind"),
                        Map.entry("organisationName", "Nordic Trauma Clinic PG"),
                        Map.entry("location", "København K"),
                        Map.entry("startTime", slot1Start.toString()),
                        Map.entry("endTime", slot1End.toString()),
                        Map.entry("title", "EMDR Session 1"),
                        Map.entry("status", "SCHEDULED")
                ))
                .post("/api/v1/appointments");
        assertEquals(201, firstBooking.statusCode(), firstBooking.asString());

        Response overlappingBooking = signedRequest(clientBUuid, "bo_pg", "Bo Klient B", "bo@example.dk", "client")
                .body(Map.ofEntries(
                        Map.entry("clientUuid", clientBUuid),
                        Map.entry("therapistUuid", therapistUuid),
                        Map.entry("serviceId", serviceId),
                        Map.entry("clientName", "Bo Klient B"),
                        Map.entry("therapistName", "Dr. Freja Lind"),
                        Map.entry("organisationName", "Nordic Trauma Clinic PG"),
                        Map.entry("location", "København K"),
                        Map.entry("startTime", slot1Start.plusMinutes(30).toString()),
                        Map.entry("endTime", slot1End.plusMinutes(30).toString()),
                        Map.entry("title", "Overlapping Session"),
                        Map.entry("status", "SCHEDULED")
                ))
                .post("/api/v1/appointments");
        assertEquals(409, overlappingBooking.statusCode(), overlappingBooking.asString());
        assertEquals("CONFLICT", overlappingBooking.jsonPath().getString("errorCode"));

        // 7. True 2-thread concurrent booking race directly against PostgreSQL 16
        LocalDateTime concurrentSlotStart = LocalDateTime.of(bookingDate, LocalTime.of(13, 0));
        LocalDateTime concurrentSlotEnd = concurrentSlotStart.plusHours(1);

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch readyLatch = new CountDownLatch(2);
        CountDownLatch startLatch = new CountDownLatch(1);
        AtomicInteger createdCount = new AtomicInteger(0);
        AtomicInteger conflictCount = new AtomicInteger(0);

        Runnable concurrentBookA = () -> {
            readyLatch.countDown();
            try {
                assertTrue(startLatch.await(5, TimeUnit.SECONDS));
                Response res = signedRequest(clientAUuid, "anna_pg", "Anna Klient A", "anna@example.dk", "client")
                        .body(Map.of(
                                "clientUuid", clientAUuid,
                                "therapistUuid", therapistUuid,
                                "serviceId", serviceId,
                                "clientName", "Anna Klient A",
                                "startTime", concurrentSlotStart.toString(),
                                "endTime", concurrentSlotEnd.toString(),
                                "title", "Race Slot A",
                                "status", "SCHEDULED"
                        ))
                        .post("/api/v1/appointments");
                if (res.statusCode() == 201 || res.statusCode() == 200) {
                    createdCount.incrementAndGet();
                } else if (res.statusCode() == 409) {
                    assertEquals("CONFLICT", res.jsonPath().getString("errorCode"));
                    conflictCount.incrementAndGet();
                } else {
                    throw new AssertionError("Unexpected status: " + res.statusCode() + " body=" + res.asString());
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(e);
            }
        };

        Runnable concurrentBookB = () -> {
            readyLatch.countDown();
            try {
                assertTrue(startLatch.await(5, TimeUnit.SECONDS));
                Response res = signedRequest(clientBUuid, "bo_pg", "Bo Klient B", "bo@example.dk", "client")
                        .body(Map.of(
                                "clientUuid", clientBUuid,
                                "therapistUuid", therapistUuid,
                                "serviceId", serviceId,
                                "clientName", "Bo Klient B",
                                "startTime", concurrentSlotStart.toString(),
                                "endTime", concurrentSlotEnd.toString(),
                                "title", "Race Slot B",
                                "status", "SCHEDULED"
                        ))
                        .post("/api/v1/appointments");
                if (res.statusCode() == 201 || res.statusCode() == 200) {
                    createdCount.incrementAndGet();
                } else if (res.statusCode() == 409) {
                    assertEquals("CONFLICT", res.jsonPath().getString("errorCode"));
                    conflictCount.incrementAndGet();
                } else {
                    throw new AssertionError("Unexpected status: " + res.statusCode() + " body=" + res.asString());
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(e);
            }
        };

        try {
            Future<?> futureA = executor.submit(concurrentBookA);
            Future<?> futureB = executor.submit(concurrentBookB);
            assertTrue(readyLatch.await(5, TimeUnit.SECONDS));
            startLatch.countDown();
            futureA.get(15, TimeUnit.SECONDS);
            futureB.get(15, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }

        assertEquals(1, createdCount.get(), "Exactly one concurrent PostgreSQL booking must succeed");
        assertEquals(1, conflictCount.get(), "Exactly one concurrent PostgreSQL booking must fail with 409 CONFLICT");

        // Verify PostgreSQL persisted exactly 2 total appointments for this therapist (slot1 + winning concurrent slot)
        Response therapistAppointments = signedRequest(therapistUuid, "freja_pg", "Dr. Freja Lind", "freja@nordicpg.dk", "therapist")
                .get("/api/v1/appointments/therapist/" + therapistUuid);
        assertEquals(200, therapistAppointments.statusCode());
        assertEquals(2, therapistAppointments.jsonPath().getList("$").size());
    }
}
