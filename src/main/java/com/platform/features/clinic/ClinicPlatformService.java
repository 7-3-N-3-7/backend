package com.platform.features.clinic;

import com.platform.core.BaseDomainCore.BaseService;
import com.platform.core.BaseDomainCore.ErrorCode;
import com.platform.features.appointment.AppointmentFeature.AppointmentPort;
import com.platform.features.clinic.ClinicDtos.ClientOverviewDto;
import com.platform.features.clinic.ClinicDtos.ClientProfileDto;
import com.platform.features.clinic.ClinicDtos.ClientTherapistHandshakeDto;
import com.platform.features.clinic.ClinicDtos.ClinicDirectoryDto;
import com.platform.features.clinic.ClinicDtos.DeleteServiceResponseDto;
import com.platform.features.clinic.ClinicDtos.HandshakeStatusUpdateRequestDto;
import com.platform.features.clinic.ClinicDtos.MeUserContextDto;
import com.platform.features.clinic.ClinicDtos.ProviderProfileDto;
import com.platform.features.clinic.ClinicDtos.ServiceUpsertRequestDto;
import com.platform.features.clinic.ClinicDtos.TherapistOnboardingRequestDto;
import com.platform.features.clinic.ClinicDtos.TherapistOverviewDto;
import com.platform.features.clinic.ClinicEntities.ClientProfile;
import com.platform.features.clinic.ClinicEntities.ClientTherapistHandshake;
import com.platform.features.clinic.ClinicEntities.Organisation;
import com.platform.features.clinic.ClinicEntities.ProviderProfile;
import com.platform.features.clinic.ClinicEntities.Service;
import com.platform.features.journal.JournalFeature.JournalPort;
import com.platform.features.psychotraumatology.PsychotraumatologyFeature.PsychotraumatologyPort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

// Package-private transactional facade for the clinic slice; delegates catalog and overview
// queries to plain package-private helpers so Spring proxy transaction boundaries stay centralized here.
@org.springframework.stereotype.Service
class ClinicPlatformService extends BaseService<ClientProfile, ClientProfileDto> {

    private final ClientProfileRepository clientProfileRepository;
    private final ProviderProfileRepository providerProfileRepository;
    private final HandshakeRepository handshakeRepository;
    private final ClinicCatalogService catalogService;
    private final ClinicOverviewService overviewService;

    @Autowired
    ClinicPlatformService(
            ClientProfileRepository clientProfileRepository,
            OrganisationRepository organisationRepository,
            ProviderProfileRepository providerProfileRepository,
            ServiceRepository serviceRepository,
            HandshakeRepository handshakeRepository,
            @Autowired(required = false) AppointmentPort appointmentRepository,
            @Autowired(required = false) JournalPort journalEntryRepository,
            @Autowired(required = false) PsychotraumatologyPort psychotraumatologyTestRepository
    ) {
        super(clientProfileRepository);
        this.clientProfileRepository = clientProfileRepository;
        this.providerProfileRepository = providerProfileRepository;
        this.handshakeRepository = handshakeRepository;
        this.catalogService = new ClinicCatalogService(
                clientProfileRepository,
                organisationRepository,
                providerProfileRepository,
                serviceRepository
        );
        this.overviewService = new ClinicOverviewService(
                clientProfileRepository,
                organisationRepository,
                providerProfileRepository,
                serviceRepository,
                handshakeRepository,
                appointmentRepository,
                journalEntryRepository,
                psychotraumatologyTestRepository,
                this.catalogService,
                this::toDto
        );
    }

    ClinicPlatformService(
            ClientProfileRepository clientProfileRepository,
            OrganisationRepository organisationRepository,
            ProviderProfileRepository providerProfileRepository,
            ServiceRepository serviceRepository,
            HandshakeRepository handshakeRepository
    ) {
        this(clientProfileRepository, organisationRepository, providerProfileRepository, serviceRepository, handshakeRepository, null, null, null);
    }

