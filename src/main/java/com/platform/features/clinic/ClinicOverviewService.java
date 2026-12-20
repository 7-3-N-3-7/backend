package com.platform.features.clinic;

import com.platform.features.appointment.AppointmentFeature.AppointmentPort;
import com.platform.features.appointment.AppointmentFeature.AppointmentSnapshot;
import com.platform.features.clinic.ClinicDtos.ClientOverviewAppointmentDto;
import com.platform.features.clinic.ClinicDtos.ClientOverviewDto;
import com.platform.features.clinic.ClinicDtos.ClientOverviewHandshakeDto;
import com.platform.features.clinic.ClinicDtos.ClientProfileDto;
import com.platform.features.clinic.ClinicDtos.ClinicDirectoryDto;
import com.platform.features.clinic.ClinicDtos.OrganisationDto;
import com.platform.features.clinic.ClinicDtos.ProviderProfileDto;
import com.platform.features.clinic.ClinicDtos.ServiceDto;
import com.platform.features.clinic.ClinicDtos.TherapistOverviewAppointmentDto;
import com.platform.features.clinic.ClinicDtos.TherapistOverviewClientDto;
import com.platform.features.clinic.ClinicDtos.TherapistOverviewDto;
import com.platform.features.clinic.ClinicEntities.ClientProfile;
import com.platform.features.clinic.ClinicEntities.ClientTherapistHandshake;
import com.platform.features.clinic.ClinicEntities.Organisation;
import com.platform.features.clinic.ClinicEntities.ProviderProfile;
import com.platform.features.clinic.ClinicEntities.Service;
import com.platform.features.journal.JournalFeature.JournalEntryDto;
import com.platform.features.journal.JournalFeature.JournalEntrySnapshot;
import com.platform.features.journal.JournalFeature.JournalPort;
import com.platform.features.psychotraumatology.PsychotraumatologyFeature.Pcl5TestSnapshot;
import com.platform.features.psychotraumatology.PsychotraumatologyFeature.PsychotraumatologyPort;
import com.platform.features.psychotraumatology.PsychotraumatologyFeature.PsychotraumatologyTestDto;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

// Package-private read-model aggregator composing clinic entities with cross-slice snapshots
// (AppointmentPort, JournalPort, PsychotraumatologyPort) without touching foreign repositories.
class ClinicOverviewService {

    private final ClientProfileRepository clientProfileRepository;
    private final OrganisationRepository organisationRepository;
    private final ProviderProfileRepository providerProfileRepository;
    private final ServiceRepository serviceRepository;
    private final HandshakeRepository handshakeRepository;
    private final AppointmentPort appointmentRepository;
    private final JournalPort journalEntryRepository;
    private final PsychotraumatologyPort psychotraumatologyTestRepository;
    private final ClinicCatalogService catalogService;
    private final Function<ClientProfile, ClientProfileDto> clientProfileMapper;

    ClinicOverviewService(
            ClientProfileRepository clientProfileRepository,
            OrganisationRepository organisationRepository,
            ProviderProfileRepository providerProfileRepository,
            ServiceRepository serviceRepository,
            HandshakeRepository handshakeRepository,
            AppointmentPort appointmentRepository,
            JournalPort journalEntryRepository,
            PsychotraumatologyPort psychotraumatologyTestRepository,
            ClinicCatalogService catalogService,
            Function<ClientProfile, ClientProfileDto> clientProfileMapper
    ) {
        this.clientProfileRepository = clientProfileRepository;
        this.organisationRepository = organisationRepository;
        this.providerProfileRepository = providerProfileRepository;
        this.serviceRepository = serviceRepository;
        this.handshakeRepository = handshakeRepository;
        this.appointmentRepository = appointmentRepository;
        this.journalEntryRepository = journalEntryRepository;
        this.psychotraumatologyTestRepository = psychotraumatologyTestRepository;
        this.catalogService = catalogService;
        this.clientProfileMapper = clientProfileMapper;
    }

