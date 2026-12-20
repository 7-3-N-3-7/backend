package com.platform.features.clinic;

import com.platform.config.PlatformCacheService;
import com.platform.config.PlatformEventService;
import com.platform.config.SecurityConfig;
import com.platform.core.BaseDomainCore.DomainException;
import com.platform.features.appointment.AppointmentFeature.AppointmentPort;
import com.platform.features.appointment.AppointmentFeature.AppointmentSnapshot;
import com.platform.features.clinic.ClinicDtos.ClientOverviewAppointmentDto;
import com.platform.features.clinic.ClinicDtos.ClientOverviewDto;
import com.platform.features.clinic.ClinicDtos.ClientOverviewHandshakeDto;
import com.platform.features.clinic.ClinicDtos.ClientProfileDto;
import com.platform.features.clinic.ClinicDtos.ClientTherapistHandshakeDto;
import com.platform.features.clinic.ClinicDtos.ClinicDirectoryDto;
import com.platform.features.clinic.ClinicDtos.DeleteServiceResponseDto;
import com.platform.features.clinic.ClinicDtos.HandshakeRequestDto;
import com.platform.features.clinic.ClinicDtos.HandshakeStatusUpdateRequestDto;
import com.platform.features.clinic.ClinicDtos.MeUserContextDto;
import com.platform.features.clinic.ClinicDtos.OnboardingRequestDto;
import com.platform.features.clinic.ClinicDtos.OrganisationDto;
import com.platform.features.clinic.ClinicDtos.ProviderProfileDto;
import com.platform.features.clinic.ClinicDtos.ServiceDto;
import com.platform.features.clinic.ClinicDtos.ServiceUpsertRequestDto;
import com.platform.features.clinic.ClinicDtos.TherapistOnboardingRequestDto;
import com.platform.features.clinic.ClinicDtos.TherapistOverviewAppointmentDto;
import com.platform.features.clinic.ClinicDtos.TherapistOverviewClientDto;
import com.platform.features.clinic.ClinicDtos.TherapistOverviewDto;
import com.platform.features.clinic.ClinicEntities.ClientProfile;
import com.platform.features.clinic.ClinicEntities.ClientTherapistHandshake;
import com.platform.features.clinic.ClinicEntities.Organisation;
import com.platform.features.clinic.ClinicEntities.ProviderProfile;
import com.platform.features.clinic.ClinicEntities.Service;
import com.platform.features.journal.JournalFeature.JournalEntrySnapshot;
import com.platform.features.journal.JournalFeature.JournalPort;
import com.platform.features.psychotraumatology.PsychotraumatologyFeature.Pcl5TestSnapshot;
import com.platform.features.psychotraumatology.PsychotraumatologyFeature.PsychotraumatologyPort;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.filter.OncePerRequestFilter;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Currency;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;

public class ClinicPlatformServiceTest {

    private ClientProfileRepository clientProfileRepository;
    private OrganisationRepository organisationRepository;
    private ProviderProfileRepository providerProfileRepository;
    private ServiceRepository serviceRepository;
    private HandshakeRepository handshakeRepository;
    private ClinicPlatformService service;
    private ClinicPlatformController controller;

    @BeforeEach
    public void setUp() {
        clientProfileRepository = Mockito.mock(ClientProfileRepository.class);
        organisationRepository = Mockito.mock(OrganisationRepository.class);
        providerProfileRepository = Mockito.mock(ProviderProfileRepository.class);
        serviceRepository = Mockito.mock(ServiceRepository.class);
        handshakeRepository = Mockito.mock(HandshakeRepository.class);

        Mockito.when(clientProfileRepository.save(any(ClientProfile.class))).thenAnswer(i -> i.getArgument(0));
        Mockito.when(organisationRepository.save(any(Organisation.class))).thenAnswer(i -> {
            Organisation o = i.getArgument(0);
            o.setId(UUID.randomUUID());
            return o;
        });
        Mockito.when(providerProfileRepository.save(any(ProviderProfile.class))).thenAnswer(i -> {
            ProviderProfile p = i.getArgument(0);
            p.setId(UUID.randomUUID());
            return p;
        });
        Mockito.when(serviceRepository.save(any(Service.class))).thenAnswer(i -> {
            Service s = i.getArgument(0);
            s.setId(UUID.randomUUID());
            return s;
        });
        Mockito.when(handshakeRepository.save(any(ClientTherapistHandshake.class))).thenAnswer(i -> {
            ClientTherapistHandshake h = i.getArgument(0);
            if (h.getId() == null) h.setId(UUID.randomUUID());
            return h;
        });

        service = new ClinicPlatformService(
                clientProfileRepository,
                organisationRepository,
                providerProfileRepository,
                serviceRepository,
                handshakeRepository
        );
        controller = new ClinicPlatformController(service);
    }

    @Test
    public void testClientProfileCreateAndUpdateAndGet() {
        UUID userId = UUID.randomUUID();
        ClientProfile profile = new ClientProfile(userId, "Anna Jensen", "1992-05-14", "Nørrebrogade 10", "2200", "+4512345678", "anna@example.com");
        profile.setId(UUID.randomUUID());

        ClientProfileDto dtoRecord = service.toDto(profile);
        Assertions.assertEquals(profile.getId(), dtoRecord.id());
        Assertions.assertEquals(userId, dtoRecord.userId());
        Assertions.assertEquals(profile.getId(), service.toEntity(dtoRecord).getId());
        Assertions.assertNull(service.toDto(null));
        Assertions.assertNull(service.toEntity(null));

        Mockito.when(clientProfileRepository.findByUserId(userId)).thenReturn(Optional.empty());
        ResponseEntity<ClientProfileDto> created = controller.savePublicClientProfile(dtoRecord);
        Assertions.assertEquals(HttpStatus.CREATED, created.getStatusCode());
        Assertions.assertEquals("Anna Jensen", created.getBody().fullName());

        // Update existing
        Mockito.when(clientProfileRepository.findByUserId(userId)).thenReturn(Optional.of(profile));
        ClientProfileDto updatedReq = new ClientProfileDto(null, userId, "Anna K. Jensen", "1992-05-14", "Østerbrogade 20", "2100", "+4587654321", "anna2@example.com");
        ResponseEntity<ClientProfileDto> updated = controller.savePublicClientProfile(updatedReq);
        Assertions.assertEquals(HttpStatus.OK, updated.getStatusCode());
        Assertions.assertEquals("Anna K. Jensen", updated.getBody().fullName());
        Assertions.assertEquals("2100", updated.getBody().postalCode());

        // Null userId auto-generates
        ClientProfileDto nullUserReq = new ClientProfileDto(null, null, "Auto User", null, null, null, null, null);
        ResponseEntity<ClientProfileDto> autoCreated = controller.savePublicClientProfile(nullUserReq);
        Assertions.assertNotNull(autoCreated.getBody().userId());

        // Get found & not found
        Assertions.assertEquals(HttpStatus.OK, controller.getClientProfile(userId).getStatusCode());
        Assertions.assertEquals(HttpStatus.NOT_FOUND, controller.getClientProfile(UUID.randomUUID()).getStatusCode());
    }

    @Test
    public void testTherapistOnboardingAndOrganisations() {
        Mockito.when(organisationRepository.findAll()).thenReturn(List.of(new Organisation("12345678", "Nordic Mind Clinic")));
        Assertions.assertEquals(1, controller.getOrganisations().getBody().size());

        // Missing CVR throws 400 (both null payload and non-null payload with null/blank cvrNumber)
        Assertions.assertThrows(DomainException.class, () -> controller.onboardTherapist(null));
        Assertions.assertThrows(DomainException.class, () -> controller.onboardTherapist(
                new TherapistOnboardingRequestDto(null, null, null, null, null, null, null, null, null, null, null, null, null, null)
        ));
        Assertions.assertThrows(DomainException.class, () -> controller.onboardTherapist(
                new TherapistOnboardingRequestDto(null, null, "   ", null, null, null, null, null, null, null, null, null, null, null)
        ));

        // Missing org name for new CVR throws 400
        Mockito.when(organisationRepository.findByCvrNumber("99999999")).thenReturn(Optional.empty());
        Assertions.assertThrows(DomainException.class, () -> controller.onboardTherapist(
                new TherapistOnboardingRequestDto(null, null, "99999999", null, null, null, null, null, null, null, null, null, null, null)
        ));

        // Create new Organisation & ProviderProfile
        UUID userUuid = UUID.randomUUID();
        TherapistOnboardingRequestDto payload = new TherapistOnboardingRequestDto(
                userUuid.toString(),
                "Dr. Maja Holm",
                "87654321",
                "Københavns Psykoterapi ApS",
                null, null, null, null, null, null, null,
                "Specialist i traumer",
                null,
                "{\"mon_fri\":\"08:00-16:00\"}"
        );

        Mockito.when(organisationRepository.findByCvrNumber("87654321")).thenReturn(Optional.empty());
        Mockito.when(providerProfileRepository.findByUserUuid(userUuid)).thenReturn(Optional.empty());

        ResponseEntity<ProviderProfileDto> onboarded = controller.onboardTherapist(payload);
        Assertions.assertEquals(HttpStatus.OK, onboarded.getStatusCode());
        Assertions.assertEquals("Dr. Maja Holm", onboarded.getBody().displayName());
        Assertions.assertEquals("87654321", onboarded.getBody().organisation().cvrNumber());

        // Join existing Organisation
        Organisation existingOrg = new Organisation("87654321", "Københavns Psykoterapi ApS");
        existingOrg.setId(UUID.randomUUID());
        Mockito.when(organisationRepository.findByCvrNumber("87654321")).thenReturn(Optional.of(existingOrg));
        ResponseEntity<ProviderProfileDto> joined = controller.onboardTherapist(
                new TherapistOnboardingRequestDto(null, null, "87654321", null, null, null, null, null, null, null, null, null, null, null)
        );
        Assertions.assertEquals(HttpStatus.OK, joined.getStatusCode());

        // Test authenticated client onboarding via onboardTherapist(payload, auth)
        UUID upgradingClientUuid = UUID.randomUUID();
        Jwt clientJwt = Jwt.withTokenValue("client-tok")
                .header("alg", "none")
                .claim("sub", upgradingClientUuid.toString())
                .claim("realm_access", Map.of("roles", List.of("client")))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        Authentication clientAuth = new JwtAuthenticationToken(
                clientJwt,
                List.of(new SimpleGrantedAuthority("ROLE_client"))
        );

        ResponseEntity<ProviderProfileDto> upgraded = controller.onboardTherapist(
                new TherapistOnboardingRequestDto(null, null, "87654321", null, null, null, null, null, null, null, null, null, null, null),
                clientAuth
        );
        Assertions.assertEquals(HttpStatus.OK, upgraded.getStatusCode());
        Assertions.assertEquals(upgradingClientUuid, upgraded.getBody().userUuid());
    }

    @Test
    public void testServiceCatalogCreateAndToggle() {
        UUID providerId = UUID.randomUUID();
        UUID therapistUuid = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();
        ProviderProfile provider = new ProviderProfile();
        provider.setId(providerId);
        provider.setUserUuid(therapistUuid);
        provider.setWorkingHoursJson("Man-Fre 09:00 - 17:00");
        Organisation org = new Organisation("12345678", "Clinic");
        org.setId(orgId);
        org.setIban("DK5000400440116243");
        provider.setOrganisation(org);

        ClientProfile clientProfile = new ClientProfile();
        clientProfile.setUserId(therapistUuid);
        clientProfile.setFullName("Test Therapist");
        clientProfile.setHomeAddress("Strandvejen 10");
        clientProfile.setPostalCode("2100");
        clientProfile.setPhoneNumber("+4512345678");

        Mockito.when(providerProfileRepository.findById(providerId)).thenReturn(Optional.of(provider));
        Mockito.when(providerProfileRepository.findByUserUuid(therapistUuid)).thenReturn(Optional.of(provider));
        Mockito.when(clientProfileRepository.findByUserId(therapistUuid)).thenReturn(Optional.of(clientProfile));
        Mockito.when(organisationRepository.findById(orgId)).thenReturn(Optional.of(org));

        ServiceUpsertRequestDto req = new ServiceUpsertRequestDto(
                "Traumeterapi (PCL-5 Opfølgning)", null,
                "Individuel session", null,
                60, 2.0, null, "Klinik / Online",
                null, null, null, null,
                providerId.toString(), orgId.toString()
        );

        ResponseEntity<ServiceDto> created = controller.createService(req);
        Assertions.assertEquals(HttpStatus.CREATED, created.getStatusCode());
        ServiceDto svcDto = created.getBody();
        Assertions.assertTrue(svcDto.isActive());
        Assertions.assertEquals(60, svcDto.durationMinutes());

        // Cover payload == null in createService with onboarded therapist auth + nameDa fallback
        Jwt therapistJwt = Jwt.withTokenValue("tok-svc")
                .header("alg", "none")
                .claim("sub", therapistUuid.toString())
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        Authentication therapistAuth = Mockito.mock(Authentication.class);
        Mockito.when(therapistAuth.getPrincipal()).thenReturn(therapistJwt);
        Assertions.assertNotNull(service.createService(null, therapistAuth));
        Assertions.assertNotNull(service.createService(
                new ServiceUpsertRequestDto(null, "Dansk Ydelse", null, null, null, null, null, null, null, null, null, null, providerId.toString(), orgId.toString()),
                therapistAuth
        ));

        Service svc = new Service();
        svc.setId(svcDto.id());
        svc.setName(svcDto.name());
        svc.setIsActive(true);
        svc.setDurationMinutes(60);
        svc.setProvider(provider);
        svc.setOrganisation(org);
        Mockito.when(serviceRepository.findById(svc.getId())).thenReturn(Optional.of(svc));
        ResponseEntity<ServiceDto> toggled = controller.toggleServiceActive(svc.getId());
        Assertions.assertFalse(toggled.getBody().isActive());

        Mockito.when(serviceRepository.findAll()).thenReturn(List.of(svc));
        Assertions.assertEquals(1, controller.getAllServices().getBody().size());

        Assertions.assertThrows(DomainException.class, () -> controller.toggleServiceActive(UUID.randomUUID()));
    }

