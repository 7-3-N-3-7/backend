package com.platform.features.psychotraumatology;

import com.platform.core.BaseDomainCore.BaseRepository;
import com.platform.core.BaseDomainCore.BaseService;
import com.platform.core.BaseDomainCore.ErrorCode;
import com.platform.core.BaseDomainCore.HasId;
import com.platform.core.BaseDomainCore.Identifiable;
import com.platform.core.BaseWebCore.BaseController;
import com.platform.features.clinic.HandshakePort;
import com.platform.features.clinic.HandshakePort.HandshakeSnapshot;
import io.swagger.v3.oas.annotations.media.Schema;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.validation.Valid;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Repository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * ============================================================================
 * ARKITEKTONISK VISITKORT: PsychotraumatologyFeature (Vertical Feature Slice)
 * ============================================================================
 * @Spejler: frontend/src/features/psychotraumatology/PsychotraumatologyFeature.tsx
 *
 * FORMÅL:
 * Implementerer kliniske spørgeskemaer og traumescreening (DSM-5 PCL-5 & ITQ)
 * som en isoleret vertikal slice:
 *
 * ARKITEKTONISK OVERBLIK (5 TRIN):
 *   1. [Record/DTO: PsychotraumatologyTestDto]
 *      Uforanderlig Java 17 `record` med `score`, `severity` og `answersJson`.
 *   2. [Entity: PsychotraumatologyTest]
 *      JPA-entitet i tabellen `psychotraumatology_tests`.
 *   3. [Interface: PsychotraumatologyPort] & [Repository: PsychotraumatologyTestRepository]
 *      Smalt offentligt port-interface til tværgående GDPR-eksport, mens selve
 *      JPA-repositoriet holdes package-private.
 *   4. [Service: PsychotraumatologyService]
 *      Håndhæver bl.a. Zero-Trust ejerskabstjek i #getTestsByClient(clientUuid, authentication)
 *      mod kaldets JWT `sub`-claim, så en klient kun kan tilgå egne testresultater.
 *   5. [Controller: PsychotraumatologyController]
 *      REST-controller under `/api/v1/psychotraumatology/tests`.
 * ============================================================================
 */
public final class PsychotraumatologyFeature {

    // Reference DSM-5 PCL-5 constants (20 items x 0-4; >=33 indicates probable PTSD).
    // Note: score and severity are currently persisted as submitted without server-side recalculation.
    /** Mindste mulige DSM-5 PCL-5 totalscore (20 spørgsmål á 0 point). */
    public static final int MIN_PCL5_SCORE = 0;

    /** Højeste mulige DSM-5 PCL-5 totalscore (20 spørgsmål á 4 point). */
    public static final int MAX_PCL5_SCORE = 80;

    /** Klinisk cut-off score (>= 33 indikerer sandsynlig PTSD jf. DSM-5). */
    public static final int CLINICAL_PTSD_CUTOFF_SCORE = 33;

    /** Standardiseret fallback UUID for manglende klient- eller terapeutoplysninger. */
    private static final UUID DEFAULT_FALLBACK_UUID =
            UUID.fromString("00000000-0000-0000-0000-000000000000");

    private PsychotraumatologyFeature() {}

    // =========================================================================
    // 1. DTO CONTRACTS (Public Java Records implementing HasId)
    // =========================================================================

    /**
     * [Record/DTO: PsychotraumatologyTestDto]
     * Datakontrakt for en gennemført psykotraumatologisk screening (f.eks. PCL-5).
     */
    public record PsychotraumatologyTestDto(
            UUID id,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID clientUuid,
            UUID therapistUuid,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String testType,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Integer score,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String severity,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String answersJson,
            LocalDateTime timestamp
    ) implements HasId {

        public PsychotraumatologyTestDto(
                UUID id,
                UUID clientUuid,
                UUID therapistUuid,
                String testType,
                Integer score,
                String severity,
                String answersJson) {
            this(id, clientUuid, therapistUuid, testType, score, severity, answersJson, null);
        }

        public UUID getId() { return id; }
        public UUID getClientUuid() { return clientUuid; }
        public UUID getTherapistUuid() { return therapistUuid; }
        public String getTestType() { return testType; }
        public Integer getScore() { return score; }
        public String getSeverity() { return severity; }
        public String getAnswersJson() { return answersJson; }
        public LocalDateTime getTimestamp() { return timestamp; }
    }