    ClinicDirectoryDto getMarketplaceDirectory() {
        List<OrganisationDto> organisations = organisationRepository.findAll().stream()
                .map(OrganisationDto::fromEntity)
                .toList();
        List<ProviderProfileDto> providers = providerProfileRepository.findAll().stream()
                .map(ProviderProfileDto::fromEntity)
                .toList();
        List<ServiceDto> services = serviceRepository.findAll().stream()
                .map(ServiceDto::fromEntity)
                .toList();
        return new ClinicDirectoryDto(organisations, providers, services);
    }

    ClientOverviewDto getClientOverview(UUID clientUuid) {
        ClientProfile clientProfile = clientProfileRepository.findByUserId(clientUuid).orElse(null);
        ProviderProfile providerProfile = providerProfileRepository.findByUserUuid(clientUuid).orElse(null);
        List<ProviderProfile> allProviders = providerProfileRepository.findAll();
        Map<UUID, ProviderProfile> providerByUserUuid = allProviders.stream()
                .filter(p -> p.getUserUuid() != null)
                .collect(Collectors.toMap(ProviderProfile::getUserUuid, p -> p, (a, b) -> a));

        List<Service> allServices = serviceRepository.findAll();
        Map<UUID, Service> serviceById = allServices.stream()
                .filter(s -> s.getId() != null)
                .collect(Collectors.toMap(Service::getId, s -> s, (a, b) -> a));

        List<AppointmentSnapshot> rawAppointments = appointmentRepository != null
                ? appointmentRepository.findSnapshotsByClientUuid(clientUuid)
                : List.of();

        List<ClientOverviewAppointmentDto> enrichedAppointments = new ArrayList<>();
        for (AppointmentSnapshot apt : rawAppointments) {
            ProviderProfile tp = providerByUserUuid.get(apt.therapistUuid());
            Service srv = apt.serviceId() != null ? serviceById.get(apt.serviceId()) : null;
            String effectiveLocation = apt.location();
            if (effectiveLocation == null || effectiveLocation.isBlank()) {
                effectiveLocation = srv != null ? srv.getLocation() : null;
            }
            // Dynamically resolves placeholder locations: expands online/video slots with the therapist/org meeting URL.
            String videoMeetingUrl = Optional.ofNullable(tp)
                    .flatMap(ProviderProfile::findVideoMeetingUrl)
                    .or(() -> Optional.ofNullable(tp).flatMap(ProviderProfile::findOrganisation).flatMap(Organisation::findVideoMeetingUrl))
                    .orElse(null);
            if (effectiveLocation != null && (effectiveLocation.toLowerCase().contains("online") || effectiveLocation.toLowerCase().contains("video"))) {
                if (videoMeetingUrl != null) {
                    effectiveLocation = "Online: " + videoMeetingUrl;
                }
            }
            enrichedAppointments.add(new ClientOverviewAppointmentDto(
                    apt.id(),
                    apt.clientUuid(),
                    apt.therapistUuid(),
                    tp != null ? tp.getDisplayName() : null,
                    tp != null && tp.getOrganisation() != null ? tp.getOrganisation().getName() : null,
                    tp != null && tp.getOrganisation() != null ? tp.getOrganisation().getCvrNumber() : null,
                    apt.serviceId(),
                    srv != null ? srv.getName() : apt.title(),
                    srv != null ? srv.getPrice() : null,
                    srv != null ? srv.getCurrency() : (tp != null ? tp.getCurrency() : "DKK"),
                    effectiveLocation,
                    videoMeetingUrl,
                    apt.startTime(),
                    apt.endTime(),
                    apt.title(),
                    apt.status(),
                    apt.gitCommitHash(),
                    apt.journalEntryId()
            ));
        }

        List<ClientTherapistHandshake> rawHandshakes = handshakeRepository.findByClientUuid(clientUuid);
        List<ClientOverviewHandshakeDto> enrichedHandshakes = new ArrayList<>();
        for (ClientTherapistHandshake hs : rawHandshakes) {
            ProviderProfile tp = providerByUserUuid.get(hs.getTherapistUuid());
            enrichedHandshakes.add(new ClientOverviewHandshakeDto(
                    hs.getId(),
                    hs.getClientUuid(),
                    hs.getTherapistUuid(),
                    tp != null ? tp.getDisplayName() : hs.getTherapistName(),
                    tp != null && tp.getOrganisation() != null ? tp.getOrganisation().getName() : hs.getOrganisationName(),
                    tp != null && tp.getOrganisation() != null ? tp.getOrganisation().getCvrNumber() : null,
                    hs.getStatus(),
                    hs.getGrantedAt(),
                    hs.getRevokedAt(),
                    hs.getValidFrom(),
                    hs.getValidTo(),
                    hs.getHistoryStartDate(),
                    hs.getHistoryEndDate(),
                    hs.getAllowedBranches(),
                    hs.getAllowedBranchesList(),
                    hs.getCustomRestrictions(),
                    hs.getCustomRestrictionsList(),
                    hs.isCurrentlyValid()
            ));
        }

        List<JournalEntrySnapshot> journals = journalEntryRepository != null
                ? journalEntryRepository.findSnapshotsByClientUuidOrderByTimestampDesc(clientUuid)
                : List.of();
        List<JournalEntryDto> journalDtos = journals.stream()
                .map(e -> new JournalEntryDto(
                        e.id(),
                        e.title(),
                        e.content(),
                        e.moodRating(),
                        e.sharedWithTherapists(),
                        e.sharedTherapistUuids(),
                        e.clientUuid(),
                        e.appointmentId(),
                        e.gitBranch(),
                        e.timestamp(),
                        e.gitCommitHash()
                ))
                .toList();

        List<Pcl5TestSnapshot> tests = psychotraumatologyTestRepository != null
                ? psychotraumatologyTestRepository.findSnapshotsByClientUuid(clientUuid)
                : List.of();
        List<PsychotraumatologyTestDto> testDtos = tests.stream()
                .map(t -> new PsychotraumatologyTestDto(
                        t.id(),
                        t.clientUuid(),
                        t.therapistUuid(),
                        t.testType(),
                        t.score(),
                        t.severity(),
                        t.answersJson(),
                        t.timestamp()
                ))
                .toList();

        // Dual-role guard: hide the caller's own provider profile and services from marketplace booking lists.
        List<ServiceDto> marketplaceServices = (providerProfile == null
                ? allServices.stream()
                : allServices.stream().filter(s -> !catalogService.isTherapistService(s, providerProfile)))
                .map(ServiceDto::fromEntity)
                .toList();

        List<ProviderProfileDto> visibleProviders = allProviders.stream()
                .filter(p -> p.getUserUuid() == null || !Objects.equals(clientUuid, p.getUserUuid()))
                .map(ProviderProfileDto::fromEntity)
                .toList();

        return new ClientOverviewDto(
                clientProfileMapper.apply(clientProfile),
                providerProfile != null ? ProviderProfileDto.fromEntity(providerProfile) : null,
                enrichedAppointments,
                enrichedHandshakes,
                journalDtos,
                testDtos,
                visibleProviders,
                marketplaceServices
        );
    }