    @Override
    protected ClientProfileDto toDto(ClientProfile clientProfileEntity) {
        if (clientProfileEntity == null) {
            return null;
        }
        return new ClientProfileDto(
                clientProfileEntity.getId(),
                clientProfileEntity.getUserId(),
                clientProfileEntity.getFullName(),
                clientProfileEntity.getDateOfBirth(),
                clientProfileEntity.getHomeAddress(),
                clientProfileEntity.getPostalCode(),
                clientProfileEntity.getPhoneNumber(),
                clientProfileEntity.getEmail()
        );
    }

    @Override
    protected ClientProfile toEntity(ClientProfileDto clientProfileDto) {
        if (clientProfileDto == null) {
            return null;
        }
        ClientProfile clientProfileEntity = new ClientProfile(
                Objects.requireNonNullElseGet(clientProfileDto.userId(), UUID::randomUUID),
                Objects.requireNonNullElse(clientProfileDto.fullName(), ""),
                Objects.requireNonNullElse(clientProfileDto.dateOfBirth(), ""),
                Objects.requireNonNullElse(clientProfileDto.homeAddress(), ""),
                Objects.requireNonNullElse(clientProfileDto.postalCode(), ""),
                Objects.requireNonNullElse(clientProfileDto.phoneNumber(), ""),
                clientProfileDto.email()
        );
        clientProfileEntity.setId(clientProfileDto.id());
        return clientProfileEntity;
    }

    @Override
    protected void validateBeforeCreate(ClientProfileDto dto) {
        ErrorCode.BAD_REQUEST.require(
                dto != null && dto.fullName() != null && !dto.fullName().isBlank(),
                "Client full name is required"
        );
    }

    // GDPR visibility matrix: ADMIN sees all profiles; THERAPIST/PROVIDER sees only clients with a
    // currently valid handshake (excluding self); CLIENT sees only their own profile.
    // Non-admin pagination slices the filtered list in memory so total counts never leak hidden profiles.
    public List<ClientProfileDto> findVisibleClients(Authentication auth) {
        Jwt jwt = extractJwt(auth);
        Set<String> normalizedRoles = extractNormalizedRoles(auth, jwt);
        if (normalizedRoles.contains("ADMIN")) {
            return findAll();
        }
        UUID callerUuid = extractUserUuid(jwt);
        boolean isTherapistOrProvider = normalizedRoles.contains("THERAPIST") || normalizedRoles.contains("PROVIDER");
        if (isTherapistOrProvider) {
            Set<UUID> activeClientUuids = handshakeRepository.findByTherapistUuid(callerUuid).stream()
                    .filter(ClientTherapistHandshake::isCurrentlyValid)
                    .map(ClientTherapistHandshake::getClientUuid)
                    .filter(Objects::nonNull)
                    .filter(clientUuid -> !clientUuid.equals(callerUuid))
                    .collect(Collectors.toSet());
            if (activeClientUuids.isEmpty()) {
                return List.of();
            }
            return clientProfileRepository.findAll().stream()
                    .filter(cp -> cp.getUserId() != null && activeClientUuids.contains(cp.getUserId()))
                    .map(this::toDto)
                    .toList();
        }
        return clientProfileRepository.findByUserId(callerUuid)
                .map(this::toDto)
                .map(List::of)
                .orElseGet(List::of);
    }

    public Page<ClientProfileDto> findVisibleClientsPaged(Pageable pageable, Authentication auth) {
        Jwt jwt = extractJwt(auth);
        if (extractNormalizedRoles(auth, jwt).contains("ADMIN")) {
            return findAllPaged(pageable);
        }
        List<ClientProfileDto> visible = findVisibleClients(auth);
        int start = (int) Math.min(pageable.getOffset(), visible.size());
        int end = Math.min(start + pageable.getPageSize(), visible.size());
        return new PageImpl<>(visible.subList(start, end), pageable, visible.size());
    }

    // Merges Spring authorities and Keycloak realm_access.roles, stripping repeated ROLE_ prefixes case-insensitively.
    private Set<String> extractNormalizedRoles(Authentication auth, Jwt jwt) {
        Set<String> normalized = new LinkedHashSet<>();
        if (auth.getAuthorities() != null) {
            auth.getAuthorities().forEach(a ->
                    normalized.add(a.getAuthority().replaceFirst("^(?i)(ROLE_)+", "").toUpperCase())
            );
        }
        extractRoles(jwt).forEach(r ->
                normalized.add(r.replaceFirst("^(?i)(ROLE_)+", "").toUpperCase())
        );
        return normalized;
    }