    // =========================================================================
    // 2. JPA / MONGO ENTITIES (Implements Identifiable)
    // =========================================================================

    /**
     * [Entity: PsychotraumatologyTest]
     * JPA-entitet for lagrede traumescreeninger i `psychotraumatology_tests`.
     */
    @Entity(name = "PsychotraumatologyTest")
    @Table(name = "psychotraumatology_tests")
    static class PsychotraumatologyTest implements Identifiable {

        @Id
        @GeneratedValue(strategy = GenerationType.UUID)
        private UUID id;

        @Column(name = "client_uuid", nullable = false)
        private UUID clientUuid;

        @Column(name = "therapist_uuid", nullable = true)
        private UUID therapistUuid;

        @Column(name = "test_type", nullable = false)
        private String testType;

        @Column(nullable = false)
        private Integer score;

        @Column(nullable = false)
        private String severity;

        @Column(name = "answers_json", columnDefinition = "TEXT", nullable = false)
        private String answersJson;

        @Column(nullable = false)
        private LocalDateTime timestamp;

        public PsychotraumatologyTest() {}

        @PrePersist
        protected void onCreate() {
            if (timestamp == null) {
                timestamp = LocalDateTime.now();
            }
        }

        @Override public UUID getId() { return id; }
        @Override public void setId(UUID id) { this.id = id; }

        public UUID getClientUuid() { return clientUuid; }
        public void setClientUuid(UUID clientUuid) { this.clientUuid = clientUuid; }

        public UUID getTherapistUuid() { return therapistUuid; }
        public void setTherapistUuid(UUID therapistUuid) { this.therapistUuid = therapistUuid; }

        public String getTestType() { return testType; }
        public void setTestType(String testType) { this.testType = testType; }

        public Integer getScore() { return score; }
        public void setScore(Integer score) { this.score = score; }

        public String getSeverity() { return severity; }
        public void setSeverity(String severity) { this.severity = severity; }

        public String getAnswersJson() { return answersJson; }
        public void setAnswersJson(String answersJson) { this.answersJson = answersJson; }

        public LocalDateTime getTimestamp() { return timestamp; }
        public void setTimestamp(LocalDateTime timestamp) { this.timestamp = timestamp; }
    }

    // =========================================================================
    // 3. REPOSITORIES & PORTS (Package-Private Repository + Public Port)
    // =========================================================================

    /**
     * [Interface: PsychotraumatologyPort]
     * Offentlig port, der giver `ClinicPlatformFeature` mulighed for at indsamle
     * klientens testresultater ved GDPR Art. 15/20 dataeksport uden at eksponere JPA-repositoriet.
     */
    public record Pcl5TestSnapshot(
            UUID id,
            UUID clientUuid,
            UUID therapistUuid,
            String testType,
            Integer score,
            String severity,
            String answersJson,
            LocalDateTime timestamp
    ) {}

    public interface PsychotraumatologyPort {
        List<Pcl5TestSnapshot> findSnapshotsByClientUuid(UUID clientUuid);
    }

    /**
     * [Repository: PsychotraumatologyTestRepository]
     * Package-private Spring Data JPA repository for [Entity: PsychotraumatologyTest].
     */
    @Repository
    interface PsychotraumatologyTestRepository extends BaseRepository<PsychotraumatologyTest>, PsychotraumatologyPort {
        List<PsychotraumatologyTest> findByClientUuid(UUID clientUuid);

        @Override
        default List<Pcl5TestSnapshot> findSnapshotsByClientUuid(UUID clientUuid) {
            return findByClientUuid(clientUuid).stream()
                    .map(t -> new Pcl5TestSnapshot(
                            t.getId(),
                            t.getClientUuid(),
                            t.getTherapistUuid(),
                            t.getTestType(),
                            t.getScore(),
                            t.getSeverity(),
                            t.getAnswersJson(),
                            t.getTimestamp()
                    ))
                    .toList();
        }
    }

    // =========================================================================
    // 4. DOMAIN SERVICES (Package-Private)
    // =========================================================================

    /**
     * [Service: PsychotraumatologyService]
     * Domæneservice for indsendelse og Zero-Trust udlevering af traumescreeninger.
     */
    @Service
    static class PsychotraumatologyService extends BaseService<PsychotraumatologyTest, PsychotraumatologyTestDto> {

        private final PsychotraumatologyTestRepository testRepository;
        private final HandshakePort handshakeRepository;