    TherapistOverviewDto getTherapistOverview(UUID therapistUuid) {
        ProviderProfile provider = providerProfileRepository.findByUserUuid(therapistUuid).orElse(null);

        List<ClientProfile> allClients = clientProfileRepository.findAll();
        Map<UUID, ClientProfile> clientByUserId = allClients.stream()
                .filter(c -> c.getUserId() != null)
                .collect(Collectors.toMap(ClientProfile::getUserId, c -> c, (a, b) -> a));

        List<Service> allServices = serviceRepository.findAll();
        Map<UUID, Service> serviceById = allServices.stream()
                .filter(s -> s.getId() != null)
                .collect(Collectors.toMap(Service::getId, s -> s, (a, b) -> a));

        List<ServiceDto> therapistServices = (provider == null
                ? allServices.stream()
                : allServices.stream().filter(s -> catalogService.isTherapistService(s, provider)))
                .map(ServiceDto::fromEntity)
                .toList();

        List<AppointmentSnapshot> rawAppointments = appointmentRepository != null
                ? appointmentRepository.findSnapshotsByTherapistUuid(therapistUuid)
                : List.of();

        Map<String, Integer> dailyCounts = new LinkedHashMap<>();
        List<TherapistOverviewAppointmentDto> enrichedAppointments = new ArrayList<>();

        for (AppointmentSnapshot apt : rawAppointments) {
            if (!"CANCELLED".equalsIgnoreCase(apt.status()) && apt.startTime() != null) {
                String dateKey = apt.startTime().toLocalDate().toString();
                dailyCounts.put(dateKey, dailyCounts.getOrDefault(dateKey, 0) + 1);
            }
            ClientProfile cp = clientByUserId.get(apt.clientUuid());
            Service srv = apt.serviceId() != null ? serviceById.get(apt.serviceId()) : null;
            String effectiveLocation = apt.location();
            if (effectiveLocation == null || effectiveLocation.isBlank()) {
                effectiveLocation = srv != null ? srv.getLocation() : null;
            }
            // Dynamically resolves placeholder locations: expands home-visit labels with the client's home address
            // and online/video labels with the therapist/org meeting URL.
            if (effectiveLocation != null && (effectiveLocation.toLowerCase().contains("klient") || effectiveLocation.toLowerCase().contains("client") || effectiveLocation.toLowerCase().contains("hjemmebesøg"))) {
                if (cp != null && cp.getHomeAddress() != null && !cp.getHomeAddress().isBlank()) {
                    effectiveLocation = "Hos klienten: " + cp.getHomeAddress().trim() + (cp.getPostalCode() != null && !cp.getPostalCode().isBlank() ? ", " + cp.getPostalCode().trim() : "");
                }
            }

            String videoMeetingUrl = Optional.ofNullable(provider)
                    .flatMap(ProviderProfile::findVideoMeetingUrl)
                    .or(() -> Optional.ofNullable(provider).flatMap(ProviderProfile::findOrganisation).flatMap(Organisation::findVideoMeetingUrl))
                    .orElse(null);
            if (effectiveLocation != null && (effectiveLocation.toLowerCase().contains("online") || effectiveLocation.toLowerCase().contains("video"))) {
                if (videoMeetingUrl != null) {
                    effectiveLocation = "Online: " + videoMeetingUrl;
                }
            }

            enrichedAppointments.add(new TherapistOverviewAppointmentDto(
                    apt.id(),
                    apt.clientUuid(),
                    cp != null ? cp.getFullName() : null,
                    cp != null ? cp.getPhoneNumber() : null,
                    cp != null ? cp.getEmail() : null,
                    cp != null ? cp.getHomeAddress() : null,
                    cp != null ? cp.getPostalCode() : null,
                    apt.therapistUuid(),
                    apt.serviceId(),
                    srv != null ? srv.getName() : apt.title(),
                    effectiveLocation,
                    videoMeetingUrl,
                    srv != null ? srv.getPrice() : null,
                    srv != null ? srv.getCurrency() : (provider != null ? provider.getCurrency() : "DKK"),
                    apt.startTime(),
                    apt.endTime(),
                    apt.title(),
                    apt.status(),
                    apt.gitCommitHash(),
                    apt.journalEntryId()
            ));
        }

        // GDPR privacy gate: exclude self from roster and expose clinical metrics (mood, PCL-5) only
        // when an ACTIVE handshake exists, respecting allowed branches, NO_MOOD_SCORES, and NO_PCL5_SCORES.
        // Note: checks status == "ACTIVE" directly (without the date-window bounds enforced by isCurrentlyValid()).
        List<ClientTherapistHandshake> handshakes = handshakeRepository.findByTherapistUuid(therapistUuid);
        Set<UUID> rosterClientUuids = new LinkedHashSet<>();
        handshakes.forEach(h -> rosterClientUuids.add(h.getClientUuid()));
        rawAppointments.forEach(a -> rosterClientUuids.add(a.clientUuid()));
        rosterClientUuids.remove(null);
        rosterClientUuids.remove(therapistUuid);

        List<TherapistOverviewClientDto> clientRoster = new ArrayList<>();
        for (UUID cUuid : rosterClientUuids) {
            ClientProfile cp = clientByUserId.get(cUuid);
            Optional<ClientTherapistHandshake> hsOpt = handshakes.stream()
                    .filter(h -> cUuid.equals(h.getClientUuid()))
                    .findFirst();

            boolean hasActiveHandshake = hsOpt.map(h -> "ACTIVE".equalsIgnoreCase(h.getStatus())).orElse(false);
            Integer latestMood = null;
            Integer latestPcl5Score = null;
            String latestPcl5Severity = null;

            if (hasActiveHandshake) {
                ClientTherapistHandshake hs = hsOpt.get();
                List<JournalEntrySnapshot> cJournals = journalEntryRepository != null
                        ? journalEntryRepository.findSnapshotsByClientUuidOrderByTimestampDesc(cUuid)
                        : List.of();
                cJournals = cJournals.stream()
                        .filter(j -> hs.isBranchAllowed(j.gitBranch()))
                        .collect(Collectors.toList());
                if (!cJournals.isEmpty()) {
                    JournalEntrySnapshot latestEntry = cJournals.get(0);
                    if (!hs.hasRestrictionForBranch(latestEntry.gitBranch(), "NO_MOOD_SCORES")) {
                        latestMood = latestEntry.moodRating();
                    }
                }

                if (!hs.hasCustomRestriction("NO_PCL5_SCORES")) {
                    List<Pcl5TestSnapshot> cTests = psychotraumatologyTestRepository != null
                            ? psychotraumatologyTestRepository.findSnapshotsByClientUuid(cUuid)
                            : List.of();
                    latestPcl5Score = cTests.isEmpty() ? null : cTests.get(cTests.size() - 1).score();
                    latestPcl5Severity = cTests.isEmpty() ? null : cTests.get(cTests.size() - 1).severity();
                }
            }

            Optional<AppointmentSnapshot> nextApt = rawAppointments.stream()
                    .filter(a -> cUuid.equals(a.clientUuid()) && !"CANCELLED".equalsIgnoreCase(a.status()))
                    .sorted(Comparator.comparing(AppointmentSnapshot::startTime))
                    .findFirst();

            clientRoster.add(new TherapistOverviewClientDto(
                    cUuid,
                    cp != null ? cp.getFullName() : hsOpt.map(ClientTherapistHandshake::getClientName).orElse(null),
                    cp != null && cp.getDateOfBirth() != null ? cp.getDateOfBirth().toString() : null,
                    cp != null ? cp.getPhoneNumber() : null,
                    cp != null ? cp.getEmail() : null,
                    cp != null ? cp.getHomeAddress() : null,
                    cp != null ? cp.getPostalCode() : null,
                    hsOpt.map(ClientTherapistHandshake::getId).orElse(null),
                    hsOpt.map(ClientTherapistHandshake::getStatus).orElse("NONE"),
                    hsOpt.map(ClientTherapistHandshake::getAllowedBranches).orElse(null),
                    hsOpt.map(ClientTherapistHandshake::getCustomRestrictions).orElse(null),
                    hsOpt.map(ClientTherapistHandshake::getBranchRestrictions).orElse(null),
                    latestMood,
                    latestPcl5Score,
                    latestPcl5Severity,
                    nextApt.map(a -> a.startTime().toString()).orElse(null)
            ));
        }

        ClientProfile therapistClientProfile = clientProfileRepository.findByUserId(therapistUuid).orElse(null);
        List<String> missingFields = catalogService.getMissingProfileFields(provider, null, therapistClientProfile);

        return new TherapistOverviewDto(
                therapistUuid,
                provider != null ? ProviderProfileDto.fromEntity(provider) : null,
                clientProfileMapper.apply(therapistClientProfile),
                missingFields.isEmpty(),
                missingFields,
                enrichedAppointments,
                dailyCounts,
                clientRoster,
                therapistServices
        );
    }
}