    public MeUserContextDto getCurrentUserContext(Authentication auth) {
        Jwt jwt = extractJwt(auth);
        UUID userUuid = extractUserUuid(jwt);
        String username = extractClaim(jwt, "preferred_username", null);
        String fullName = extractClaim(jwt, "name", username);
        String email = extractClaim(jwt, "email", null);
        List<String> roles = extractRoles(jwt);

        ClientProfile clientProfile = clientProfileRepository.findByUserId(userUuid).orElse(null);
        ProviderProfile providerProfile = providerProfileRepository.findByUserUuid(userUuid).orElse(null);
        boolean isTherapist = roles.stream().anyMatch(r -> r.equalsIgnoreCase("therapist") || r.equalsIgnoreCase("ROLE_therapist"));
        boolean isAdmin = roles.stream().anyMatch(r -> r.equalsIgnoreCase("admin") || r.equalsIgnoreCase("ROLE_admin"));

        Boolean canCreateServices = null;
        List<String> missingProfileFields = null;
        if (isTherapist) {
            List<String> missing = getMissingProfileFields(providerProfile, null, clientProfile);
            canCreateServices = missing.isEmpty();
            missingProfileFields = missing;
        }
        return new MeUserContextDto(
                userUuid,
                username,
                clientProfile != null ? Objects.requireNonNullElse(clientProfile.getFullName(), fullName) : fullName,
                clientProfile != null ? Objects.requireNonNullElse(clientProfile.getEmail(), email) : email,
                roles,
                isTherapist,
                isAdmin,
                toDto(clientProfile),
                providerProfile != null ? ProviderProfileDto.fromEntity(providerProfile) : null,
                canCreateServices,
                missingProfileFields
        );
    }

    public ClinicDirectoryDto getMarketplaceDirectory() {
        return overviewService.getMarketplaceDirectory();
    }

    public ClientOverviewDto getClientOverview(UUID clientUuid) {
        return overviewService.getClientOverview(clientUuid);
    }

    public TherapistOverviewDto getTherapistOverview(UUID therapistUuid) {
        return overviewService.getTherapistOverview(therapistUuid);
    }