    @Test
    public void testHandshakesLifecycle() {
        UUID clientUuid = UUID.randomUUID();
        UUID therapistUuid = UUID.randomUUID();

        ClientTherapistHandshakeDto req = new ClientTherapistHandshakeDto(
                null, clientUuid, "Anna Jensen", therapistUuid, "Dr. Maja Holm", "Nordic Mind", "ACTIVE",
                null, null, null, null, null, null, null, null, null
        );
        Mockito.when(handshakeRepository.findByClientUuidAndTherapistUuid(clientUuid, therapistUuid)).thenReturn(Optional.empty());
        ResponseEntity<ClientTherapistHandshakeDto> created = controller.createOrUpdateHandshake(req);
        Assertions.assertEquals(HttpStatus.CREATED, created.getStatusCode());
        Assertions.assertNotNull(created.getBody().grantedAt());

        // Existing handshake update
        UUID handshakeId = created.getBody().id();
        ClientTherapistHandshake existingEntity = new ClientTherapistHandshake(
                clientUuid, "Anna Jensen", therapistUuid, "Dr. Maja Holm", "Nordic Mind", "ACTIVE"
        );
        existingEntity.setClientUuid(clientUuid);
        existingEntity.setTherapistUuid(therapistUuid);
        existingEntity.setId(handshakeId);
        existingEntity.setGrantedAt(created.getBody().grantedAt());
        Mockito.when(handshakeRepository.findByClientUuidAndTherapistUuid(clientUuid, therapistUuid)).thenReturn(Optional.of(existingEntity));
        ResponseEntity<ClientTherapistHandshakeDto> reActivated = controller.createOrUpdateHandshake(req);
        Assertions.assertEquals(HttpStatus.OK, reActivated.getStatusCode());

        // Revoke & Accept via PATCH
        Mockito.when(handshakeRepository.findById(handshakeId)).thenReturn(Optional.of(existingEntity));
        ResponseEntity<ClientTherapistHandshakeDto> revoked = controller.updateHandshakeStatus(
                handshakeId, new HandshakeStatusUpdateRequestDto("REVOKED", null, null, null, null, null, null, null)
        );
        Assertions.assertEquals("REVOKED", revoked.getBody().status());
        Assertions.assertNotNull(revoked.getBody().revokedAt());

        ResponseEntity<ClientTherapistHandshakeDto> accepted = controller.updateHandshakeStatus(
                handshakeId, new HandshakeStatusUpdateRequestDto("ACTIVE", null, null, null, null, null, null, null)
        );
        Assertions.assertEquals("ACTIVE", accepted.getBody().status());
        Assertions.assertNull(accepted.getBody().revokedAt());

        Mockito.when(handshakeRepository.findByClientUuid(clientUuid)).thenReturn(List.of(existingEntity));
        Mockito.when(handshakeRepository.findByTherapistUuid(therapistUuid)).thenReturn(List.of(existingEntity));
        Assertions.assertEquals(1, controller.getClientHandshakes(clientUuid).getBody().size());
        Assertions.assertEquals(1, controller.getTherapistHandshakes(therapistUuid).getBody().size());

        Assertions.assertThrows(DomainException.class, () -> controller.updateHandshakeStatus(
                UUID.randomUUID(), new HandshakeStatusUpdateRequestDto("REVOKED", null, null, null, null, null, null, null)
        ));
    }

    @Test
    public void testClinicMeDirectoryAndOverviews() {
        AppointmentPort appointmentRepository = Mockito.mock(AppointmentPort.class);
        JournalPort journalEntryRepository = Mockito.mock(JournalPort.class);
        PsychotraumatologyPort pcl5Repository = Mockito.mock(PsychotraumatologyPort.class);

        ClinicPlatformService fullService = new ClinicPlatformService(
                clientProfileRepository,
                organisationRepository,
                providerProfileRepository,
                serviceRepository,
                handshakeRepository,
                appointmentRepository,
                journalEntryRepository,
                pcl5Repository
        );
        ClinicPlatformController fullController = new ClinicPlatformController(fullService);

        // 1. /clinic/me with null auth throws 401
        Assertions.assertThrows(DomainException.class, () -> fullController.getCurrentUserContext(null));

        // 2. /clinic/me with JWT containing therapist + admin roles and existing ClientProfile + ProviderProfile
        UUID userUuid = UUID.randomUUID();
        ClientProfile existingCp = new ClientProfile(userUuid, "Bo Jensen", "1984-02-24", "Bredgade 45", "1260", "+4540112233", "bjens@mail.com");
        ProviderProfile existingPp = new ProviderProfile();
        existingPp.setId(UUID.randomUUID());
        existingPp.setUserUuid(userUuid);
        existingPp.setDisplayName("Bo Jensen (Aut. Psykolog)");

        Mockito.when(clientProfileRepository.findByUserId(userUuid)).thenReturn(Optional.of(existingCp));
        Mockito.when(providerProfileRepository.findByUserUuid(userUuid)).thenReturn(Optional.of(existingPp));

        Jwt jwt = Jwt.withTokenValue("tok")
                .header("alg", "none")
                .claim("sub", userUuid.toString())
                .claim("preferred_username", "bjens")
                .claim("name", "Bo Jensen")
                .claim("email", "bjens@mail.com")
                .claim("realm_access", Map.of("roles", List.of("therapist", "admin")))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        Authentication auth = Mockito.mock(Authentication.class);
        Mockito.when(auth.getPrincipal()).thenReturn(jwt);

        ResponseEntity<MeUserContextDto> meTherapist = fullController.getCurrentUserContext(auth);
        Assertions.assertTrue(meTherapist.getBody().isTherapist());
        Assertions.assertTrue(meTherapist.getBody().isAdmin());
        Assertions.assertNotNull(meTherapist.getBody().userUuid());
        Assertions.assertEquals("bjens", meTherapist.getBody().username());
        Assertions.assertNotNull(meTherapist.getBody().roles());
        Assertions.assertNotNull(meTherapist.getBody().clientProfile());
        Assertions.assertNotNull(meTherapist.getBody().providerProfile());
        Assertions.assertNotNull(meTherapist.getBody().canCreateServices());
        Assertions.assertNotNull(meTherapist.getBody().missingProfileFields());

        // 3. /clinic/me with invalid UUID subject throws 401
        Jwt invalidSubJwt = Jwt.withTokenValue("tok-invalid")
                .header("alg", "none")
                .claim("sub", "invalid-uuid")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        Authentication invalidSubAuth = Mockito.mock(Authentication.class);
        Mockito.when(invalidSubAuth.getPrincipal()).thenReturn(invalidSubJwt);
        Assertions.assertThrows(DomainException.class, () -> fullController.getCurrentUserContext(invalidSubAuth));

        // 4. /clinic/me with valid UUID, blank claim, and UPPERCASE roles
        UUID edgeUuid = UUID.randomUUID();
        Mockito.when(clientProfileRepository.findByUserId(edgeUuid)).thenReturn(Optional.empty());
        Mockito.when(providerProfileRepository.findByUserUuid(edgeUuid)).thenReturn(Optional.empty());
        Jwt edgeJwt = Jwt.withTokenValue("tok2")
                .header("alg", "none")
                .claim("sub", edgeUuid.toString())
                .claim("preferred_username", "   ")
                .claim("realm_access", Map.of("roles", List.of("THERAPIST", "ADMIN")))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        Authentication edgeAuth = Mockito.mock(Authentication.class);
        Mockito.when(edgeAuth.getPrincipal()).thenReturn(edgeJwt);
        ResponseEntity<MeUserContextDto> meEdge = fullController.getCurrentUserContext(edgeAuth);
        Assertions.assertTrue(meEdge.getBody().isTherapist());
        Assertions.assertTrue(meEdge.getBody().isAdmin());

        // 5. /clinic/me with non-Jwt principal throws 401 & JWT without realm_access succeeds
        Authentication stringAuth = Mockito.mock(Authentication.class);
        Mockito.when(stringAuth.getPrincipal()).thenReturn("anonymousUser");
        Assertions.assertThrows(DomainException.class, () -> fullController.getCurrentUserContext(stringAuth));

        Jwt noRealmJwt = Jwt.withTokenValue("tok3")
                .header("alg", "none")
                .claim("sub", userUuid.toString())
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        Authentication noRealmAuth = Mockito.mock(Authentication.class);
        Mockito.when(noRealmAuth.getPrincipal()).thenReturn(noRealmJwt);
        Assertions.assertEquals(HttpStatus.OK, fullController.getCurrentUserContext(noRealmAuth).getStatusCode());

        // 6. /clinic/directory
        Organisation org = new Organisation("39485712", "Nordic Mind");
        org.setId(UUID.randomUUID());
        existingPp.setOrganisation(org);
        Service svc = new Service();
        svc.setId(UUID.randomUUID());
        svc.setName("EMDR Terapi");
        svc.setPrice(2.0);
        svc.setLocation("København K");
        svc.setProvider(existingPp);
        svc.setOrganisation(org);

        Service orgOnlySvc = new Service();
        orgOnlySvc.setId(UUID.randomUUID());
        orgOnlySvc.setName("Fælles Klinikydelse");
        orgOnlySvc.setOrganisation(org);

        Mockito.when(organisationRepository.findAll()).thenReturn(List.of(org));
        Mockito.when(providerProfileRepository.findAll()).thenReturn(List.of(existingPp, new ProviderProfile()));
        Mockito.when(serviceRepository.findAll()).thenReturn(List.of(svc, orgOnlySvc, new Service()));

        ResponseEntity<ClinicDirectoryDto> dirResp = fullController.getMarketplaceDirectory();
        Assertions.assertEquals(HttpStatus.OK, dirResp.getStatusCode());
        Assertions.assertNotNull(dirResp.getBody().organisations());
        Assertions.assertNotNull(dirResp.getBody().providers());
        Assertions.assertNotNull(dirResp.getBody().services());

        // Also test handshake name resolution when clientName/therapistName are null
        UUID enrichClientUuid = UUID.randomUUID();
        ClientProfile enrichCp = new ClientProfile(enrichClientUuid, "Anders Sand", "1993-04-18", "Vej 1", "2100", "+4511223344", "a@b.dk");
        Mockito.when(clientProfileRepository.findByUserId(enrichClientUuid)).thenReturn(Optional.of(enrichCp));
        ClientTherapistHandshakeDto bareHandshake = new ClientTherapistHandshakeDto(
                null, enrichClientUuid, null, userUuid, null, null, "PENDING",
                null, null, null, null, null, null, null, null, null
        );
        Mockito.when(handshakeRepository.findByClientUuidAndTherapistUuid(enrichClientUuid, userUuid)).thenReturn(Optional.empty());
        ResponseEntity<ClientTherapistHandshakeDto> enrichedHandshake = fullController.createOrUpdateHandshake(bareHandshake);
        Assertions.assertEquals("Anders Sand", enrichedHandshake.getBody().clientName());
        Assertions.assertEquals("Bo Jensen (Aut. Psykolog)", enrichedHandshake.getBody().therapistName());
        Assertions.assertEquals("Nordic Mind", enrichedHandshake.getBody().organisationName());

        // 7. /clinic/client/{clientUuid}/overview
        UUID clientUuid = UUID.randomUUID();
        UUID unknownTherapistUuid = UUID.randomUUID();
        UUID noOrgTherapistUuid = UUID.randomUUID();
        ProviderProfile noOrgProvider = new ProviderProfile();
        noOrgProvider.setUserUuid(noOrgTherapistUuid);
        noOrgProvider.setDisplayName("Dr. Solo");
        Mockito.when(providerProfileRepository.findAll()).thenReturn(List.of(existingPp, noOrgProvider, new ProviderProfile()));

        AppointmentSnapshot apt1 = new AppointmentSnapshot(
                UUID.randomUUID(), clientUuid, userUuid, svc.getId(),
                "EMDR Session", null,
                LocalDateTime.now().plusDays(1), LocalDateTime.now().plusDays(1).plusHours(1),
                "SCHEDULED", null, null
        );

        AppointmentSnapshot apt2 = new AppointmentSnapshot(
                UUID.randomUUID(), clientUuid, unknownTherapistUuid, null,
                "Fallback Session", null,
                LocalDateTime.now().plusDays(2), LocalDateTime.now().plusDays(2).plusHours(1),
                "CANCELLED", null, null
        );

        AppointmentSnapshot apt3 = new AppointmentSnapshot(
                UUID.randomUUID(), clientUuid, noOrgTherapistUuid, UUID.randomUUID(),
                "Solo Session", null,
                LocalDateTime.now().plusDays(1), LocalDateTime.now().plusDays(1).plusHours(2),
                "SCHEDULED", null, null
        );

        Mockito.when(appointmentRepository.findSnapshotsByClientUuid(clientUuid)).thenReturn(List.of(apt1, apt2, apt3));

        ClientTherapistHandshake hs1 = new ClientTherapistHandshake(clientUuid, "Anders", userUuid, "Bo", "Nordic Mind", "ACTIVE");
        hs1.setId(UUID.randomUUID());
        ClientTherapistHandshake hs2 = new ClientTherapistHandshake(clientUuid, "Anders", unknownTherapistUuid, null, null, "PENDING");
        hs2.setId(UUID.randomUUID());
        ClientTherapistHandshake hs3 = new ClientTherapistHandshake(clientUuid, "Anders", noOrgTherapistUuid, "Solo", "Solo", "REVOKED");
        hs3.setId(UUID.randomUUID());
        Mockito.when(handshakeRepository.findByClientUuid(clientUuid)).thenReturn(List.of(hs1, hs2, hs3));

        JournalEntrySnapshot je = new JournalEntrySnapshot(
                UUID.randomUUID(), "Titel", "Tekst", 9, false, List.of(),
                clientUuid, null, "main", LocalDateTime.now(), null
        );
        Mockito.when(journalEntryRepository.findSnapshotsByClientUuidOrderByTimestampDesc(clientUuid)).thenReturn(List.of(je));

        Pcl5TestSnapshot pcl = new Pcl5TestSnapshot(
                UUID.randomUUID(), clientUuid, null, "PCL-5", 24, "Moderate Symptoms", "{}", LocalDateTime.now()
        );
        Mockito.when(pcl5Repository.findSnapshotsByClientUuid(clientUuid)).thenReturn(List.of(pcl));

        ResponseEntity<ClientOverviewDto> clientOverview = fullController.getClientOverview(clientUuid);
        Assertions.assertEquals(HttpStatus.OK, clientOverview.getStatusCode());
        Assertions.assertEquals(3, clientOverview.getBody().appointments().size());
        Assertions.assertEquals(3, clientOverview.getBody().services().size());
        Assertions.assertNotNull(clientOverview.getBody().handshakes());
        Assertions.assertNotNull(clientOverview.getBody().journals());
        Assertions.assertNotNull(clientOverview.getBody().pcl5Tests());
        Assertions.assertNotNull(clientOverview.getBody().providers());
        ClientOverviewAppointmentDto ovApt0 = clientOverview.getBody().appointments().get(0);
        Assertions.assertEquals("EMDR Session", ovApt0.title());
        Assertions.assertEquals("SCHEDULED", ovApt0.status());
        Assertions.assertEquals("DKK", ovApt0.currency());
        Assertions.assertNotNull(ovApt0.id());
        Assertions.assertNotNull(ovApt0.clientUuid());
        Assertions.assertNotNull(ovApt0.therapistUuid());
        Assertions.assertNotNull(ovApt0.serviceId());
        Assertions.assertNotNull(ovApt0.serviceName());
        Assertions.assertNotNull(ovApt0.startTime());
        Assertions.assertNotNull(ovApt0.endTime());
        ClientOverviewHandshakeDto ovHs0 = clientOverview.getBody().handshakes().get(0);
        Assertions.assertEquals("ACTIVE", ovHs0.status());
        Assertions.assertTrue(ovHs0.isCurrentlyValid());
        Assertions.assertNotNull(ovHs0.allowedBranchesList());
        Assertions.assertNotNull(ovHs0.customRestrictionsList());

        // Therapist viewing their own personal client overview must not see their own services
        ResponseEntity<ClientOverviewDto> therapistOwnClientOverview = fullController.getClientOverview(userUuid);
        Assertions.assertEquals(HttpStatus.OK, therapistOwnClientOverview.getStatusCode());
        Assertions.assertEquals(1, therapistOwnClientOverview.getBody().services().size());

        // Also test getClientOverview on 5-arg controller (null optional repos)
        Assertions.assertEquals(HttpStatus.OK, controller.getClientOverview(clientUuid).getStatusCode());

        // 8. /clinic/therapist/{therapistUuid}/overview
        ClientProfile cp1 = new ClientProfile(clientUuid, "Anders Sand", "1993-04-18", "Nørrebrogade", "2200", "+4511223344", "client@mail.com");
        ClientProfile cpNoDob = new ClientProfile();
        UUID client2Uuid = UUID.randomUUID();
        cpNoDob.setUserId(client2Uuid);
        cpNoDob.setFullName("User Test");
        ClientProfile cpSelfTherapist = new ClientProfile(userUuid, "Bo Jensen", "1984-02-24", "Bredgade", "1260", "+4540112233", "bjens@mail.com");
        ClientProfile cpNullUser = new ClientProfile();

        Mockito.when(clientProfileRepository.findAll()).thenReturn(List.of(cp1, cpNoDob, cpSelfTherapist, cpNullUser));
        AppointmentSnapshot aptClient2 = new AppointmentSnapshot(
                UUID.randomUUID(), client2Uuid, userUuid, null,
                null, null,
                LocalDateTime.now().plusDays(3), null,
                "SCHEDULED", null, null
        );
        Mockito.when(appointmentRepository.findSnapshotsByTherapistUuid(userUuid)).thenReturn(List.of(apt1, apt2, apt3, aptClient2));
        Mockito.when(handshakeRepository.findByTherapistUuid(userUuid)).thenReturn(List.of(hs1));
        Mockito.when(journalEntryRepository.findSnapshotsByClientUuidOrderByTimestampDesc(client2Uuid)).thenReturn(List.of());
        Mockito.when(pcl5Repository.findSnapshotsByClientUuid(client2Uuid)).thenReturn(List.of());

        ResponseEntity<TherapistOverviewDto> therapistOverview = fullController.getTherapistOverview(userUuid);
        Assertions.assertEquals(HttpStatus.OK, therapistOverview.getStatusCode());
        List<TherapistOverviewClientDto> roster = therapistOverview.getBody().clients();
        Assertions.assertEquals(2, roster.size());
        Assertions.assertEquals(userUuid, therapistOverview.getBody().therapistUuid());
        Assertions.assertNotNull(therapistOverview.getBody().dailyCounts());
        Assertions.assertNotNull(therapistOverview.getBody().services());
        TherapistOverviewAppointmentDto tApt0 = therapistOverview.getBody().appointments().get(0);
        Assertions.assertEquals("EMDR Session", tApt0.title());
        TherapistOverviewClientDto tCli0 = roster.get(0);
        Assertions.assertNotNull(tCli0.uuid());
        Assertions.assertNotNull(tCli0.handshakeStatus());

        // Non-existing therapist overview & 5-arg controller
        Assertions.assertEquals(HttpStatus.OK, controller.getTherapistOverview(UUID.randomUUID()).getStatusCode());

        // Update client profile endpoint
        Assertions.assertNotNull(fullController.updateClientProfile(service.toDto(cp1)));
    }