        @Autowired
        PsychotraumatologyService(
                PsychotraumatologyTestRepository testRepository,
                @Autowired(required = false) HandshakePort handshakeRepository
        ) {
            super(testRepository);
            this.testRepository = testRepository;
            this.handshakeRepository = handshakeRepository;
        }

        PsychotraumatologyService(PsychotraumatologyTestRepository testRepository) {
            this(testRepository, null);
        }

        @Override
        protected PsychotraumatologyTestDto toDto(PsychotraumatologyTest testEntity) {
            if (testEntity == null) {
                return null;
            }
            return new PsychotraumatologyTestDto(
                    testEntity.getId(),
                    testEntity.getClientUuid(),
                    testEntity.getTherapistUuid(),
                    testEntity.getTestType(),
                    testEntity.getScore(),
                    testEntity.getSeverity(),
                    testEntity.getAnswersJson(),
                    testEntity.getTimestamp()
            );
        }

        @Override
        public PsychotraumatologyTest toEntity(PsychotraumatologyTestDto testDto) {
            if (testDto == null) {
                return null;
            }
            PsychotraumatologyTest testEntity = new PsychotraumatologyTest();
            testEntity.setId(testDto.id());
            testEntity.setClientUuid(testDto.clientUuid());
            // Self-submitted screenings without a therapistUuid default to clientUuid (then nil UUID) for non-null attribution.
            testEntity.setTherapistUuid(
                    Optional.ofNullable(testDto.therapistUuid())
                            .or(() -> Optional.ofNullable(testDto.clientUuid()))
                            .orElse(DEFAULT_FALLBACK_UUID)
            );
            testEntity.setTestType(Optional.ofNullable(testDto.testType()).orElse("PCL-5"));
            testEntity.setScore(Optional.ofNullable(testDto.score()).orElse(MIN_PCL5_SCORE));
            testEntity.setSeverity(Optional.ofNullable(testDto.severity()).orElse("Unknown"));
            testEntity.setAnswersJson(Optional.ofNullable(testDto.answersJson()).orElse("[]"));
            testEntity.setTimestamp(Optional.ofNullable(testDto.timestamp()).orElseGet(LocalDateTime::now));
            return testEntity;
        }

        /**
         * #submitTest(testDto, authentication) — Persisterer en ny traumescreening i `psychotraumatology_tests`
         * med Zero-Trust ejerskabs- og handshake-validering.
         */
        @Transactional
        public PsychotraumatologyTest submitTest(PsychotraumatologyTestDto testDto, Authentication authentication) {
            Jwt jwt = requireJwt(authentication);
            UUID callerUuid = parseCallerUuid(jwt);
            ErrorCode.BAD_REQUEST.require(testDto != null, "Assessment payload is required");

            Set<String> roles = extractNormalizedRoles(authentication, jwt);
            boolean isAdmin = roles.contains("ADMIN");
            boolean isProvider = isTherapistOrProvider(roles);

            // Submission only requires an active handshake (requirePcl5Access=false), whereas reading
            // historical scores in getTestsByClient additionally enforces !NO_PCL5_SCORES.
            UUID targetClientUuid = testDto.clientUuid();
            if (!isAdmin && targetClientUuid != null && !callerUuid.equals(targetClientUuid)) {
                boolean allowed = isProvider && hasActiveHandshake(targetClientUuid, callerUuid, false);
                ErrorCode.FORBIDDEN.require(
                        allowed,
                        "Forbidden: cannot submit PCL-5 assessment for another client without an active handshake"
                );
            }

            PsychotraumatologyTest testEntity = toEntity(testDto);
            // Force INSERT semantics (id=null) so POST cannot overwrite existing clinical assessments.
            testEntity.setId(null);
            if (testEntity.getClientUuid() == null) {
                testEntity.setClientUuid(callerUuid);
            }
            return testRepository.save(testEntity);
        }