    // Idempotent upsert keyed by userId (200 OK on update, 201 Created on insert) for post-signup onboarding.
    @Transactional
    public ResponseEntity<ClientProfileDto> savePublicClientProfile(ClientProfileDto profileDto) {
        ClientProfile profile = toEntity(profileDto);
        Optional<ClientProfile> existing = clientProfileRepository.findByUserId(profile.getUserId());
        if (existing.isPresent()) {
            ClientProfile current = existing.get();
            current.setFullName(profile.getFullName());
            current.setDateOfBirth(profile.getDateOfBirth());
            current.setHomeAddress(profile.getHomeAddress());
            current.setPostalCode(profile.getPostalCode());
            current.setPhoneNumber(profile.getPhoneNumber());
            current.setEmail(profile.getEmail());
            return ResponseEntity.ok(toDto(clientProfileRepository.save(current)));
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(toDto(clientProfileRepository.save(profile)));
    }

    public Optional<ClientProfile> getClientProfileByUserId(UUID userUuid) {
        return clientProfileRepository.findByUserId(userUuid);
    }

    public List<Organisation> getOrganisations() {
        return catalogService.getOrganisations();
    }

    @Transactional
    public ProviderProfile onboardTherapist(TherapistOnboardingRequestDto payload, Authentication auth) {
        return catalogService.onboardTherapist(payload, auth, this::extractUserUuid);
    }

    public List<Service> getAllServices() {
        return catalogService.getAllServices();
    }

    public List<Service> getServices(UUID therapistUuid, boolean activeOnly) {
        return catalogService.getServices(therapistUuid, activeOnly);
    }

    public List<String> getMissingProfileFields(ProviderProfile provider, Organisation organisation, ClientProfile clientProfile) {
        return catalogService.getMissingProfileFields(provider, organisation, clientProfile);
    }

    @Transactional
    public Service createService(ServiceUpsertRequestDto payload, Authentication auth) {
        return catalogService.createService(payload, auth, this::extractUserUuid, this::getMissingProfileFields);
    }

    @Transactional
    public Service updateService(UUID id, ServiceUpsertRequestDto payload, Authentication auth) {
        return catalogService.updateService(id, payload, auth, this::extractUserUuid, this::getMissingProfileFields);
    }

    @Transactional
    public DeleteServiceResponseDto deleteService(UUID id) {
        return catalogService.deleteService(id);
    }

    @Transactional
    public Service toggleServiceActive(UUID id) {
        return catalogService.toggleServiceActive(id);
    }

    public List<ClientTherapistHandshake> getClientHandshakes(UUID clientUuid) {
        return handshakeRepository.findByClientUuid(clientUuid);
    }

    public List<ClientTherapistHandshake> getTherapistHandshakes(UUID therapistUuid) {
        return handshakeRepository.findByTherapistUuid(therapistUuid);
    }

    // Upserts a single handshake per (clientUuid, therapistUuid) and maintains grantedAt/revokedAt audit timestamps.
    @Transactional
    public ResponseEntity<ClientTherapistHandshakeDto> createOrUpdateHandshake(ClientTherapistHandshakeDto reqDto) {
        ClientTherapistHandshake req = new ClientTherapistHandshake(
                reqDto.clientUuid(),
                reqDto.clientName(),
                reqDto.therapistUuid(),
                reqDto.therapistName(),
                reqDto.organisationName(),
                reqDto.status()
        );
        req.setValidFrom(reqDto.validFrom());
        req.setValidTo(reqDto.validTo());
        req.setHistoryStartDate(reqDto.historyStartDate());
        req.setHistoryEndDate(reqDto.historyEndDate());
        req.setAllowedBranches(reqDto.allowedBranches());
        req.setCustomRestrictions(reqDto.customRestrictions());
        req.setBranchRestrictions(reqDto.branchRestrictions());

        if (req.findClientName().isEmpty() && req.getClientUuid() != null) {
            clientProfileRepository.findByUserId(req.getClientUuid())
                    .ifPresent(cp -> req.setClientName(cp.getFullName()));
        }
        if (req.getTherapistUuid() != null) {
            providerProfileRepository.findByUserUuid(req.getTherapistUuid()).ifPresent(tp -> {
                if (req.findTherapistName().isEmpty()) {
                    req.setTherapistName(tp.getDisplayName());
                }
                if (req.findOrganisationName().isEmpty() && tp.getOrganisation() != null) {
                    req.setOrganisationName(tp.getOrganisation().getName());
                }
            });
        }

        Optional<ClientTherapistHandshake> existing = handshakeRepository.findByClientUuidAndTherapistUuid(
                req.getClientUuid(), req.getTherapistUuid()
        );
        if (existing.isPresent()) {
            ClientTherapistHandshake current = existing.get();
            req.findClientName().ifPresent(current::setClientName);
            req.findTherapistName().ifPresent(current::setTherapistName);
            req.findOrganisationName().ifPresent(current::setOrganisationName);
            current.setStatus(Objects.requireNonNullElse(req.getStatus(), "ACTIVE"));
            req.findValidFrom().ifPresent(current::setValidFrom);
            req.findValidTo().ifPresent(current::setValidTo);
            req.findHistoryStartDate().ifPresent(current::setHistoryStartDate);
            req.findHistoryEndDate().ifPresent(current::setHistoryEndDate);
            req.findAllowedBranches().ifPresent(current::setAllowedBranches);
            req.findCustomRestrictions().ifPresent(current::setCustomRestrictions);
            req.findBranchRestrictions().ifPresent(current::setBranchRestrictions);
            if ("ACTIVE".equalsIgnoreCase(current.getStatus())) {
                current.setGrantedAt(LocalDateTime.now());
                current.setRevokedAt(null);
            }
            return ResponseEntity.ok(ClientTherapistHandshakeDto.fromEntity(handshakeRepository.save(current)));
        }
        req.setStatus(Objects.requireNonNullElse(req.getStatus(), "ACTIVE"));
        if ("ACTIVE".equalsIgnoreCase(req.getStatus())) {
            req.setGrantedAt(LocalDateTime.now());
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ClientTherapistHandshakeDto.fromEntity(handshakeRepository.save(req)));
    }

    // PATCH semantics: explicit blank strings ("") clear the corresponding date/restriction to null,
    // whereas omitted (null) fields leave existing values unchanged.
    @Transactional
    public ClientTherapistHandshake updateHandshakeStatus(UUID id, HandshakeStatusUpdateRequestDto body) {
        ClientTherapistHandshake handshake = handshakeRepository.findById(id)
                .orElseThrow(ErrorCode.NOT_FOUND.supply("Handshake not found"));
        if (body != null) {
            Optional.ofNullable(body.status())
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .map(String::toUpperCase)
                    .ifPresent(status -> {
                        handshake.setStatus(status);
                        if ("REVOKED".equals(status)) {
                            handshake.setRevokedAt(LocalDateTime.now());
                        } else if ("ACTIVE".equals(status)) {
                            handshake.setGrantedAt(LocalDateTime.now());
                            handshake.setRevokedAt(null);
                        }
                    });
            if (body.validFrom() != null) {
                String trimmed = body.validFrom().trim();
                handshake.setValidFrom(trimmed.isEmpty() ? null : LocalDate.parse(trimmed));
            }
            if (body.validTo() != null) {
                String trimmed = body.validTo().trim();
                handshake.setValidTo(trimmed.isEmpty() ? null : LocalDate.parse(trimmed));
            }
            if (body.historyStartDate() != null) {
                String trimmed = body.historyStartDate().trim();
                handshake.setHistoryStartDate(trimmed.isEmpty() ? null : LocalDate.parse(trimmed));
            }
            if (body.historyEndDate() != null) {
                String trimmed = body.historyEndDate().trim();
                handshake.setHistoryEndDate(trimmed.isEmpty() ? null : LocalDate.parse(trimmed));
            }
            if (body.allowedBranches() != null) {
                String trimmed = body.allowedBranches().trim();
                handshake.setAllowedBranches(trimmed.isEmpty() ? null : trimmed);
            }
            if (body.customRestrictions() != null) {
                String trimmed = body.customRestrictions().trim();
                handshake.setCustomRestrictions(trimmed.isEmpty() ? null : trimmed);
            }
            if (body.branchRestrictions() != null) {
                String trimmed = body.branchRestrictions().trim();
                handshake.setBranchRestrictions(trimmed.isEmpty() ? null : trimmed);
            }
        }
        return handshakeRepository.save(handshake);
    }

    private Optional<Jwt> findJwt(Authentication auth) {
        return Optional.ofNullable(auth)
                .map(Authentication::getPrincipal)
                .filter(Jwt.class::isInstance)
                .map(Jwt.class::cast);
    }

    private Jwt extractJwt(Authentication auth) {
        return findJwt(auth)
                .orElseThrow(ErrorCode.UNAUTHORIZED.supply("Valid authenticated user is required"));
    }

    private UUID extractUserUuid(Jwt jwt) {
        return Optional.ofNullable(jwt.getSubject())
                .map(String::trim)
                .flatMap(sub -> {
                    try {
                        return Optional.of(UUID.fromString(sub));
                    } catch (IllegalArgumentException ignored) {
                        return Optional.empty();
                    }
                })
                .orElseThrow(ErrorCode.UNAUTHORIZED.supply("Valid authenticated user UUID is required"));
    }

    private String extractClaim(Jwt jwt, String claim, String fallback) {
        return Optional.ofNullable(jwt.getClaimAsString(claim))
                .filter(val -> !val.isBlank())
                .orElse(fallback);
    }

    private List<String> extractRoles(Jwt jwt) {
        return Optional.ofNullable(jwt.getClaimAsMap("realm_access"))
                .map(m -> m.get("roles"))
                .filter(List.class::isInstance)
                .map(List.class::cast)
                .map(list -> ((List<?>) list).stream().map(String::valueOf).collect(Collectors.toList()))
                .orElseGet(List::of);
    }
}
