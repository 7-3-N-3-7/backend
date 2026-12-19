package com.platform.features.psychotraumatology;

import com.platform.core.BaseDomainCore.DomainException;
import com.platform.features.clinic.HandshakePort;
import com.platform.features.clinic.HandshakePort.HandshakeSnapshot;
import com.platform.features.psychotraumatology.PsychotraumatologyFeature.PsychotraumatologyController;
import com.platform.features.psychotraumatology.PsychotraumatologyFeature.PsychotraumatologyService;
import com.platform.features.psychotraumatology.PsychotraumatologyFeature.PsychotraumatologyTest;
import com.platform.features.psychotraumatology.PsychotraumatologyFeature.PsychotraumatologyTestDto;
import com.platform.features.psychotraumatology.PsychotraumatologyFeature.PsychotraumatologyTestRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;

public class PsychotraumatologyServiceTest {

    @AfterEach
    void cleanupSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private Authentication jwtAuth(UUID subjectUuid, List<String> roles, boolean includeAuthorities) {
        Jwt.Builder builder = Jwt.withTokenValue("tok-" + subjectUuid)
                .header("alg", "none")
                .claim("sub", subjectUuid.toString())
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600));
        if (roles != null) {
            builder.claim("realm_access", Map.of("roles", roles));
        }
        Jwt jwt = builder.build();
        if (!includeAuthorities) {
            Authentication mockAuth = Mockito.mock(Authentication.class);
            Mockito.when(mockAuth.getPrincipal()).thenReturn(jwt);
            Mockito.when(mockAuth.getAuthorities()).thenReturn(null);
            return mockAuth;
        }
        List<SimpleGrantedAuthority> authorities = roles == null
                ? List.of()
                : roles.stream()
                        .map(r -> r.startsWith("ROLE_") ? r : "ROLE_" + r)
                        .map(SimpleGrantedAuthority::new)
                        .toList();
        return new JwtAuthenticationToken(jwt, authorities);
    }

    @Test
    public void testPsychotraumatologyServiceAndControllerAndEntity() {
        PsychotraumatologyTestRepository pclRepo = Mockito.mock(PsychotraumatologyTestRepository.class);
        Mockito.when(pclRepo.save(any(PsychotraumatologyTest.class))).thenAnswer(i -> {
            PsychotraumatologyTest t = i.getArgument(0);
            if (t.getId() == null) t.setId(UUID.randomUUID());
            return t;
        });

        PsychotraumatologyService pclService = new PsychotraumatologyService(pclRepo);
        PsychotraumatologyController pclController = new PsychotraumatologyController(pclService);

        UUID id = UUID.randomUUID();
        UUID clientUuid = UUID.randomUUID();
        UUID therapistUuid = UUID.randomUUID();
        LocalDateTime now = LocalDateTime.now();

        // Entity coverage
        PsychotraumatologyTest pcl = new PsychotraumatologyTest();
        pcl.setId(id);
        pcl.setClientUuid(clientUuid);
        pcl.setTherapistUuid(therapistUuid);
        pcl.setTestType("PCL-5");
        pcl.setScore(40);
        pcl.setSeverity("High");
        pcl.setAnswersJson("{}");
        ReflectionTestUtils.invokeMethod(pcl, "onCreate");
        Assertions.assertNotNull(pcl.getTimestamp());
        ReflectionTestUtils.invokeMethod(pcl, "onCreate");
        pcl.setTimestamp(now);
        Assertions.assertEquals(now, pcl.getTimestamp());
        Assertions.assertEquals(40, pcl.getScore());
        Assertions.assertEquals("High", pcl.getSeverity());
        Assertions.assertEquals("{}", pcl.getAnswersJson());
        Assertions.assertEquals("PCL-5", pcl.getTestType());
        Assertions.assertEquals(id, pcl.getId());
        Assertions.assertEquals(clientUuid, pcl.getClientUuid());
        Assertions.assertEquals(therapistUuid, pcl.getTherapistUuid());

        // DTO & mapping coverage
        Assertions.assertNull(pclService.toDto(null));
        Assertions.assertNull(pclService.toEntity(null));
        PsychotraumatologyTestDto mappedDto = pclService.toDto(pcl);
        Assertions.assertEquals(id, mappedDto.getId());
        Assertions.assertEquals(clientUuid, mappedDto.getClientUuid());
        Assertions.assertEquals(therapistUuid, mappedDto.getTherapistUuid());
        Assertions.assertEquals("PCL-5", mappedDto.getTestType());
        Assertions.assertEquals(40, mappedDto.getScore());
        Assertions.assertEquals("High", mappedDto.getSeverity());
        Assertions.assertEquals("{}", mappedDto.getAnswersJson());
        Assertions.assertEquals(now, mappedDto.getTimestamp());

        // Authenticated client submitting own assessment
        Authentication ownerAuth = jwtAuth(clientUuid, List.of("client"), true);
        SecurityContextHolder.getContext().setAuthentication(ownerAuth);

        PsychotraumatologyTestDto dto = new PsychotraumatologyTestDto(
                id, clientUuid, therapistUuid, "PCL-5", 35, "Moderate to High", "{\"q1\":2}"
        );
        ResponseEntity<PsychotraumatologyTestDto> savedTest = pclController.create(dto);
        Assertions.assertEquals(HttpStatus.OK, savedTest.getStatusCode());
        Assertions.assertEquals(35, savedTest.getBody().score());

        // Self-assessment submission without therapistUuid falls back to clientUuid / defaults
        PsychotraumatologyTestDto selfAssessmentDto = new PsychotraumatologyTestDto(
                null, clientUuid, null, null, null, null, null
        );
        ResponseEntity<PsychotraumatologyTestDto> selfSaved = pclController.create(selfAssessmentDto);
        Assertions.assertEquals(clientUuid, selfSaved.getBody().therapistUuid());
        Assertions.assertEquals("PCL-5", selfSaved.getBody().testType());

        // Null clientUuid binds to authenticated callerUuid
        PsychotraumatologyTestDto emptyDto = new PsychotraumatologyTestDto(
                null, null, null, null, null, null, null
        );
        ResponseEntity<PsychotraumatologyTestDto> emptySaved = pclController.create(emptyDto);
        Assertions.assertEquals(clientUuid, emptySaved.getBody().clientUuid());
        Assertions.assertNotNull(emptySaved.getBody().therapistUuid());

        // Null payload throws 400 Bad Request
        DomainException nullDtoEx = Assertions.assertThrows(DomainException.class, () -> pclController.create(null));
        Assertions.assertEquals(400, nullDtoEx.getStatus());

        // Null auth & non-Jwt principal & invalid UUID subject throw DomainException (401)
        SecurityContextHolder.clearContext();
        Assertions.assertEquals(401, Assertions.assertThrows(DomainException.class, () -> pclController.create(dto)).getStatus());
        Assertions.assertEquals(401, Assertions.assertThrows(DomainException.class, () -> pclController.getTestsByClient(clientUuid, null)).getStatus());
        Authentication nonJwtAuth = Mockito.mock(Authentication.class);
        Mockito.when(nonJwtAuth.getPrincipal()).thenReturn("anonymous");
        Assertions.assertEquals(401, Assertions.assertThrows(DomainException.class, () -> pclController.getTestsByClient(clientUuid, nonJwtAuth)).getStatus());

        Jwt badSubJwt = Jwt.withTokenValue("bad-sub")
                .header("alg", "none")
                .claim("sub", "not-a-uuid")
                .claim("realm_access", Map.of("roles", "not-a-list"))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        Authentication badSubAuth = new JwtAuthenticationToken(badSubJwt, List.of());
        Assertions.assertEquals(401, Assertions.assertThrows(DomainException.class, () -> pclController.getTestsByClient(clientUuid, badSubAuth)).getStatus());

        // 1-arg constructor (handshakeRepository == null): therapist attempting GET for client is denied (403)
        Authentication therapistNoRepoAuth = jwtAuth(therapistUuid, List.of("therapist"), true);
        Assertions.assertEquals(403, Assertions.assertThrows(DomainException.class,
                () -> pclController.getTestsByClient(clientUuid, therapistNoRepoAuth)).getStatus());

        // Matching callerUuid returns 200 OK
        Mockito.when(pclRepo.findByClientUuid(clientUuid)).thenReturn(List.of(pcl));
        Mockito.when(pclRepo.findSnapshotsByClientUuid(clientUuid)).thenCallRealMethod();
        Assertions.assertEquals(1, pclController.getTestsByClient(clientUuid, ownerAuth).getBody().size());
        Assertions.assertEquals(1, pclRepo.findSnapshotsByClientUuid(clientUuid).size());
        Assertions.assertEquals(40, pclRepo.findSnapshotsByClientUuid(clientUuid).get(0).score());
    }

    @Test
    public void testPsychotraumatologyAuthorizationAndHandshakeConsent() {
        PsychotraumatologyTestRepository pclRepo = Mockito.mock(PsychotraumatologyTestRepository.class);
        HandshakePort handshakePort = Mockito.mock(HandshakePort.class);
        Mockito.when(pclRepo.save(any(PsychotraumatologyTest.class))).thenAnswer(i -> {
            PsychotraumatologyTest t = i.getArgument(0);
            if (t.getId() == null) t.setId(UUID.randomUUID());
            return t;
        });

        PsychotraumatologyService service = new PsychotraumatologyService(pclRepo, handshakePort);
        PsychotraumatologyController controller = new PsychotraumatologyController(service);

        UUID clientAUuid = UUID.randomUUID();
        UUID clientBUuid = UUID.randomUUID();
        UUID therapistUuid = UUID.randomUUID();
        UUID providerUuid = UUID.randomUUID();
        UUID adminUuid = UUID.randomUUID();

        PsychotraumatologyTest storedTest = new PsychotraumatologyTest();
        storedTest.setId(UUID.randomUUID());
        storedTest.setClientUuid(clientBUuid);
        storedTest.setScore(42);
        storedTest.setSeverity("Moderate to High");
        storedTest.setTestType("PCL-5");
        storedTest.setAnswersJson("{}");
        Mockito.when(pclRepo.findByClientUuid(clientBUuid)).thenReturn(List.of(storedTest));

        Authentication clientAAuth = jwtAuth(clientAUuid, List.of("client"), true);
        Authentication therapistAuth = jwtAuth(therapistUuid, List.of("therapist"), true);
        Authentication providerAuth = jwtAuth(providerUuid, List.of("PROVIDER"), false);
        Authentication adminAuth = jwtAuth(adminUuid, List.of("admin"), true);

        PsychotraumatologyTestDto testForClientB = new PsychotraumatologyTestDto(
                null, clientBUuid, therapistUuid, "PCL-5", 42, "Moderate to High", "{}"
        );

        // 1. Client A POST for Client B -> 403 Forbidden
        SecurityContextHolder.getContext().setAuthentication(clientAAuth);
        DomainException clientPostOtherEx = Assertions.assertThrows(DomainException.class, () -> controller.create(testForClientB));
        Assertions.assertEquals(403, clientPostOtherEx.getStatus());

        // 2. Client A GET for Client B -> 403 Forbidden
        DomainException clientGetOtherEx = Assertions.assertThrows(DomainException.class,
                () -> controller.getTestsByClient(clientBUuid, clientAAuth));
        Assertions.assertEquals(403, clientGetOtherEx.getStatus());

        // 3. Therapist with ACTIVE handshake WITHOUT NO_PCL5_SCORES -> GET 200 OK & POST 200 OK
        HandshakeSnapshot activeHs = new HandshakeSnapshot(UUID.randomUUID(), clientBUuid, therapistUuid, "ACTIVE", true, null, null, List.of(), List.of(), Map.of());
        Mockito.when(handshakePort.findHandshake(clientBUuid, therapistUuid))
                .thenReturn(Optional.of(activeHs));

        ResponseEntity<List<PsychotraumatologyTestDto>> therapistGetResp = controller.getTestsByClient(clientBUuid, therapistAuth);
        Assertions.assertEquals(HttpStatus.OK, therapistGetResp.getStatusCode());
        Assertions.assertEquals(1, therapistGetResp.getBody().size());

        SecurityContextHolder.getContext().setAuthentication(therapistAuth);
        Assertions.assertEquals(HttpStatus.OK, controller.create(testForClientB).getStatusCode());

        // 3b. PROVIDER role (no authorities, role in realm_access) with ACTIVE handshake -> 200 OK
        HandshakeSnapshot providerActiveHs = new HandshakeSnapshot(UUID.randomUUID(), clientBUuid, providerUuid, "ACTIVE", true, null, null, List.of(), List.of(), Map.of());
        Mockito.when(handshakePort.findHandshake(clientBUuid, providerUuid))
                .thenReturn(Optional.of(providerActiveHs));
        Assertions.assertEquals(HttpStatus.OK, controller.getTestsByClient(clientBUuid, providerAuth).getStatusCode());

        // 4. Therapist WITHOUT handshake -> GET 403 & POST 403
        Mockito.when(handshakePort.findHandshake(clientBUuid, therapistUuid))
                .thenReturn(Optional.empty());
        Assertions.assertEquals(403, Assertions.assertThrows(DomainException.class,
                () -> controller.getTestsByClient(clientBUuid, therapistAuth)).getStatus());
        Assertions.assertEquals(403, Assertions.assertThrows(DomainException.class,
                () -> controller.create(testForClientB)).getStatus());

        // 4b. Therapist with REVOKED or expired handshake -> GET 403 & POST 403
        HandshakeSnapshot revokedHs = new HandshakeSnapshot(UUID.randomUUID(), clientBUuid, therapistUuid, "REVOKED", false, null, null, List.of(), List.of(), Map.of());
        Mockito.when(handshakePort.findHandshake(clientBUuid, therapistUuid))
                .thenReturn(Optional.of(revokedHs));
        Assertions.assertEquals(403, Assertions.assertThrows(DomainException.class,
                () -> controller.getTestsByClient(clientBUuid, therapistAuth)).getStatus());
        Assertions.assertEquals(403, Assertions.assertThrows(DomainException.class,
                () -> controller.create(testForClientB)).getStatus());

        HandshakeSnapshot expiredHs = new HandshakeSnapshot(UUID.randomUUID(), clientBUuid, therapistUuid, "ACTIVE", false, null, null, List.of(), List.of(), Map.of());
        Mockito.when(handshakePort.findHandshake(clientBUuid, therapistUuid))
                .thenReturn(Optional.of(expiredHs));
        Assertions.assertEquals(403, Assertions.assertThrows(DomainException.class,
                () -> controller.getTestsByClient(clientBUuid, therapistAuth)).getStatus());

        // 5. Therapist with ACTIVE handshake WITH NO_PCL5_SCORES restriction -> GET 403 Forbidden
        HandshakeSnapshot restrictedHs = new HandshakeSnapshot(UUID.randomUUID(), clientBUuid, therapistUuid, "ACTIVE", true, null, null, List.of(), List.of("NO_MOOD_SCORES", "NO_PCL5_SCORES"), Map.of());
        Mockito.when(handshakePort.findHandshake(clientBUuid, therapistUuid))
                .thenReturn(Optional.of(restrictedHs));
        DomainException restrictedEx = Assertions.assertThrows(DomainException.class,
                () -> controller.getTestsByClient(clientBUuid, therapistAuth));
        Assertions.assertEquals(403, restrictedEx.getStatus());

        // 6. ADMIN -> GET 200 OK & POST 200 OK
        Assertions.assertEquals(HttpStatus.OK, controller.getTestsByClient(clientBUuid, adminAuth).getStatusCode());
        SecurityContextHolder.getContext().setAuthentication(adminAuth);
        Assertions.assertEquals(HttpStatus.OK, controller.create(testForClientB).getStatusCode());

        // 7. JWT with no realm_access and non-list roles (Client A accessing own data) -> 200 OK
        Authentication noRealmOwner = jwtAuth(clientBUuid, null, true);
        Assertions.assertEquals(HttpStatus.OK, controller.getTestsByClient(clientBUuid, noRealmOwner).getStatusCode());
        Jwt nonListRolesJwt = Jwt.withTokenValue("tok-nonlist")
                .header("alg", "none")
                .claim("sub", clientBUuid.toString())
                .claim("realm_access", Map.of("roles", "invalid"))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        Assertions.assertEquals(HttpStatus.OK,
                controller.getTestsByClient(clientBUuid, new JwtAuthenticationToken(nonListRolesJwt, List.of())).getStatusCode());
    }
}