    @Test
    public void testKeycloakSoleRoleAuthorityInSecurityConfigAndControllers() throws Exception {
        UUID userUuid = UUID.randomUUID();

        ProviderProfile existingProvider = new ProviderProfile();
        existingProvider.setId(UUID.randomUUID());
        existingProvider.setUserUuid(userUuid);
        existingProvider.setDisplayName("Dr. Keycloak Decides");

        Mockito.when(providerProfileRepository.findByUserUuid(userUuid))
                .thenReturn(Optional.of(existingProvider));
        Mockito.when(clientProfileRepository.findByUserId(userUuid))
                .thenReturn(Optional.empty());

        String bffSecret = "clinic-test-bff-hmac-secret-32-bytes-key";
        SecurityConfig secConfig = new SecurityConfig(true, bffSecret);

        Jwt clientOnlyJwt = Jwt.withTokenValue("client-only-jwt")
                .header("alg", "none")
                .claim("sub", userUuid.toString())
                .claim("realm_access", Map.of("roles", List.of("client")))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        var clientOnlyAuth = secConfig.jwtAuthenticationConverter().convert(clientOnlyJwt);
        Assertions.assertNotNull(clientOnlyAuth);
        Assertions.assertTrue(clientOnlyAuth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_client".equals(a.getAuthority())));
        Assertions.assertFalse(clientOnlyAuth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_therapist".equals(a.getAuthority())));

        ResponseEntity<MeUserContextDto> meClientOnly = controller.getCurrentUserContext(clientOnlyAuth);
        Assertions.assertEquals(HttpStatus.OK, meClientOnly.getStatusCode());
        Assertions.assertFalse(meClientOnly.getBody().isTherapist());

        Jwt keycloakTherapistJwt = Jwt.withTokenValue("kc-therapist-jwt")
                .header("alg", "none")
                .claim("sub", userUuid.toString())
                .claim("realm_access", Map.of("roles", List.of("client", "therapist")))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        var keycloakTherapistAuth = secConfig.jwtAuthenticationConverter().convert(keycloakTherapistJwt);
        Assertions.assertNotNull(keycloakTherapistAuth);
        Assertions.assertTrue(keycloakTherapistAuth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_therapist".equals(a.getAuthority())));

        ResponseEntity<MeUserContextDto> meTherapist = controller.getCurrentUserContext(keycloakTherapistAuth);
        Assertions.assertEquals(HttpStatus.OK, meTherapist.getStatusCode());
        Assertions.assertTrue(meTherapist.getBody().isTherapist());

        Jwt malformedRealmJwt = Jwt.withTokenValue("malformed-jwt")
                .header("alg", "none")
                .claim("sub", userUuid.toString())
                .claim("realm_access", Map.of("roles", "not-a-list"))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        var malformedAuth = secConfig.jwtAuthenticationConverter().convert(malformedRealmJwt);
        Assertions.assertNotNull(malformedAuth);
        Assertions.assertTrue(malformedAuth.getAuthorities().stream()
                .noneMatch(a -> a.getAuthority() != null && a.getAuthority().startsWith("ROLE_")));

        OncePerRequestFilter bffFilter = ReflectionTestUtils.invokeMethod(secConfig, "bffSessionHeaderFilter");
        org.springframework.mock.web.MockHttpServletRequest mockReq = new org.springframework.mock.web.MockHttpServletRequest("GET", "/api/v1/clinic/me");
        org.springframework.mock.web.MockHttpServletResponse mockResp = new org.springframework.mock.web.MockHttpServletResponse();
        FilterChain mockChain = Mockito.mock(FilterChain.class);

        SecurityContextHolder.getContext().setAuthentication(keycloakTherapistAuth);
        bffFilter.doFilter(mockReq, mockResp, mockChain);

        SecurityContextHolder.clearContext();
        String ts = String.valueOf(Instant.now().getEpochSecond());
        String rolesHeader = "client, ,therapist";
        String canonical = SecurityConfig.buildCanonicalBffPayload(userUuid.toString(), null, null, null, rolesHeader, ts);
        String signature = SecurityConfig.computeHmacSha256Hex(bffSecret, canonical);
        mockReq.addHeader(SecurityConfig.HEADER_USER_UUID, userUuid.toString());
        mockReq.addHeader(SecurityConfig.HEADER_ROLES, rolesHeader);
        mockReq.addHeader(SecurityConfig.HEADER_TIMESTAMP, ts);
        mockReq.addHeader(SecurityConfig.HEADER_SIGNATURE, signature);
        bffFilter.doFilter(mockReq, mockResp, mockChain);
        Assertions.assertNotNull(SecurityContextHolder.getContext().getAuthentication());

        Jwt noRealmJwt = Jwt.withTokenValue("tok")
                .header("alg", "none")
                .claim("sub", userUuid.toString())
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        secConfig.jwtAuthenticationConverter().convert(noRealmJwt);
        SecurityContextHolder.clearContext();
    }

    @Test
    public void testCreateServiceProfileValidation() {
        UUID therapistId = UUID.randomUUID();
        UUID providerProfileId = UUID.randomUUID();

        ServiceUpsertRequestDto payloadWithoutProvider = new ServiceUpsertRequestDto(
                "Trauma Therapy", null, "EMDR session", null, 60, 2.0, null,
                "København", null, null, therapistId.toString(), null, null, null
        );

        DomainException ex = Assertions.assertThrows(DomainException.class, () -> controller.createService(payloadWithoutProvider));
        Assertions.assertEquals(400, ex.getStatus());
        Assertions.assertTrue(ex.getMessage().contains("CVR-nummer"));
        Assertions.assertTrue(ex.getMessage().contains("organisationsnavn"));
        Assertions.assertTrue(ex.getMessage().contains("arbejdstider"));
        Assertions.assertTrue(ex.getMessage().contains("hjemmeadresse"));
        Assertions.assertTrue(ex.getMessage().contains("postnummer"));
        Assertions.assertTrue(ex.getMessage().contains("telefonnummer"));
        Assertions.assertTrue(ex.getMessage().contains("IBAN"));

        Organisation org = new Organisation("12345678", "Psykologhuset");
        org.setId(UUID.randomUUID());
        org.setIban("DK5000400440116243");
        ProviderProfile pp = new ProviderProfile();
        pp.setId(providerProfileId);
        pp.setUserUuid(therapistId);
        pp.setOrganisation(org);
        pp.setWorkingHoursJson("Man-Fre 09:00 - 16:00");

        ClientProfile cp = new ClientProfile();
        cp.setUserId(therapistId);
        cp.setFullName("Dr. Jensen");
        cp.setHomeAddress("Vesterbrogade 12");
        cp.setPostalCode("1620");
        cp.setPhoneNumber("+4512345678");

        Mockito.when(providerProfileRepository.findByUserUuid(therapistId)).thenReturn(Optional.of(pp));
        Mockito.when(providerProfileRepository.findById(providerProfileId)).thenReturn(Optional.of(pp));
        Mockito.when(clientProfileRepository.findByUserId(therapistId)).thenReturn(Optional.of(cp));
        Mockito.when(serviceRepository.save(any(Service.class))).thenAnswer(i -> {
            Service s = i.getArgument(0);
            if (s.getId() == null) s.setId(UUID.randomUUID());
            return s;
        });

        ServiceUpsertRequestDto payload = new ServiceUpsertRequestDto(
                "Trauma Therapy", null, "EMDR session", null, 60, 2.0, null,
                "København", null, null, therapistId.toString(), null, providerProfileId.toString(), null
        );
        ResponseEntity<ServiceDto> created = controller.createService(payload);
        Assertions.assertEquals(HttpStatus.CREATED, created.getStatusCode());
        Assertions.assertNotNull(created.getBody());
        Assertions.assertEquals("Trauma Therapy", created.getBody().name());
    }

    @Test
    public void testAdditionalServiceHandshakeAndBranchCoverage() {
        UUID therapistId = UUID.randomUUID();
        UUID providerProfileId = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();
        UUID serviceId = UUID.randomUUID();
        UUID clientUuid = UUID.randomUUID();

        Organisation org = new Organisation("12345678", "Psykologhuset");
        org.setId(orgId);
        org.setAddress("Vesterbrogade 12");
        org.setPostalCode("1620");
        org.setPhoneNumber("+4512345678");
        org.setEmail("info@psykologhuset.dk");
        org.setVideoMeetingUrl("https://meet.jit.si/org-room");
        org.setIban("DK5000400440116243");

        ProviderProfile pp = new ProviderProfile();
        pp.setId(providerProfileId);
        pp.setUserUuid(therapistId);
        pp.setDisplayName("Dr. Jensen");
        pp.setOrganisation(org);
        pp.setWorkingHoursJson("Man-Fre 09:00 - 16:00");

        ClientProfile cp = new ClientProfile(clientUuid, "Anders Sand", "1993-04-18", "Nørrebrogade 10", "2200", "+4511223344", "anders@mail.com");

        Service existingService = new Service();
        existingService.setId(serviceId);
        existingService.setName("Trauma Therapy");
        existingService.setDescription("Desc");
        existingService.setDurationMinutes(60);
        existingService.setPrice(2.0);
        existingService.setLocation("Online Video");
        existingService.setOrganisation(org);
        existingService.setProvider(pp);

        Service duplicateService = new Service();
        duplicateService.setId(UUID.randomUUID());
        duplicateService.setName("Trauma Therapy");
        duplicateService.setDescription("Dup");
        duplicateService.setDurationMinutes(60);
        duplicateService.setPrice(2.0);
        duplicateService.setLocation("Online");
        duplicateService.setOrganisation(org);
        duplicateService.setProvider(pp);

        Mockito.when(organisationRepository.findById(orgId)).thenReturn(Optional.of(org));
        Mockito.when(organisationRepository.findByCvrNumber("12345678")).thenReturn(Optional.of(org));
        Mockito.when(providerProfileRepository.findById(providerProfileId)).thenReturn(Optional.of(pp));
        Mockito.when(providerProfileRepository.findByUserUuid(therapistId)).thenReturn(Optional.of(pp));
        Mockito.when(clientProfileRepository.findByUserId(therapistId)).thenReturn(Optional.of(cp));
        Mockito.when(clientProfileRepository.findByUserId(clientUuid)).thenReturn(Optional.of(cp));
        Mockito.when(serviceRepository.findById(serviceId)).thenReturn(Optional.of(existingService));
        Mockito.when(serviceRepository.findAll()).thenReturn(List.of(existingService, duplicateService));

        TherapistOnboardingRequestDto onboardPayload = new TherapistOnboardingRequestDto(
                "not-a-valid-uuid", null, "12345678", "Psykologhuset Updated",
                "Ny Adresse 1", "1000", "+4599887766", "ny@klinik.dk",
                "https://meet.jit.si/custom-room", null, null, null, null, null
        );
        Assertions.assertEquals(HttpStatus.OK, controller.onboardTherapist(onboardPayload).getStatusCode());

        ServiceUpsertRequestDto createPayload = new ServiceUpsertRequestDto(
                "Trauma Therapy", null, "Updated Desc", null, 60, 3.0, null,
                "Online Video", null, null, null, therapistId.toString(), null, null
        );
        Assertions.assertEquals(HttpStatus.CREATED, controller.createService(createPayload).getStatusCode());

        ServiceUpsertRequestDto updatePayload = new ServiceUpsertRequestDto(
                null, "Trauma Therapy v2", null, "Updated Description Da", 90, null, 4.0,
                "Hjemmebesøg hos klienten", null, true, null, therapistId.toString(),
                providerProfileId.toString(), orgId.toString()
        );
        ResponseEntity<ServiceDto> updatedSvc = controller.updateService(serviceId, updatePayload, null);
        Assertions.assertEquals(HttpStatus.OK, updatedSvc.getStatusCode());
        Assertions.assertEquals(90, updatedSvc.getBody().durationMinutes());

        Assertions.assertThrows(DomainException.class, () -> controller.updateService(UUID.randomUUID(), updatePayload, null));
        Service bareService = new Service();
        UUID bareId = UUID.randomUUID();
        Mockito.when(serviceRepository.findById(bareId)).thenReturn(Optional.of(bareService));
        Assertions.assertThrows(DomainException.class, () -> controller.updateService(bareId, null, null));

        ResponseEntity<DeleteServiceResponseDto> delResp = controller.deleteService(serviceId);
        Assertions.assertEquals(HttpStatus.OK, delResp.getStatusCode());
        Assertions.assertEquals(serviceId, delResp.getBody().deletedId());
        Assertions.assertTrue(delResp.getBody().deletedCount() >= 1);
        Assertions.assertThrows(DomainException.class, () -> controller.deleteService(UUID.randomUUID()));

        ClientTherapistHandshake hs = new ClientTherapistHandshake(clientUuid, "Anders", therapistId, "Dr. Jensen", "Psykologhuset", "ACTIVE");
        hs.setId(UUID.randomUUID());
        hs.setValidFrom(LocalDate.now().minusDays(5));
        hs.setValidTo(LocalDate.now().plusDays(5));
        hs.setHistoryStartDate(LocalDate.now().minusDays(10));
        hs.setHistoryEndDate(LocalDate.now().plusDays(10));
        Assertions.assertTrue(hs.isCurrentlyValid());
        Assertions.assertTrue(hs.isCommitInHistoricalRange(null));
        Assertions.assertTrue(hs.isCommitInHistoricalRange(Instant.now()));
        Assertions.assertFalse(hs.isCommitInHistoricalRange(Instant.now().minusSeconds(86400 * 30)));
        Assertions.assertFalse(hs.isCommitInHistoricalRange(Instant.now().plusSeconds(86400 * 30)));

        hs.setValidFrom(LocalDate.now().plusDays(1));
        Assertions.assertFalse(hs.isCurrentlyValid());
        hs.setValidFrom(LocalDate.now().minusDays(5));
        hs.setValidTo(LocalDate.now().minusDays(1));
        Assertions.assertFalse(hs.isCurrentlyValid());
        hs.setStatus("REVOKED");
        Assertions.assertFalse(hs.isCurrentlyValid());

        Mockito.when(handshakeRepository.findById(hs.getId())).thenReturn(Optional.of(hs));
        controller.updateHandshakeStatus(hs.getId(), new HandshakeStatusUpdateRequestDto(
                "ACTIVE", "2026-01-01", "2026-12-31", "2026-01-01", "2026-12-31", null, null, null
        ));
        controller.updateHandshakeStatus(hs.getId(), new HandshakeStatusUpdateRequestDto(
                null, "", "", "", "", null, null, null
        ));

        hs.setValidFrom(LocalDate.of(2026, 1, 1));
        hs.setValidTo(LocalDate.of(2026, 12, 31));
        hs.setHistoryStartDate(LocalDate.of(2026, 1, 1));
        hs.setHistoryEndDate(LocalDate.of(2026, 12, 31));
        Mockito.when(handshakeRepository.findByClientUuidAndTherapistUuid(clientUuid, therapistId)).thenReturn(Optional.of(hs));
        controller.createOrUpdateHandshake(ClientTherapistHandshakeDto.fromEntity(hs));

        AppointmentPort aptRepo = Mockito.mock(AppointmentPort.class);
        JournalPort entryRepo = Mockito.mock(JournalPort.class);

        AppointmentSnapshot onlineApt = new AppointmentSnapshot(
                UUID.randomUUID(), clientUuid, therapistId, serviceId,
                "Online Session", "Online Video",
                LocalDateTime.now().plusDays(1), LocalDateTime.now().plusDays(1).plusHours(1),
                "SCHEDULED", null, null
        );

        AppointmentSnapshot homeVisitApt = new AppointmentSnapshot(
                UUID.randomUUID(), clientUuid, therapistId, null,
                "Hjemmebesøg", "Hjemmebesøg hos klienten",
                LocalDateTime.now().plusDays(2), LocalDateTime.now().plusDays(2).plusHours(1),
                "SCHEDULED", null, null
        );

        AppointmentSnapshot blankLocApt = new AppointmentSnapshot(
                UUID.randomUUID(), clientUuid, therapistId, serviceId,
                "Blank Loc", "   ",
                LocalDateTime.now().plusDays(3), LocalDateTime.now().plusDays(3).plusHours(1),
                "SCHEDULED", null, null
        );

        Mockito.when(aptRepo.findSnapshotsByClientUuid(clientUuid)).thenReturn(List.of(onlineApt, homeVisitApt, blankLocApt));
        Mockito.when(aptRepo.findSnapshotsByTherapistUuid(therapistId)).thenReturn(List.of(onlineApt, homeVisitApt, blankLocApt));
        Mockito.when(providerProfileRepository.findAll()).thenReturn(List.of(pp));
        Mockito.when(clientProfileRepository.findAll()).thenReturn(List.of(cp));
        Mockito.when(handshakeRepository.findByClientUuid(clientUuid)).thenReturn(List.of(hs));
        Mockito.when(handshakeRepository.findByTherapistUuid(therapistId)).thenReturn(List.of(hs));

        ClinicPlatformService richService = new ClinicPlatformService(
                clientProfileRepository, organisationRepository, providerProfileRepository,
                serviceRepository, handshakeRepository, aptRepo, entryRepo, null
        );
        ClinicPlatformController richCtrl = new ClinicPlatformController(richService);
        pp.setVideoMeetingUrl("  ");
        richCtrl.getClientOverview(clientUuid);
        richCtrl.getTherapistOverview(therapistId);

        pp.setVideoMeetingUrl("https://meet.jit.si/dr-jensen");
        richCtrl.getClientOverview(clientUuid);
        richCtrl.getTherapistOverview(therapistId);

        Jwt therapistJwt = Jwt.withTokenValue("t-tok")
                .header("alg", "none")
                .claim("sub", therapistId.toString())
                .claim("realm_access", Map.of("roles", List.of("therapist")))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        Authentication therapistAuth = Mockito.mock(Authentication.class);
        Mockito.when(therapistAuth.getPrincipal()).thenReturn(therapistJwt);

        ServiceUpsertRequestDto partialUpdate = new ServiceUpsertRequestDto(
                "Direct Name", null, "Direct Desc", null, null, 800.0, null,
                null, null, null, therapistId.toString(), null, null, null
        );
        richCtrl.updateService(serviceId, partialUpdate, therapistAuth);

        ServiceUpsertRequestDto authOnlyUpdate = new ServiceUpsertRequestDto(
                null, null, null, null, null, null, null, null, null, null, null, null, null, null
        );
        richCtrl.updateService(serviceId, authOnlyUpdate, therapistAuth);
    }

    @Test
    public void testExhaustiveClinicPlatformBranchesAndInfrastructure() {
        UUID therapistUuid = UUID.randomUUID();
        UUID clientUuid = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();
        UUID providerId = UUID.randomUUID();
        UUID serviceId = UUID.randomUUID();

        AppointmentPort aptRepo = Mockito.mock(AppointmentPort.class);
        JournalPort jeRepo = Mockito.mock(JournalPort.class);
        PsychotraumatologyPort pclRepo = Mockito.mock(PsychotraumatologyPort.class);

        ClinicPlatformService cps = new ClinicPlatformService(
                clientProfileRepository, organisationRepository, providerProfileRepository,
                serviceRepository, handshakeRepository, aptRepo, jeRepo, pclRepo
        );

        Authentication nonJwtAuth = Mockito.mock(Authentication.class);
        Mockito.when(nonJwtAuth.getPrincipal()).thenReturn("stringPrincipal");

        Jwt tJwt = Jwt.withTokenValue("tok")
                .header("alg", "none")
                .claim("sub", therapistUuid.toString())
                .claim("realm_access", Map.of("roles", List.of("ROLE_THERAPIST")))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        Authentication tAuth = Mockito.mock(Authentication.class);
        Mockito.when(tAuth.getPrincipal()).thenReturn(tJwt);

        ProviderProfile pp1 = new ProviderProfile();
        pp1.setId(providerId);
        pp1.setUserUuid(therapistUuid);
        pp1.setDisplayName("Dr. 1");
        ProviderProfile pp2 = new ProviderProfile();
        pp2.setId(UUID.randomUUID());
        pp2.setUserUuid(therapistUuid);
        pp2.setDisplayName("Dr. 2");
        Mockito.when(providerProfileRepository.findAll()).thenReturn(List.of(pp1, pp2));

        Service s1 = new Service();
        s1.setId(serviceId);
        s1.setName("Svc 1");
        Service s2 = new Service();
        s2.setId(serviceId);
        s2.setName("Svc 2");
        Mockito.when(serviceRepository.findAll()).thenReturn(List.of(s1, s2));

        ClientProfile cp1 = new ClientProfile(clientUuid, null, "1990-01-01", "   ", "   ", "   ", null);
        ClientProfile cp2 = new ClientProfile(clientUuid, "Dup", "1990-01-01", "Addr", "2100", "123", "e@mail.com");
        Mockito.when(clientProfileRepository.findAll()).thenReturn(List.of(cp1, cp2));
        Mockito.when(clientProfileRepository.findByUserId(clientUuid)).thenReturn(Optional.of(cp1));

        Jwt rolePrefixedJwt = Jwt.withTokenValue("tok")
                .header("alg", "none")
                .claim("sub", clientUuid.toString())
                .claim("preferred_username", "user1")
                .claim("name", "Fallback Name")
                .claim("email", "fallback@mail.com")
                .claim("realm_access", Map.of("roles", List.of("ROLE_therapist", "ROLE_admin")))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        Authentication rolePrefixedAuth = Mockito.mock(Authentication.class);
        Mockito.when(rolePrefixedAuth.getPrincipal()).thenReturn(rolePrefixedJwt);
        MeUserContextDto ctx = cps.getCurrentUserContext(rolePrefixedAuth);
        Assertions.assertEquals("Fallback Name", ctx.fullName());
        Assertions.assertEquals("fallback@mail.com", ctx.email());

        AppointmentSnapshot aptNullStart = new AppointmentSnapshot(
                UUID.randomUUID(), null, therapistUuid, null,
                "No Start", "Hos klient", null, null, "CONFIRMED", null, null
        );
        AppointmentSnapshot aptClientLoc = new AppointmentSnapshot(
                UUID.randomUUID(), clientUuid, therapistUuid, null,
                "Client Loc", "At client home",
                LocalDateTime.now().plusDays(1), LocalDateTime.now().plusDays(1).plusHours(1),
                "CONFIRMED", null, null
        );
        ClientProfile cpNoPostal = new ClientProfile(clientUuid, "Name", "1990-01-01", "Main St 1", "   ", "12345678", "a@b.dk");
        Mockito.when(clientProfileRepository.findAll()).thenReturn(List.of(cpNoPostal, cp2));
        Mockito.when(aptRepo.findSnapshotsByTherapistUuid(therapistUuid)).thenReturn(List.of(aptNullStart, aptClientLoc));
        Mockito.when(providerProfileRepository.findByUserUuid(therapistUuid)).thenReturn(Optional.of(pp1));

        ClientTherapistHandshake activeHs = new ClientTherapistHandshake(clientUuid, "Name", therapistUuid, "Dr", "Org", "ACTIVE");
        Mockito.when(handshakeRepository.findByTherapistUuid(therapistUuid)).thenReturn(List.of(activeHs));
        Mockito.when(jeRepo.findSnapshotsByClientUuidOrderByTimestampDesc(clientUuid)).thenReturn(List.of());
        Mockito.when(pclRepo.findSnapshotsByClientUuid(clientUuid)).thenReturn(List.of());
        cps.getTherapistOverview(therapistUuid);
        controller.getTherapistOverview(therapistUuid);

        TherapistOnboardingRequestDto nullFieldsPayload = new TherapistOnboardingRequestDto(
                "undefined", null, "12345678", "", null, null, null, null, null, null, null, null, null, null
        );
        Organisation existingOrg = new Organisation("12345678", "OrgName");
        existingOrg.setVideoMeetingUrl("https://org-video");
        Mockito.when(organisationRepository.findByCvrNumber("12345678")).thenReturn(Optional.of(existingOrg));
        ProviderProfile existingProfWithVideo = new ProviderProfile();
        existingProfWithVideo.setVideoMeetingUrl("https://personal-video");
        Mockito.when(providerProfileRepository.findByUserUuid(any())).thenReturn(Optional.of(existingProfWithVideo));
        cps.onboardTherapist(nullFieldsPayload, nonJwtAuth);

        TherapistOnboardingRequestDto nullFieldsPayload2 = new TherapistOnboardingRequestDto(
                "null", null, "12345678", "", null, null, null, null, null, null, null, null, null, null
        );
        existingProfWithVideo.setVideoMeetingUrl("   ");
        cps.onboardTherapist(nullFieldsPayload2, null);

        Organisation blankOrg = new Organisation("   ", "   ");
        blankOrg.setAddress("   ");
        blankOrg.setPostalCode("   ");
        blankOrg.setPhoneNumber("   ");
        ProviderProfile blankPp = new ProviderProfile();
        blankPp.setWorkingHoursJson("   ");
        ClientProfile nullFieldsCp = new ClientProfile();
        Assertions.assertEquals(7, cps.getMissingProfileFields(blankPp, blankOrg, nullFieldsCp).size());

        Organisation validOrg = new Organisation("12345678", "Valid Org");
        validOrg.setId(orgId);
        validOrg.setAddress("Addr 1");
        validOrg.setPostalCode("2100");
        validOrg.setPhoneNumber("12345678");
        validOrg.setIban("DK5000400440116243");
        ProviderProfile validPp = new ProviderProfile();
        validPp.setId(providerId);
        validPp.setUserUuid(therapistUuid);
        validPp.setWorkingHoursJson("08:00-16:00");
        validPp.setOrganisation(validOrg);
        Mockito.when(providerProfileRepository.findByUserUuid(therapistUuid)).thenReturn(Optional.of(validPp));
        Mockito.when(providerProfileRepository.findById(providerId)).thenReturn(Optional.of(validPp));

        ServiceUpsertRequestDto createFromJwt = new ServiceUpsertRequestDto(
                "JWT Service", null, null, null, null, null, null, null, null, null,
                "   ", "   ", "   ", "   "
        );
        cps.createService(createFromJwt, tAuth);

        ProviderProfile ppNoUserUuid = new ProviderProfile();
        ppNoUserUuid.setId(providerId);
        ppNoUserUuid.setUserUuid(null);
        ppNoUserUuid.setWorkingHoursJson("08:00-16:00");
        ppNoUserUuid.setOrganisation(validOrg);
        Mockito.when(providerProfileRepository.findById(providerId)).thenReturn(Optional.of(ppNoUserUuid));
        ServiceUpsertRequestDto createViaProviderId = new ServiceUpsertRequestDto(
                "ProviderId Service", null, null, null, null, null, null, null, null, null,
                null, null, providerId.toString(), null
        );
        cps.createService(createViaProviderId, null);

        Service existingSvc = new Service();
        existingSvc.setId(serviceId);
        existingSvc.setProvider(ppNoUserUuid);
        existingSvc.setOrganisation(validOrg);
        Mockito.when(serviceRepository.findById(serviceId)).thenReturn(Optional.of(existingSvc));
        ServiceUpsertRequestDto updMap = new ServiceUpsertRequestDto(
                null, null, null, null, null, null, null, null, null, null,
                "   ", "   ", "   ", "   "
        );
        cps.updateService(serviceId, updMap, null);

        Service nullFieldsSvc = new Service();
        UUID nullFieldsSvcId = UUID.randomUUID();
        nullFieldsSvc.setId(nullFieldsSvcId);
        Service otherNullSvc = new Service();
        otherNullSvc.setId(UUID.randomUUID());
        otherNullSvc.setName("Other");
        Mockito.when(serviceRepository.findById(nullFieldsSvcId)).thenReturn(Optional.of(nullFieldsSvc));
        Mockito.when(serviceRepository.findAll()).thenReturn(List.of(nullFieldsSvc, otherNullSvc));
        cps.deleteService(nullFieldsSvcId);

        Mockito.when(providerProfileRepository.findAll()).thenReturn(List.of(pp1, pp2));
        Mockito.when(serviceRepository.findAll()).thenReturn(List.of(s1, s2));

        AppointmentSnapshot aptNullLoc = new AppointmentSnapshot(
                UUID.randomUUID(), clientUuid, therapistUuid, null, "Null Loc", null,
                LocalDateTime.now(), LocalDateTime.now().plusHours(1), "SCHEDULED", null, null
        );
        AppointmentSnapshot aptVideoLower = new AppointmentSnapshot(
                UUID.randomUUID(), clientUuid, therapistUuid, null, "Video Lower", "video session",
                LocalDateTime.now(), LocalDateTime.now().plusHours(1), "SCHEDULED", null, null
        );
        AppointmentSnapshot aptOnlineNullVideo = new AppointmentSnapshot(
                UUID.randomUUID(), clientUuid, UUID.randomUUID(), null, "Online Null Video", "online session",
                LocalDateTime.now(), LocalDateTime.now().plusHours(1), "SCHEDULED", null, null
        );
        Mockito.when(aptRepo.findSnapshotsByClientUuid(clientUuid)).thenReturn(List.of(aptNullLoc, aptVideoLower, aptOnlineNullVideo));
        cps.getClientOverview(clientUuid);

        UUID unmappedTherapist = UUID.randomUUID();
        UUID unmappedClient = UUID.randomUUID();
        Mockito.when(providerProfileRepository.findByUserUuid(unmappedTherapist)).thenReturn(Optional.empty());
        AppointmentSnapshot aptUnmappedKlient = new AppointmentSnapshot(
                UUID.randomUUID(), unmappedClient, unmappedTherapist, null, "Klient", "Hos klient",
                LocalDateTime.now(), LocalDateTime.now().plusHours(1), "SCHEDULED", null, null
        );
        AppointmentSnapshot aptUnmappedOnline = new AppointmentSnapshot(
                UUID.randomUUID(), unmappedClient, unmappedTherapist, null, "Online", "online",
                LocalDateTime.now(), LocalDateTime.now().plusHours(1), "SCHEDULED", null, null
        );
        AppointmentSnapshot aptUnmappedVideo = new AppointmentSnapshot(
                UUID.randomUUID(), unmappedClient, unmappedTherapist, null, "Video", "video",
                LocalDateTime.now(), LocalDateTime.now().plusHours(1), "SCHEDULED", null, null
        );
        AppointmentSnapshot aptUnmappedNullLoc = new AppointmentSnapshot(
                UUID.randomUUID(), unmappedClient, unmappedTherapist, null, "NullLoc", null,
                LocalDateTime.now(), LocalDateTime.now().plusHours(1), "SCHEDULED", null, null
        );
        ClientProfile cpNullHome = new ClientProfile(clientUuid, "Name", "1990-01-01", null, null, "123", "a@b.dk");
        ClientProfile cpNullPostal = new ClientProfile(therapistUuid, "Name2", "1990-01-01", "Street 1", null, "123", "a@b.dk");
        AppointmentSnapshot aptNullHomeKlient = new AppointmentSnapshot(
                UUID.randomUUID(), clientUuid, unmappedTherapist, null, "NullHome", "klient",
                LocalDateTime.now(), LocalDateTime.now().plusHours(1), "SCHEDULED", null, null
        );
        AppointmentSnapshot aptNullPostalKlient = new AppointmentSnapshot(
                UUID.randomUUID(), therapistUuid, unmappedTherapist, null, "NullPostal", "klient",
                LocalDateTime.now(), LocalDateTime.now().plusHours(1), "SCHEDULED", null, null
        );
        Mockito.when(clientProfileRepository.findAll()).thenReturn(List.of(cpNullHome, cpNullPostal));
        Mockito.when(aptRepo.findSnapshotsByTherapistUuid(unmappedTherapist)).thenReturn(
                List.of(aptUnmappedKlient, aptUnmappedOnline, aptUnmappedVideo, aptUnmappedNullLoc, aptNullHomeKlient, aptNullPostalKlient)
        );
        Mockito.when(handshakeRepository.findByTherapistUuid(unmappedTherapist)).thenReturn(List.of());
        cps.getTherapistOverview(unmappedTherapist);

        ProviderProfile otherPp = new ProviderProfile();
        otherPp.setId(UUID.randomUUID());
        Organisation otherOrg = new Organisation("99999999", "Other Org");
        otherOrg.setId(UUID.randomUUID());
        Service diffProvSvc = new Service();
        diffProvSvc.setId(UUID.randomUUID());
        diffProvSvc.setName("Diff Prov");
        diffProvSvc.setProvider(otherPp);
        diffProvSvc.setOrganisation(otherOrg);
        Mockito.when(serviceRepository.findAll()).thenReturn(List.of(diffProvSvc));
        Mockito.when(providerProfileRepository.findByUserUuid(therapistUuid)).thenReturn(Optional.of(validPp));
        cps.getTherapistOverview(therapistUuid);

        TherapistOnboardingRequestDto blankUuidOnboard = new TherapistOnboardingRequestDto(
                "   ", null, "12345678", null, null, null, null, null, null, null, null, null, null, null
        );
        cps.onboardTherapist(blankUuidOnboard, null);

        Organisation nullCvrAndNameOrg = new Organisation(null, null);
        Assertions.assertFalse(cps.getMissingProfileFields(validPp, nullCvrAndNameOrg, cp2).isEmpty());

        ProviderProfile statefulMockPp = Mockito.mock(ProviderProfile.class);
        Mockito.when(statefulMockPp.getId()).thenReturn(providerId);
        Mockito.when(statefulMockPp.getWorkingHoursJson()).thenReturn("08:00-16:00");
        Mockito.when(statefulMockPp.getOrganisation()).thenReturn(validOrg);
        Mockito.when(statefulMockPp.findIban()).thenReturn(Optional.of("DK5000400440116243"));
        Mockito.when(statefulMockPp.getCurrency()).thenReturn("DKK");
        Mockito.when(statefulMockPp.getUserUuid()).thenReturn(null, therapistUuid, null, therapistUuid);
        Mockito.when(providerProfileRepository.findById(providerId)).thenReturn(Optional.of(statefulMockPp));
        Mockito.when(clientProfileRepository.findByUserId(therapistUuid)).thenReturn(Optional.of(cp2));

        Service sNullName = new Service();
        sNullName.setId(UUID.randomUUID());
        sNullName.setName(null);
        Service sDiffName = new Service();
        sDiffName.setId(UUID.randomUUID());
        sDiffName.setName("Different Name");
        Service sSameNameDiffProv = new Service();
        sSameNameDiffProv.setId(UUID.randomUUID());
        sSameNameDiffProv.setName("ProviderId Service");
        sSameNameDiffProv.setProvider(otherPp);
        sSameNameDiffProv.setOrganisation(validOrg);
        Service sSameNameNullProv = new Service();
        sSameNameNullProv.setId(UUID.randomUUID());
        sSameNameNullProv.setName("ProviderId Service");
        sSameNameNullProv.setProvider(null);
        sSameNameNullProv.setOrganisation(validOrg);
        Service sSameNameDiffOrg = new Service();
        sSameNameDiffOrg.setId(UUID.randomUUID());
        sSameNameDiffOrg.setName("ProviderId Service");
        sSameNameDiffOrg.setProvider(validPp);
        sSameNameDiffOrg.setOrganisation(otherOrg);
        Service sSameNameNullOrg = new Service();
        sSameNameNullOrg.setId(UUID.randomUUID());
        sSameNameNullOrg.setName("ProviderId Service");
        sSameNameNullOrg.setProvider(validPp);
        sSameNameNullOrg.setOrganisation(null);
        Service sSingleMatch = new Service();
        sSingleMatch.setId(serviceId);
        sSingleMatch.setName("ProviderId Service");
        sSingleMatch.setProvider(validPp);
        sSingleMatch.setOrganisation(validOrg);
        Mockito.when(serviceRepository.findAll()).thenReturn(
                List.of(sNullName, sDiffName, sSameNameDiffProv, sSameNameNullProv, sSameNameDiffOrg, sSameNameNullOrg, sSingleMatch)
        );

        cps.createService(createViaProviderId, nonJwtAuth);

        ServiceUpsertRequestDto createBothIds = new ServiceUpsertRequestDto(
                "BothIds Service", null, null, null, null, null, null, null, null, null,
                therapistUuid.toString(), null, providerId.toString(), null
        );
        Mockito.when(providerProfileRepository.findById(providerId)).thenReturn(Optional.of(validPp));
        cps.createService(createBothIds, null);

        UUID unknownProvId = UUID.randomUUID();
        Mockito.when(providerProfileRepository.findById(unknownProvId)).thenReturn(Optional.empty());
        ServiceUpsertRequestDto createBothIdsUnknownProv = new ServiceUpsertRequestDto(
                "BothIds Service", null, null, null, null, null, null, null, null, null,
                therapistUuid.toString(), null, unknownProvId.toString(), null
        );
        cps.createService(createBothIdsUnknownProv, null);

        ProviderProfile ppNoOrg = new ProviderProfile();
        ppNoOrg.setId(providerId);
        ppNoOrg.setUserUuid(therapistUuid);
        ppNoOrg.setWorkingHoursJson("08:00-16:00");
        ppNoOrg.setOrganisation(null);
        Mockito.when(providerProfileRepository.findById(providerId)).thenReturn(Optional.of(ppNoOrg));
        Assertions.assertThrows(DomainException.class, () -> cps.createService(createViaProviderId, null));
        Assertions.assertThrows(DomainException.class, () -> cps.createService(null, null));

        ClinicPlatformService lenientCps = new ClinicPlatformService(
                clientProfileRepository, organisationRepository, providerProfileRepository,
                serviceRepository, handshakeRepository, aptRepo, jeRepo, pclRepo
        ) {
            @Override
            public List<String> getMissingProfileFields(ProviderProfile p, Organisation o, ClientProfile c) {
                return List.of();
            }
        };
        Mockito.when(providerProfileRepository.findById(unknownProvId)).thenReturn(Optional.empty());
        ServiceUpsertRequestDto nullProvOrgPayload = new ServiceUpsertRequestDto(
                "ProviderId Service", null, null, null, null, null, null, null, null, null,
                null, null, unknownProvId.toString(), null
        );
        lenientCps.createService(nullProvOrgPayload, null);

        Mockito.when(providerProfileRepository.findById(providerId)).thenReturn(Optional.of(statefulMockPp));
        existingSvc.setProvider(statefulMockPp);
        existingSvc.setOrganisation(validOrg);
        cps.updateService(serviceId, new ServiceUpsertRequestDto(null, null, null, null, null, null, null, null, null, null, null, null, null, null), nonJwtAuth);

        existingSvc.setProvider(ppNoOrg);
        existingSvc.setOrganisation(null);
        Assertions.assertThrows(DomainException.class, () -> cps.updateService(serviceId, null, null));

        Mockito.when(serviceRepository.findById(serviceId)).thenReturn(Optional.of(sSingleMatch));
        cps.deleteService(serviceId);
        sSingleMatch.setIsActive(false);
        Assertions.assertTrue(cps.toggleServiceActive(serviceId).getIsActive());

        ClientTherapistHandshakeDto hsNullUuids = new ClientTherapistHandshakeDto(
                null, null, null, null, null, null, "REVOKED",
                null, null, null, null, null, null, null, null, null
        );
        Mockito.when(handshakeRepository.findByClientUuidAndTherapistUuid(null, null)).thenReturn(Optional.empty());
        cps.createOrUpdateHandshake(hsNullUuids);

        Mockito.when(providerProfileRepository.findByUserUuid(therapistUuid)).thenReturn(Optional.of(ppNoOrg));
        ClientTherapistHandshakeDto hsRevokedReq = new ClientTherapistHandshakeDto(
                null, clientUuid, null, therapistUuid, null, null, "REVOKED",
                null, null, null, null, null, null, null, null, null
        );
        ClientTherapistHandshake hsExistingWithFields = new ClientTherapistHandshake(clientUuid, "Anders", therapistUuid, "Dr. Jensen", "Org", "ACTIVE");
        Mockito.when(handshakeRepository.findByClientUuidAndTherapistUuid(clientUuid, therapistUuid)).thenReturn(Optional.of(hsExistingWithFields));
        cps.createOrUpdateHandshake(hsRevokedReq);

        UUID hsId = UUID.randomUUID();
        Mockito.when(handshakeRepository.findById(hsId)).thenReturn(Optional.of(hsExistingWithFields));
        cps.updateHandshakeStatus(hsId, null);
        cps.updateHandshakeStatus(hsId, new HandshakeStatusUpdateRequestDto(null, null, null, null, null, null, null, null));
        cps.updateHandshakeStatus(hsId, new HandshakeStatusUpdateRequestDto("   ", null, null, null, null, null, null, null));
        cps.updateHandshakeStatus(hsId, new HandshakeStatusUpdateRequestDto("PENDING", null, null, null, null, null, null, null));

        Jwt noSubJwt = Jwt.withTokenValue("tok")
                .header("alg", "none")
                .claim("iss", "test")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        Authentication noSubAuth = Mockito.mock(Authentication.class);
        Mockito.when(noSubAuth.getPrincipal()).thenReturn(noSubJwt);
        Assertions.assertThrows(DomainException.class, () -> cps.getCurrentUserContext(noSubAuth));

        Organisation orgBlankVideo = new Organisation("12345678", "Org");
        orgBlankVideo.setVideoMeetingUrl("   ");
        ProviderProfile ppBlankVideo = new ProviderProfile();
        ppBlankVideo.setId(providerId);
        ppBlankVideo.setUserUuid(therapistUuid);
        ppBlankVideo.setVideoMeetingUrl("   ");
        ppBlankVideo.setOrganisation(orgBlankVideo);
        Mockito.when(providerProfileRepository.findAll()).thenReturn(List.of(ppBlankVideo));
        Mockito.when(providerProfileRepository.findByUserUuid(therapistUuid)).thenReturn(Optional.of(ppBlankVideo));
        AppointmentSnapshot aptOnlineBlankVideo = new AppointmentSnapshot(
                UUID.randomUUID(), clientUuid, therapistUuid, null, "Online", "online",
                LocalDateTime.now(), LocalDateTime.now().plusHours(1), "SCHEDULED", null, null
        );
        AppointmentSnapshot aptRegularLoc = new AppointmentSnapshot(
                UUID.randomUUID(), clientUuid, therapistUuid, null, "Office", "Kontor",
                LocalDateTime.now(), LocalDateTime.now().plusHours(1), "SCHEDULED", null, null
        );
        Mockito.when(aptRepo.findSnapshotsByClientUuid(clientUuid)).thenReturn(List.of(aptOnlineBlankVideo));
        cps.getClientOverview(clientUuid);

        ClientProfile cpBlankHome = new ClientProfile(clientUuid, "Name", "1990-01-01", "   ", "2100", "123", "a@b.dk");
        Mockito.when(clientProfileRepository.findAll()).thenReturn(List.of(cpBlankHome));
        AppointmentSnapshot aptKlientBlankHome = new AppointmentSnapshot(
                UUID.randomUUID(), clientUuid, therapistUuid, null, "Klient", "klient",
                LocalDateTime.now(), LocalDateTime.now().plusHours(1), "SCHEDULED", null, null
        );
        Mockito.when(aptRepo.findSnapshotsByTherapistUuid(therapistUuid)).thenReturn(List.of(aptOnlineBlankVideo, aptRegularLoc, aptKlientBlankHome));
        cps.getTherapistOverview(therapistUuid);

        AppointmentSnapshot aptHjemmebesog = new AppointmentSnapshot(
                UUID.randomUUID(), clientUuid, therapistUuid, null, "Hjemme", "hjemmebesøg",
                LocalDateTime.now(), LocalDateTime.now().plusHours(1), "SCHEDULED", null, null
        );
        Mockito.when(aptRepo.findSnapshotsByTherapistUuid(therapistUuid)).thenReturn(List.of(aptHjemmebesog));
        cps.getTherapistOverview(therapistUuid);

        Service svcNoProvNoOrg = new Service();
        svcNoProvNoOrg.setId(serviceId);
        svcNoProvNoOrg.setProvider(null);
        svcNoProvNoOrg.setOrganisation(null);
        Mockito.when(serviceRepository.findById(serviceId)).thenReturn(Optional.of(svcNoProvNoOrg));
        Mockito.when(providerProfileRepository.findByUserUuid(therapistUuid)).thenReturn(Optional.of(validPp));
        cps.updateService(serviceId, null, tAuth);

        svcNoProvNoOrg.setProvider(null);
        svcNoProvNoOrg.setOrganisation(null);
        Assertions.assertThrows(DomainException.class, () -> cps.updateService(serviceId, null, null));
        Assertions.assertThrows(DomainException.class, () -> cps.updateService(serviceId, null, nonJwtAuth));

        Jwt nonListRolesJwt = Jwt.withTokenValue("tok3")
                .header("alg", "none")
                .claim("sub", clientUuid.toString())
                .claim("realm_access", Map.of("roles", "invalid"))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        Authentication nonListRolesAuth = Mockito.mock(Authentication.class);
        Mockito.when(nonListRolesAuth.getPrincipal()).thenReturn(nonListRolesJwt);
        Mockito.when(clientProfileRepository.findByUserId(clientUuid)).thenReturn(Optional.of(cp2));
        cps.getCurrentUserContext(nonListRolesAuth);

        Mockito.when(serviceRepository.findById(serviceId)).thenReturn(Optional.of(sSingleMatch));
        controller.updateService(serviceId, new ServiceUpsertRequestDto(
                "Updated 2-arg", null, null, null, null, null, null, null, null, null,
                therapistUuid.toString(), null, null, null
        ));

        validOrg.setCvrNumber("87654321");
        Assertions.assertNull(cp1.getId());
        Assertions.assertNull(s1.getDescription());
        sSingleMatch.setIsActive(null);
        Assertions.assertTrue(sSingleMatch.getIsActive());

        // Currency & IBAN & Handshake restrictions coverage
        Organisation currOrg = new Organisation("11223344", "Currency Clinic");
        currOrg.setCurrency(null);
        Assertions.assertEquals("DKK", currOrg.getCurrency());
        currOrg.setCurrency("   ");
        Assertions.assertEquals("DKK", currOrg.getCurrency());
        currOrg.setCurrency("eur");
        Assertions.assertEquals("EUR", currOrg.getCurrency());
        Assertions.assertEquals(Currency.getInstance("EUR"), currOrg.resolveJavaCurrency());
        ReflectionTestUtils.setField(currOrg, "currency", null);
        Assertions.assertEquals("DKK", currOrg.getCurrency());
        ReflectionTestUtils.setField(currOrg, "currency", "   ");
        Assertions.assertEquals("DKK", currOrg.getCurrency());

        ProviderProfile currPp = new ProviderProfile();
        currPp.setCurrency(null);
        Assertions.assertEquals("DKK", currPp.getCurrency());
        currPp.setCurrency("   ");
        Assertions.assertEquals("DKK", currPp.getCurrency());
        currPp.setCurrency("usd");
        Assertions.assertEquals("USD", currPp.getCurrency());
        Assertions.assertEquals(Currency.getInstance("USD"), currPp.resolveJavaCurrency());
        ReflectionTestUtils.setField(currPp, "currency", null);
        Assertions.assertEquals("DKK", currPp.getCurrency());
        ReflectionTestUtils.setField(currPp, "currency", "   ");
        Assertions.assertEquals("DKK", currPp.getCurrency());

        Service currSvc = new Service();
        currSvc.setCurrency(null);
        Assertions.assertEquals("DKK", currSvc.getCurrency());
        currSvc.setCurrency("   ");
        Assertions.assertEquals("DKK", currSvc.getCurrency());
        currSvc.setCurrency("gbp");
        Assertions.assertEquals("GBP", currSvc.getCurrency());
        Assertions.assertEquals(Currency.getInstance("GBP"), currSvc.resolveJavaCurrency());
        ReflectionTestUtils.setField(currSvc, "currency", null);
        Assertions.assertEquals("DKK", currSvc.getCurrency());
        ReflectionTestUtils.setField(currSvc, "currency", "   ");
        Assertions.assertEquals("DKK", currSvc.getCurrency());

        ClientTherapistHandshake branchHs = new ClientTherapistHandshake();
        branchHs.setAllowedBranches(null);
        Assertions.assertTrue(branchHs.getAllowedBranchesList().isEmpty());
        Assertions.assertTrue(branchHs.isBranchAllowed("any-branch"));
        branchHs.setAllowedBranches("   ");
        Assertions.assertTrue(branchHs.getAllowedBranchesList().isEmpty());
        branchHs.setAllowedBranches(" , branch-1 , , branch-2 ");
        Assertions.assertEquals(List.of("branch-1", "branch-2"), branchHs.getAllowedBranchesList());
        Assertions.assertTrue(branchHs.isBranchAllowed("branch-1"));
        Assertions.assertFalse(branchHs.isBranchAllowed("main"));
        Assertions.assertFalse(branchHs.isBranchAllowed(null));
        Assertions.assertFalse(branchHs.isBranchAllowed("   "));

        branchHs.setCustomRestrictions(null);
        Assertions.assertTrue(branchHs.getCustomRestrictionsList().isEmpty());
        Assertions.assertFalse(branchHs.hasCustomRestriction(null));
        Assertions.assertFalse(branchHs.hasCustomRestriction("   "));
        branchHs.setCustomRestrictions("   ");
        Assertions.assertTrue(branchHs.getCustomRestrictionsList().isEmpty());
        branchHs.setCustomRestrictions(" , NO_MOOD_SCORES , , NO_PCL5_SCORES ");
        Assertions.assertEquals(List.of("NO_MOOD_SCORES", "NO_PCL5_SCORES"), branchHs.getCustomRestrictionsList());
        Assertions.assertTrue(branchHs.hasCustomRestriction("NO_MOOD_SCORES"));
        Assertions.assertFalse(branchHs.hasCustomRestriction("OTHER_FLAG"));

        TherapistOnboardingRequestDto onboardIban = new TherapistOnboardingRequestDto(
                null, null, "12345678", null, null, null, null, null, null, "DK5000400440116243", "EUR", null, null, null
        );
        cps.onboardTherapist(onboardIban, null);

        TherapistOnboardingRequestDto onboardNullIbanCurr = new TherapistOnboardingRequestDto(
                null, null, "12345678", null, null, null, null, null, null, null, null, null, null, null
        );
        ProviderProfile existingProfWithIban = new ProviderProfile();
        existingProfWithIban.setIban("DK1122334455667788");
        existingProfWithIban.setCurrency("SEK");
        Mockito.when(providerProfileRepository.findByUserUuid(any())).thenReturn(Optional.of(existingProfWithIban));
        cps.onboardTherapist(onboardNullIbanCurr, null);

        TherapistOnboardingRequestDto onboardBlankCurr = new TherapistOnboardingRequestDto(
                null, null, "12345678", null, null, null, null, null, null, null, "   ", null, null, null
        );
        ReflectionTestUtils.setField(existingProfWithIban, "iban", null);
        ReflectionTestUtils.setField(existingProfWithIban, "currency", null);
        cps.onboardTherapist(onboardBlankCurr, null);

        TherapistOnboardingRequestDto onboardInvalidCurr = new TherapistOnboardingRequestDto(
                null, null, "12345678", null, null, null, null, null, null, null, "INVALID_CURR", null, null, null
        );
        Assertions.assertThrows(DomainException.class, () -> cps.onboardTherapist(onboardInvalidCurr, null));

        ProviderProfile ppWithIban = new ProviderProfile();
        ppWithIban.setIban("DK5000400440116243");
        ppWithIban.setWorkingHoursJson("09-16");
        Assertions.assertFalse(cps.getMissingProfileFields(ppWithIban, validOrg, cp2).contains("IBAN"));

        ProviderProfile ppBlankIban = new ProviderProfile();
        ppBlankIban.setIban("   ");
        Organisation orgNullIban = new Organisation("12345678", "Org");
        orgNullIban.setIban(null);
        Assertions.assertTrue(cps.getMissingProfileFields(ppBlankIban, orgNullIban, cp2).contains("IBAN"));

        ServiceUpsertRequestDto createBlankCurr = new ServiceUpsertRequestDto(
                "ProviderId Service", null, null, null, null, null, null, null, "   ", null,
                null, null, providerId.toString(), null
        );
        Mockito.when(providerProfileRepository.findById(providerId)).thenReturn(Optional.of(validPp));
        cps.createService(createBlankCurr, null);

        ServiceUpsertRequestDto createOrgOnlyCurr = new ServiceUpsertRequestDto(
                "OrgOnly Service", null, null, null, null, null, null, null, null, null,
                null, null, null, orgId.toString()
        );
        Mockito.when(organisationRepository.findById(orgId)).thenReturn(Optional.of(validOrg));
        lenientCps.createService(createOrgOnlyCurr, null);

        ServiceUpsertRequestDto createInvalidCurr = new ServiceUpsertRequestDto(
                "ProviderId Service", null, null, null, null, null, null, null, "INVALID_CURR", null,
                null, null, providerId.toString(), null
        );
        Mockito.when(providerProfileRepository.findById(providerId)).thenReturn(Optional.of(validPp));
        Assertions.assertThrows(DomainException.class, () -> cps.createService(createInvalidCurr, null));

        Mockito.when(serviceRepository.findById(serviceId)).thenReturn(Optional.of(sSingleMatch));
        Assertions.assertThrows(
                DomainException.class,
                () -> cps.updateService(serviceId, new ServiceUpsertRequestDto(
                        null, null, null, null, null, null, null, null, "INVALID_CURR", null,
                        therapistUuid.toString(), null, null, null
                ), null)
        );
        cps.updateService(serviceId, new ServiceUpsertRequestDto(
                null, null, null, null, null, null, null, null, "EUR", null,
                therapistUuid.toString(), null, null, null
        ), null);
        cps.updateService(serviceId, new ServiceUpsertRequestDto(
                null, null, null, null, null, null, null, null, null, null,
                therapistUuid.toString(), null, null, null
        ), null);

        ClientTherapistHandshake hsWithBranch = new ClientTherapistHandshake(clientUuid, "Anders", therapistUuid, "Dr", "Org", "ACTIVE");
        hsWithBranch.setAllowedBranches("branch-1");
        hsWithBranch.setCustomRestrictions("NO_MOOD_SCORES,NO_PCL5_SCORES");
        Mockito.when(handshakeRepository.findByClientUuidAndTherapistUuid(clientUuid, therapistUuid)).thenReturn(Optional.of(hsExistingWithFields));
        cps.createOrUpdateHandshake(ClientTherapistHandshakeDto.fromEntity(hsWithBranch));

        cps.updateHandshakeStatus(hsId, new HandshakeStatusUpdateRequestDto(
                null, null, null, null, null, "branch-1", "NO_MOOD_SCORES", null
        ));
        cps.updateHandshakeStatus(hsId, new HandshakeStatusUpdateRequestDto(
                null, null, null, null, null, "   ", "   ", null
        ));
        cps.updateHandshakeStatus(hsId, new HandshakeStatusUpdateRequestDto(
                null, null, null, null, null, null, null, null
        ));

        hsExistingWithFields.setStatus("ACTIVE");
        hsExistingWithFields.setAllowedBranches("branch-1");
        hsExistingWithFields.setCustomRestrictions("NO_MOOD_SCORES,NO_PCL5_SCORES");
        JournalEntrySnapshot entryB1 = new JournalEntrySnapshot(
                UUID.randomUUID(), "T", "C", 8, false, List.of(),
                clientUuid, null, "branch-1", LocalDateTime.now(), null
        );
        Mockito.when(jeRepo.findSnapshotsByClientUuidOrderByTimestampDesc(clientUuid)).thenReturn(List.of(entryB1));
        Mockito.when(handshakeRepository.findByTherapistUuid(therapistUuid)).thenReturn(List.of(hsExistingWithFields));
        cps.getTherapistOverview(therapistUuid);

        // Also test when NO_MOOD_SCORES is NOT active so latestMood is populated
        hsExistingWithFields.setCustomRestrictions("");
        cps.getTherapistOverview(therapistUuid);

        ClientTherapistHandshake hsBranchMatrix = new ClientTherapistHandshake();
        Assertions.assertTrue(hsBranchMatrix.getBranchRestrictionsMap().isEmpty());
        hsBranchMatrix.setBranchRestrictions("   ");
        Assertions.assertTrue(hsBranchMatrix.getBranchRestrictionsMap().isEmpty());
        hsBranchMatrix.setBranchRestrictions(" ; no-colon ; :empty-branch ;   :blank-branch ; branch-empty: , ; branch-a:NO_MOOD_SCORES,READ_ONLY_TIMELINE ; branch-b:NO_CLINICAL_NOTES_EXPORT ");
        Map<String, List<String>> parsedBrMap = hsBranchMatrix.getBranchRestrictionsMap();
        Assertions.assertEquals(2, parsedBrMap.size());
        Assertions.assertEquals(List.of("NO_MOOD_SCORES", "READ_ONLY_TIMELINE"), hsBranchMatrix.getRestrictionsForBranch("branch-a"));
        Assertions.assertEquals(List.of("NO_CLINICAL_NOTES_EXPORT"), hsBranchMatrix.getRestrictionsForBranch("branch-b"));
        Assertions.assertTrue(hsBranchMatrix.getRestrictionsForBranch("unknown-branch").isEmpty());
        Assertions.assertTrue(hsBranchMatrix.getRestrictionsForBranch(null).isEmpty());
        Assertions.assertTrue(hsBranchMatrix.getRestrictionsForBranch("   ").isEmpty());

        Assertions.assertTrue(hsBranchMatrix.hasRestrictionForBranch("branch-a", "NO_MOOD_SCORES"));
        Assertions.assertFalse(hsBranchMatrix.hasRestrictionForBranch("branch-b", "NO_MOOD_SCORES"));
        Assertions.assertFalse(hsBranchMatrix.hasRestrictionForBranch("branch-a", null));
        Assertions.assertFalse(hsBranchMatrix.hasRestrictionForBranch("branch-a", "   "));
        Assertions.assertTrue(hsBranchMatrix.hasCustomRestriction("NO_MOOD_SCORES"));
        Assertions.assertTrue(hsBranchMatrix.hasCustomRestriction("NO_CLINICAL_NOTES_EXPORT"));
        Assertions.assertFalse(hsBranchMatrix.hasCustomRestriction("NON_EXISTENT_FLAG"));

        ClientTherapistHandshake hsGlobalOnly = new ClientTherapistHandshake();
        hsGlobalOnly.setCustomRestrictions("NO_MOOD_SCORES");
        Assertions.assertTrue(hsGlobalOnly.hasRestrictionForBranch("any-branch", "NO_MOOD_SCORES"));
        Assertions.assertFalse(hsGlobalOnly.hasRestrictionForBranch("any-branch", "OTHER"));

        hsBranchMatrix.setAllowedBranches("branch-a,branch-c");
        List<String> combinedBranches = hsBranchMatrix.getAllowedBranchesList();
        Assertions.assertEquals(List.of("branch-a", "branch-c", "branch-b"), combinedBranches);

        hsWithBranch.setBranchRestrictions("branch-1:NO_MOOD_SCORES");
        cps.createOrUpdateHandshake(ClientTherapistHandshakeDto.fromEntity(hsWithBranch));

        cps.updateHandshakeStatus(hsId, new HandshakeStatusUpdateRequestDto(
                null, null, null, null, null, null, null, "branch-1:NO_MOOD_SCORES;branch-2:READ_ONLY_TIMELINE"
        ));
        cps.updateHandshakeStatus(hsId, new HandshakeStatusUpdateRequestDto(
                null, null, null, null, null, null, null, "   "
        ));
        cps.updateHandshakeStatus(hsId, new HandshakeStatusUpdateRequestDto(
                null, null, null, null, null, null, null, null
        ));

        ClientTherapistHandshake hsOptTest = new ClientTherapistHandshake(clientUuid, "Anders", therapistUuid, "Bo", "Nordic", "ACTIVE");
        hsOptTest.setRevokedAt(LocalDateTime.now());
        hsOptTest.setValidFrom(LocalDate.now().minusDays(1));
        hsOptTest.setValidTo(LocalDate.now().plusDays(1));
        hsOptTest.setHistoryStartDate(LocalDate.now().minusDays(10));
        hsOptTest.setHistoryEndDate(LocalDate.now().plusDays(10));
        hsOptTest.setAllowedBranches("main");
        hsOptTest.setCustomRestrictions("NO_MOOD_SCORES");
        hsOptTest.setBranchRestrictions("main:NO_MOOD_SCORES");
        Assertions.assertTrue(hsOptTest.findClientName().isPresent());
        Assertions.assertTrue(hsOptTest.findTherapistName().isPresent());
        Assertions.assertTrue(hsOptTest.findOrganisationName().isPresent());
        Assertions.assertTrue(hsOptTest.findGrantedAt().isPresent());
        Assertions.assertTrue(hsOptTest.findRevokedAt().isPresent());
        Assertions.assertTrue(hsOptTest.findValidFrom().isPresent());
        Assertions.assertTrue(hsOptTest.findValidTo().isPresent());
        Assertions.assertTrue(hsOptTest.findHistoryStartDate().isPresent());
        Assertions.assertTrue(hsOptTest.findHistoryEndDate().isPresent());
        Assertions.assertTrue(hsOptTest.findAllowedBranches().isPresent());
        Assertions.assertTrue(hsOptTest.findCustomRestrictions().isPresent());
        Assertions.assertTrue(hsOptTest.findBranchRestrictions().isPresent());

        ClientTherapistHandshake hsOptEmpty = new ClientTherapistHandshake();
        hsOptEmpty.setClientName("   ");
        hsOptEmpty.setTherapistName("   ");
        hsOptEmpty.setOrganisationName("   ");
        Assertions.assertTrue(hsOptEmpty.findClientName().isEmpty());
        Assertions.assertTrue(hsOptEmpty.findTherapistName().isEmpty());
        Assertions.assertTrue(hsOptEmpty.findOrganisationName().isEmpty());
        Assertions.assertTrue(hsOptEmpty.findGrantedAt().isEmpty());
        Assertions.assertTrue(hsOptEmpty.findRevokedAt().isEmpty());
        Assertions.assertTrue(hsOptEmpty.findValidFrom().isEmpty());
        Assertions.assertTrue(hsOptEmpty.findValidTo().isEmpty());
        Assertions.assertTrue(hsOptEmpty.findHistoryStartDate().isEmpty());
        Assertions.assertTrue(hsOptEmpty.findHistoryEndDate().isEmpty());

        Assertions.assertTrue(validOrg.findIban().isPresent());
        Organisation blankIbanOrg = new Organisation("99999999", "Blank IBAN Org");
        blankIbanOrg.setIban("   ");
        Assertions.assertTrue(blankIbanOrg.findIban().isEmpty());
        Assertions.assertTrue(validPp.findOrganisation().isPresent());
        Assertions.assertTrue(sSingleMatch.findProvider().isPresent());
        Assertions.assertTrue(sSingleMatch.findOrganisation().isPresent());

        // PlatformEventService & PlatformCacheService
        PlatformEventService eventService = new PlatformEventService();
        eventService.clearEvents();
        eventService.publishEvent("clinic-events", "CREATE", "id-1", Map.of("k", "v"));
        Assertions.assertFalse(eventService.getPublishedEvents().isEmpty());
        Assertions.assertTrue(eventService.hasEvent("clinic-events", "CREATE"));
        Assertions.assertFalse(eventService.hasEvent("clinic-events", "DELETE"));
        Assertions.assertFalse(eventService.hasEvent("other-topic", "CREATE"));
        eventService.clearEvents();
        Assertions.assertTrue(eventService.getPublishedEvents().isEmpty());

        PlatformCacheService customCache = new PlatformCacheService();
        Assertions.assertTrue(customCache.isConnected());
        customCache.put("k1", "v1");
        Assertions.assertTrue(customCache.containsKey("k1"));
        Assertions.assertFalse(customCache.containsKey("k2"));
        Assertions.assertNotNull(customCache.get("k1"));
        Assertions.assertNull(customCache.get("k2"));
        Assertions.assertTrue(customCache.getCacheHitCount() >= 1);
        customCache.evict("k1");
        customCache.clearAll();

        // Exercise all Java Record DTOs in ClinicPlatformFeature
        OrganisationDto orgDto = OrganisationDto.fromEntity(validOrg);
        Assertions.assertEquals(validOrg.getId(), orgDto.id());
        ProviderProfileDto ppDtoWithOrg = ProviderProfileDto.fromEntity(validPp);
        Assertions.assertEquals(validPp.getId(), ppDtoWithOrg.id());
        ProviderProfile ppNoOrg2 = new ProviderProfile();
        ppNoOrg2.setId(UUID.randomUUID());
        Assertions.assertNull(ProviderProfileDto.fromEntity(ppNoOrg2).organisationId());
        ServiceDto svcDtoWithRefs = ServiceDto.fromEntity(sSingleMatch);
        Assertions.assertEquals(sSingleMatch.getId(), svcDtoWithRefs.id());
        Service svcNoRefs = new Service();
        svcNoRefs.setId(UUID.randomUUID());
        Assertions.assertNull(ServiceDto.fromEntity(svcNoRefs).providerProfileId());
        ClientTherapistHandshakeDto hsDto = ClientTherapistHandshakeDto.fromEntity(hsOptTest);
        Assertions.assertEquals(hsOptTest.getId(), hsDto.id());
        OnboardingRequestDto onboardReqDto = new OnboardingRequestDto(UUID.randomUUID(), UUID.randomUUID(), "Dr. A", "12345678", "Org", "Bio", "09:00-17:00", "DK5000400440116243", "DKK");
        Assertions.assertEquals("Dr. A", onboardReqDto.displayName());
        HandshakeRequestDto hsReqDto = new HandshakeRequestDto(UUID.randomUUID(), clientUuid, "Anders", UUID.randomUUID(), "Bo", "Org", "ACTIVE");
        Assertions.assertEquals("ACTIVE", hsReqDto.status());
    }

    @Test
    public void testClinicClientsBaseCrudRoutesAndValidation() {
        UUID clientId = UUID.randomUUID();
        ClientProfile existing = new ClientProfile(
                UUID.randomUUID(), "Maja Klient", "1990-01-01", "Vej 1", "1000", "+4511223344", "maja@example.dk"
        );
        existing.setId(clientId);

        Mockito.when(clientProfileRepository.findAll()).thenReturn(List.of(existing));
        Mockito.when(clientProfileRepository.findAll(PageRequest.of(0, 10)))
                .thenReturn(new PageImpl<>(List.of(existing)));
        Mockito.when(clientProfileRepository.findById(clientId)).thenReturn(Optional.of(existing));
        Mockito.when(clientProfileRepository.existsById(clientId)).thenReturn(true);
        Mockito.when(clientProfileRepository.save(any(ClientProfile.class))).thenAnswer(i -> {
            ClientProfile cp = i.getArgument(0);
            if (cp.getId() == null) {
                cp.setId(clientId);
            }
            return cp;
        });

        Jwt adminJwt = Jwt.withTokenValue("admin-tok")
                .header("alg", "none")
                .claim("sub", UUID.randomUUID().toString())
                .claim("realm_access", Map.of("roles", List.of("admin")))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(adminJwt, List.of(new SimpleGrantedAuthority("ROLE_admin")))
        );
        try {
            Assertions.assertEquals(1, controller.getAll().getBody().size());
            Assertions.assertEquals(1, controller.getAllPaged(PageRequest.of(0, 10)).getBody().getTotalElements());
        } finally {
            SecurityContextHolder.clearContext();
        }
        Assertions.assertEquals("Maja Klient", controller.getById(clientId).getBody().fullName());

        // Partial DTO with null optional fields & validation checks
        Assertions.assertThrows(DomainException.class, () -> controller.create(null));
        Assertions.assertThrows(DomainException.class, () ->
                controller.create(new ClientProfileDto(null, null, null, null, null, null, null, "x@example.dk"))
        );
        Assertions.assertThrows(DomainException.class, () ->
                controller.create(new ClientProfileDto(null, null, "   ", null, null, null, null, "x@example.dk"))
        );

        try {
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
            ResponseEntity<ClientProfileDto> created = controller.create(
                    new ClientProfileDto(null, null, "Ny Klient", null, null, null, null, "ny@example.dk")
            );
            Assertions.assertEquals(HttpStatus.CREATED, created.getStatusCode());
            Assertions.assertEquals("Ny Klient", created.getBody().fullName());
            Assertions.assertNotNull(created.getBody().userId());
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }

        ResponseEntity<ClientProfileDto> updated = controller.update(
                clientId,
                new ClientProfileDto(clientId, existing.getUserId(), "Opdateret Klient", "1990-01-01", "Vej 2", "2000", "+4599887766", "maja2@example.dk")
        );
        Assertions.assertEquals(HttpStatus.OK, updated.getStatusCode());
        Assertions.assertEquals("Opdateret Klient", updated.getBody().fullName());

        Assertions.assertEquals(HttpStatus.NO_CONTENT, controller.delete(clientId).getStatusCode());
    }

    @Test
    public void testTherapistFilteredServicesAndOverviewSelfExclusion() {
        UUID therapistUuidA = UUID.randomUUID();
        UUID therapistUuidB = UUID.randomUUID();
        UUID unknownTherapistUuid = UUID.randomUUID();

        Organisation sharedOrg = new Organisation("55667788", "Fælles Klinik");
        sharedOrg.setId(UUID.randomUUID());

        ProviderProfile providerA = new ProviderProfile();
        providerA.setId(UUID.randomUUID());
        providerA.setUserUuid(therapistUuidA);
        providerA.setDisplayName("Behandler A");
        providerA.setOrganisation(sharedOrg);

        ProviderProfile providerB = new ProviderProfile();
        providerB.setId(UUID.randomUUID());
        providerB.setUserUuid(therapistUuidB);
        providerB.setDisplayName("Behandler B");
        providerB.setOrganisation(sharedOrg);

        Service activeServiceA = new Service();
        activeServiceA.setId(UUID.randomUUID());
        activeServiceA.setName("Ydelse A Aktiv");
        activeServiceA.setProvider(providerA);
        activeServiceA.setOrganisation(sharedOrg);
        activeServiceA.setIsActive(true);

        Service inactiveServiceA = new Service();
        inactiveServiceA.setId(UUID.randomUUID());
        inactiveServiceA.setName("Ydelse A Inaktiv");
        inactiveServiceA.setProvider(providerA);
        inactiveServiceA.setOrganisation(sharedOrg);
        inactiveServiceA.setIsActive(false);

        Service personalServiceB = new Service();
        personalServiceB.setId(UUID.randomUUID());
        personalServiceB.setName("Ydelse B Personlig");
        personalServiceB.setProvider(providerB);
        personalServiceB.setOrganisation(sharedOrg);
        personalServiceB.setIsActive(true);

        Service orgSharedService = new Service();
        orgSharedService.setId(UUID.randomUUID());
        orgSharedService.setName("Fælles Organisationsydelse");
        orgSharedService.setOrganisation(sharedOrg);
        orgSharedService.setIsActive(true);

        Mockito.when(providerProfileRepository.findByUserUuid(therapistUuidA)).thenReturn(Optional.of(providerA));
        Mockito.when(providerProfileRepository.findByUserUuid(unknownTherapistUuid)).thenReturn(Optional.empty());
        Mockito.when(providerProfileRepository.findAll()).thenReturn(List.of(providerA, providerB));
        Mockito.when(serviceRepository.findAll()).thenReturn(
                List.of(activeServiceA, inactiveServiceA, personalServiceB, orgSharedService)
        );
        Mockito.when(serviceRepository.findById(activeServiceA.getId())).thenReturn(Optional.of(activeServiceA));
        Mockito.doCallRealMethod().when(serviceRepository).findServiceSnapshotById(any());
        Mockito.doCallRealMethod().when(providerProfileRepository).findProviderProfile(any());
        Mockito.doCallRealMethod().when(handshakeRepository).findHandshake(any(), any());
        ClientTherapistHandshake snapshotHs = new ClientTherapistHandshake(
                therapistUuidB, "Klient B", therapistUuidA, "Behandler A", "Fælles Klinik", "ACTIVE"
        );
        snapshotHs.setId(UUID.randomUUID());
        snapshotHs.setBranchRestrictions("main:NO_MOOD_SCORES");
        Mockito.when(handshakeRepository.findByClientUuidAndTherapistUuid(therapistUuidB, therapistUuidA))
                .thenReturn(Optional.of(snapshotHs));

        // Active-only filter without therapist filters globally
        Assertions.assertEquals(4, controller.getServices(null, false).getBody().size());
        Assertions.assertEquals(3, controller.getServices(null, true).getBody().size());

        // Therapist A receives personal A + shared org service, NOT Therapist B's personal service
        List<ServiceDto> allForA = controller.getServices(therapistUuidA, false).getBody();
        Assertions.assertEquals(3, allForA.size());
        Assertions.assertFalse(allForA.stream().anyMatch(s -> "Ydelse B Personlig".equals(s.name())));

        List<ServiceDto> activeForA = controller.getServices(therapistUuidA, true).getBody();
        Assertions.assertEquals(2, activeForA.size());

        // Unknown therapist returns empty list without falling back to all services
        Assertions.assertTrue(controller.getServices(unknownTherapistUuid, true).getBody().isEmpty());

        // Default read-only port snapshot methods delegate cleanly
        Assertions.assertTrue(serviceRepository.findServiceSnapshotById(activeServiceA.getId()).isPresent());
        Assertions.assertTrue(providerProfileRepository.findProviderProfile(therapistUuidA).isPresent());
        var hsSnap = handshakeRepository.findHandshake(therapistUuidB, therapistUuidA);
        Assertions.assertTrue(hsSnap.isPresent());
        Assertions.assertTrue(hsSnap.get().hasRestrictionForBranch("main", "NO_MOOD_SCORES"));

        // Overview excludes viewing user from providers list
        ClientOverviewDto overviewForA = controller.getClientOverview(therapistUuidA).getBody();
        List<ProviderProfileDto> visibleProviders = overviewForA.providers();
        Assertions.assertEquals(1, visibleProviders.size());
    }

    @Test
    public void testOnboardTherapistBioDaAndIbanBranches() {
        UUID thUuid = UUID.randomUUID();
        Organisation org = new Organisation("55667788", "Onboard Org");
        org.setId(UUID.randomUUID());
        org.setIban("DK00ORG00001234");
        org.setVideoMeetingUrl("https://meet.org.dk/room");

        Mockito.when(organisationRepository.findByCvrNumber("55667788")).thenReturn(Optional.of(org));
        Mockito.when(organisationRepository.save(any(Organisation.class))).thenAnswer(i -> i.getArgument(0));
        Mockito.when(providerProfileRepository.save(any(ProviderProfile.class))).thenAnswer(i -> i.getArgument(0));

        // 1. Existing profile with non-blank IBAN & bioDa key only (omits biography and iban)
        ProviderProfile existingWithIban = new ProviderProfile();
        existingWithIban.setUserUuid(thUuid);
        existingWithIban.setIban("DK99OWN00005678");
        Mockito.when(providerProfileRepository.findByUserUuid(thUuid)).thenReturn(Optional.of(existingWithIban));

        ProviderProfile savedOwn = service.onboardTherapist(new TherapistOnboardingRequestDto(
                thUuid.toString(), null, "55667788", null, null, null, null, null, null, null, null, null, "Dansk biografi tekst", null
        ), null);
        Assertions.assertEquals("DK99OWN00005678", savedOwn.getIban());
        Assertions.assertEquals("Dansk biografi tekst", savedOwn.getBiography());

        // 2. Existing profile with blank whitespace IBAN & neither biography nor bioDa
        existingWithIban.setIban("   ");
        existingWithIban.setBiography("Keep existing");
        ProviderProfile savedBlankIban = service.onboardTherapist(new TherapistOnboardingRequestDto(
                thUuid.toString(), null, "55667788", null, null, null, null, null, null, null, null, null, null, null
        ), null);
        Assertions.assertEquals("DK00ORG00001234", savedBlankIban.getIban());
        Assertions.assertEquals("Keep existing", savedBlankIban.getBiography());
    }

    @Test
    public void testGdprServerSideClientListFiltering() {
        UUID therapistUuid = UUID.randomUUID();
        UUID otherTherapistUuid = UUID.randomUUID();
        UUID activeClientUuid = UUID.randomUUID();
        UUID pendingClientUuid = UUID.randomUUID();
        UUID revokedClientUuid = UUID.randomUUID();
        UUID unlinkedClientUuid = UUID.randomUUID();

        ClientProfile activeCp = new ClientProfile(activeClientUuid, "Aktiv Klient", "1990-01-01", "Vej 1", "2100", "+4511", "aktiv@ex.dk");
        ClientProfile pendingCp = new ClientProfile(pendingClientUuid, "Afventende Klient", "1991-01-01", "Vej 2", "2100", "+4512", "pend@ex.dk");
        ClientProfile revokedCp = new ClientProfile(revokedClientUuid, "Tilbagekaldt Klient", "1992-01-01", "Vej 3", "2100", "+4513", "rev@ex.dk");
        ClientProfile unlinkedCp = new ClientProfile(unlinkedClientUuid, "Fremmed Klient", "1993-01-01", "Vej 4", "2100", "+4514", "frem@ex.dk");
        ClientProfile selfTherapistCp = new ClientProfile(therapistUuid, "Mig Selv Terapeut", "1980-01-01", "Vej 5", "2100", "+4515", "self@klinik.dk");
        ClientProfile otherTherapistCp = new ClientProfile(otherTherapistUuid, "Kollega Terapeut", "1981-01-01", "Vej 6", "2100", "+4516", "kollega@klinik.dk");
        ClientProfile nullUserIdCp = new ClientProfile();
        nullUserIdCp.setFullName("Null UserId");

        List<ClientProfile> allProfiles = List.of(
                activeCp, pendingCp, revokedCp, unlinkedCp, selfTherapistCp, otherTherapistCp, nullUserIdCp
        );
        Mockito.when(clientProfileRepository.findAll()).thenReturn(allProfiles);
        Mockito.when(clientProfileRepository.findAll(PageRequest.of(0, 10))).thenReturn(new PageImpl<>(allProfiles));
        Mockito.when(clientProfileRepository.findByUserId(activeClientUuid)).thenReturn(Optional.of(activeCp));
        Mockito.when(clientProfileRepository.findByUserId(unlinkedClientUuid)).thenReturn(Optional.empty());

        Jwt therapistJwt = Jwt.withTokenValue("t-tok")
                .header("alg", "none")
                .claim("sub", therapistUuid.toString())
                .claim("realm_access", Map.of("roles", List.of("therapist")))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(3600))
                .build();
        Authentication therapistAuth = new JwtAuthenticationToken(
                therapistJwt, List.of(new SimpleGrantedAuthority("ROLE_therapist"))
        );

        try {
            // (a) Therapist with NO active handshakes -> empty list []
            Mockito.when(handshakeRepository.findByTherapistUuid(therapistUuid)).thenReturn(List.of());
            SecurityContextHolder.getContext().setAuthentication(therapistAuth);
            Assertions.assertTrue(controller.getAll().getBody().isEmpty());
            Assertions.assertTrue(controller.getAllPaged(PageRequest.of(0, 10)).getBody().isEmpty());

            // (b) Therapist with 1 ACTIVE + 1 PENDING + 1 REVOKED + self-handshake + null clientUuid -> ONLY the 1 ACTIVE client
            ClientTherapistHandshake activeHs = new ClientTherapistHandshake(activeClientUuid, "Aktiv Klient", therapistUuid, "T", "Org", "ACTIVE");
            ClientTherapistHandshake pendingHs = new ClientTherapistHandshake(pendingClientUuid, "Afventende Klient", therapistUuid, "T", "Org", "PENDING");
            ClientTherapistHandshake revokedHs = new ClientTherapistHandshake(revokedClientUuid, "Tilbagekaldt Klient", therapistUuid, "T", "Org", "REVOKED");
            ClientTherapistHandshake selfHs = new ClientTherapistHandshake(therapistUuid, "Mig Selv Terapeut", therapistUuid, "T", "Org", "ACTIVE");
            ClientTherapistHandshake nullClientHs = new ClientTherapistHandshake(null, null, therapistUuid, "T", "Org", "ACTIVE");
            Mockito.when(handshakeRepository.findByTherapistUuid(therapistUuid))
                    .thenReturn(List.of(activeHs, pendingHs, revokedHs, selfHs, nullClientHs));

            List<ClientProfileDto> visibleForTherapist = controller.getAll().getBody();
            Assertions.assertEquals(1, visibleForTherapist.size());
            Assertions.assertEquals(activeClientUuid, visibleForTherapist.get(0).userId());

            Page<ClientProfileDto> pagedForTherapist = controller.getAllPaged(PageRequest.of(0, 10)).getBody();
            Assertions.assertEquals(1, pagedForTherapist.getTotalElements());
            Assertions.assertEquals(activeClientUuid, pagedForTherapist.getContent().get(0).userId());

            // (c) PROVIDER role with null authorities (roles only in realm_access) gets same strict filtering
            Jwt providerJwt = Jwt.withTokenValue("p-tok")
                    .header("alg", "none")
                    .claim("sub", therapistUuid.toString())
                    .claim("realm_access", Map.of("roles", List.of("PROVIDER")))
                    .issuedAt(Instant.now())
                    .expiresAt(Instant.now().plusSeconds(3600))
                    .build();
            Authentication providerAuth = Mockito.mock(Authentication.class);
            Mockito.when(providerAuth.getPrincipal()).thenReturn(providerJwt);
            Mockito.when(providerAuth.getAuthorities()).thenReturn(null);
            SecurityContextHolder.getContext().setAuthentication(providerAuth);
            List<ClientProfileDto> visibleForProvider = controller.getAll().getBody();
            Assertions.assertEquals(1, visibleForProvider.size());
            Assertions.assertEquals(activeClientUuid, visibleForProvider.get(0).userId());

            // (d) Regular CLIENT sees only their own ClientProfile (never peers)
            Jwt clientJwt = Jwt.withTokenValue("c-tok")
                    .header("alg", "none")
                    .claim("sub", activeClientUuid.toString())
                    .claim("realm_access", Map.of("roles", List.of("client")))
                    .issuedAt(Instant.now())
                    .expiresAt(Instant.now().plusSeconds(3600))
                    .build();
            SecurityContextHolder.getContext().setAuthentication(
                    new JwtAuthenticationToken(clientJwt, List.of(new SimpleGrantedAuthority("ROLE_client")))
            );
            List<ClientProfileDto> visibleForClient = controller.getAll().getBody();
            Assertions.assertEquals(1, visibleForClient.size());
            Assertions.assertEquals(activeClientUuid, visibleForClient.get(0).userId());

            // (e) ADMIN retains full administrative overview
            Jwt adminJwt = Jwt.withTokenValue("a-tok")
                    .header("alg", "none")
                    .claim("sub", UUID.randomUUID().toString())
                    .claim("realm_access", Map.of("roles", List.of("admin")))
                    .issuedAt(Instant.now())
                    .expiresAt(Instant.now().plusSeconds(3600))
                    .build();
            SecurityContextHolder.getContext().setAuthentication(
                    new JwtAuthenticationToken(adminJwt, List.of(new SimpleGrantedAuthority("ROLE_admin")))
            );
            Assertions.assertEquals(allProfiles.size(), controller.getAll().getBody().size());
            Assertions.assertEquals(allProfiles.size(), controller.getAllPaged(PageRequest.of(0, 10)).getBody().getTotalElements());

            // (f) Unauthenticated fails closed with 401
            SecurityContextHolder.clearContext();
            DomainException unauthEx = Assertions.assertThrows(DomainException.class, () -> controller.getAll());
            Assertions.assertEquals(401, unauthEx.getStatus());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