        /**
         * #getTestsByClient(clientUuid, authentication) — Håndhæver Zero-Trust ejerskabs- og samtykkekontrol:
         * tillader ejeren selv, `ADMIN`, samt en `THERAPIST`/`PROVIDER` med et gyldigt `ACTIVE` handshake
         * uden `NO_PCL5_SCORES`-restriktion.
         */
        public List<PsychotraumatologyTest> getTestsByClient(UUID clientUuid, Authentication authentication) {
            Jwt jwt = requireJwt(authentication);
            UUID callerUuid = parseCallerUuid(jwt);
            Set<String> roles = extractNormalizedRoles(authentication, jwt);

            boolean isOwner = callerUuid.equals(clientUuid);
            boolean isAdmin = roles.contains("ADMIN");
            boolean isAuthorizedProvider = isTherapistOrProvider(roles)
                    && hasActiveHandshake(clientUuid, callerUuid, true);

            ErrorCode.FORBIDDEN.require(
                    isOwner || isAdmin || isAuthorizedProvider,
                    "Forbidden access to other client's records"
            );

            return testRepository.findByClientUuid(clientUuid);
        }

        private Jwt requireJwt(Authentication authentication) {
            if (authentication == null || !(authentication.getPrincipal() instanceof Jwt jwt)) {
                throw ErrorCode.UNAUTHORIZED.toException("Unauthorized");
            }
            return jwt;
        }

        private UUID parseCallerUuid(Jwt jwt) {
            try {
                return UUID.fromString(jwt.getSubject());
            } catch (IllegalArgumentException | NullPointerException e) {
                throw ErrorCode.UNAUTHORIZED.toException("Invalid authenticated user UUID");
            }
        }

        private Set<String> extractNormalizedRoles(Authentication authentication, Jwt jwt) {
            Set<String> normalized = new LinkedHashSet<>();
            if (authentication.getAuthorities() != null) {
                authentication.getAuthorities().forEach(a ->
                        normalized.add(a.getAuthority().replaceFirst("^(?i)(ROLE_)+", "").toUpperCase())
                );
            }
            Map<String, Object> realmAccess = jwt.getClaimAsMap("realm_access");
            if (realmAccess != null && realmAccess.get("roles") instanceof List<?> roles) {
                roles.forEach(r -> normalized.add(String.valueOf(r).replaceFirst("^(?i)(ROLE_)+", "").toUpperCase()));
            }
            return normalized;
        }

        private boolean isTherapistOrProvider(Set<String> roles) {
            return roles.contains("THERAPIST") || roles.contains("PROVIDER");
        }

        // Fail closed if HandshakePort is absent or no currently valid handshake exists.
        private boolean hasActiveHandshake(UUID clientUuid, UUID therapistUuid, boolean requirePcl5Access) {
            if (handshakeRepository == null) {
                return false;
            }
            return handshakeRepository.findHandshake(clientUuid, therapistUuid)
                    .filter(HandshakeSnapshot::currentlyValid)
                    .filter(hs -> !requirePcl5Access || !hs.hasCustomRestriction("NO_PCL5_SCORES"))
                    .isPresent();
        }
    }

    // =========================================================================
    // 5. REST CONTROLLERS (Package-Private)
    // =========================================================================

    /**
     * [Controller: PsychotraumatologyController]
     * REST-controller for `/api/v1/psychotraumatology/tests`.
     */
    @RestController
    @RequestMapping("/api/v1/psychotraumatology/tests")
    static class PsychotraumatologyController extends BaseController<PsychotraumatologyTest, PsychotraumatologyTestDto> {

        private final PsychotraumatologyService psychotraumatologyService;

        PsychotraumatologyController(PsychotraumatologyService psychotraumatologyService) {
            super(psychotraumatologyService);
            this.psychotraumatologyService = psychotraumatologyService;
        }

        // Overrides BaseController#create to enforce Zero-Trust ownership and handshake checks (returns 200 OK).
        // Note: inherited BaseController endpoints (GET/PUT/DELETE) do not route through submitTest/getTestsByClient.
        @Override
        @PostMapping
        public ResponseEntity<PsychotraumatologyTestDto> create(@Valid @RequestBody PsychotraumatologyTestDto testDto) {
            Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
            PsychotraumatologyTest savedTest = psychotraumatologyService.submitTest(testDto, authentication);
            return ResponseEntity.ok(psychotraumatologyService.toDto(savedTest));
        }

        @GetMapping("/client/{clientUuid}")
        public ResponseEntity<List<PsychotraumatologyTestDto>> getTestsByClient(
                @PathVariable UUID clientUuid,
                Authentication authentication) {
            return ResponseEntity.ok(
                    psychotraumatologyService.getTestsByClient(clientUuid, authentication)
                            .stream()
                            .map(psychotraumatologyService::toDto)
                            .toList()
            );
        }
    }
}
