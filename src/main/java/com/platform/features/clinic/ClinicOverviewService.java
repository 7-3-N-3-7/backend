package com.platform.features.clinic;

import com.platform.features.appointment.AppointmentFeature.Appointment;
import com.platform.features.appointment.AppointmentFeature.AppointmentPort;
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
import com.platform.features.journal.JournalFeature.JournalEntry;
import com.platform.features.journal.JournalFeature.JournalEntryDto;
import com.platform.features.journal.JournalFeature.JournalPort;
import com.platform.features.psychotraumatology.PsychotraumatologyFeature.PsychotraumatologyPort;
import com.platform.features.psychotraumatology.PsychotraumatologyFeature.PsychotraumatologyTest;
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

        List<Appointment> rawAppointments = appointmentRepository != null
                ? appointmentRepository.findByClientUuid(clientUuid)
                : List.of();

        List<ClientOverviewAppointmentDto> enrichedAppointments = new ArrayList<>();
        for (Appointment apt : rawAppointments) {
            ProviderProfile tp = providerByUserUuid.get(apt.getTherapistUuid());
            Service srv = apt.getServiceId() != null ? serviceById.get(apt.getServiceId()) : null;
            String effectiveLocation = apt.getLocation();
            if (effectiveLocation == null || effectiveLocation.isBlank()) {
                effectiveLocation = srv != null ? srv.getLocation() : null;
            }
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
                    apt.getId(),
                    apt.getClientUuid(),
                    apt.getTherapistUuid(),
                    tp != null ? tp.getDisplayName() : null,
                    tp != null && tp.getOrganisation() != null ? tp.getOrganisation().getName() : null,
                    tp != null && tp.getOrganisation() != null ? tp.getOrganisation().getCvrNumber() : null,
                    apt.getServiceId(),
                    srv != null ? srv.getName() : apt.getTitle(),
                    srv != null ? srv.getPrice() : null,
                    srv != null ? srv.getCurrency() : (tp != null ? tp.getCurrency() : "DKK"),
                    effectiveLocation,
                    videoMeetingUrl,
                    apt.getStartTime(),
                    apt.getEndTime(),
                    apt.getTitle(),
                    apt.getStatus(),
                    apt.getGitCommitHash(),
                    apt.getJournalEntryId()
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

        List<JournalEntry> journals = journalEntryRepository != null
                ? journalEntryRepository.findByClientUuidOrderByTimestampDesc(clientUuid)
                : List.of();
        List<JournalEntryDto> journalDtos = journals.stream()
                .map(e -> new JournalEntryDto(
                        e.getId(),
                        e.getTitle(),
                        e.getContent(),
                        e.getMoodRating(),
                        e.getSharedWithTherapists(),
                        e.getSharedTherapistUuids(),
                        e.getClientUuid(),
                        e.getAppointmentId(),
                        e.getGitBranch(),
                        e.getTimestamp(),
                        e.getGitCommitHash()
                ))
                .toList();

        List<PsychotraumatologyTest> tests = psychotraumatologyTestRepository != null
                ? psychotraumatologyTestRepository.findByClientUuid(clientUuid)
                : List.of();
        List<PsychotraumatologyTestDto> testDtos = tests.stream()
                .map(t -> new PsychotraumatologyTestDto(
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

        List<Appointment> rawAppointments = appointmentRepository != null
                ? appointmentRepository.findByTherapistUuid(therapistUuid)
                : List.of();

        Map<String, Integer> dailyCounts = new LinkedHashMap<>();
        List<TherapistOverviewAppointmentDto> enrichedAppointments = new ArrayList<>();

        for (Appointment apt : rawAppointments) {
            if (!"CANCELLED".equalsIgnoreCase(apt.getStatus()) && apt.getStartTime() != null) {
                String dateKey = apt.getStartTime().toLocalDate().toString();
                dailyCounts.put(dateKey, dailyCounts.getOrDefault(dateKey, 0) + 1);
            }
            ClientProfile cp = clientByUserId.get(apt.getClientUuid());
            Service srv = apt.getServiceId() != null ? serviceById.get(apt.getServiceId()) : null;
            String effectiveLocation = apt.getLocation();
            if (effectiveLocation == null || effectiveLocation.isBlank()) {
                effectiveLocation = srv != null ? srv.getLocation() : null;
            }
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
                    apt.getId(),
                    apt.getClientUuid(),
                    cp != null ? cp.getFullName() : null,
                    cp != null ? cp.getPhoneNumber() : null,
                    cp != null ? cp.getEmail() : null,
                    cp != null ? cp.getHomeAddress() : null,
                    cp != null ? cp.getPostalCode() : null,
                    apt.getTherapistUuid(),
                    apt.getServiceId(),
                    srv != null ? srv.getName() : apt.getTitle(),
                    effectiveLocation,
                    videoMeetingUrl,
                    srv != null ? srv.getPrice() : null,
                    srv != null ? srv.getCurrency() : (provider != null ? provider.getCurrency() : "DKK"),
                    apt.getStartTime(),
                    apt.getEndTime(),
                    apt.getTitle(),
                    apt.getStatus(),
                    apt.getGitCommitHash(),
                    apt.getJournalEntryId()
            ));
        }

        List<ClientTherapistHandshake> handshakes = handshakeRepository.findByTherapistUuid(therapistUuid);
        Set<UUID> rosterClientUuids = new LinkedHashSet<>();
        handshakes.forEach(h -> rosterClientUuids.add(h.getClientUuid()));
        rawAppointments.forEach(a -> rosterClientUuids.add(a.getClientUuid()));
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
                List<JournalEntry> cJournals = journalEntryRepository != null
                        ? journalEntryRepository.findByClientUuidOrderByTimestampDesc(cUuid)
                        : List.of();
                cJournals = cJournals.stream()
                        .filter(j -> hs.isBranchAllowed(j.getGitBranch()))
                        .collect(Collectors.toList());
                if (!cJournals.isEmpty()) {
                    JournalEntry latestEntry = cJournals.get(0);
                    if (!hs.hasRestrictionForBranch(latestEntry.getGitBranch(), "NO_MOOD_SCORES")) {
                        latestMood = latestEntry.getMoodRating();
                    }
                }

                if (!hs.hasCustomRestriction("NO_PCL5_SCORES")) {
                    List<PsychotraumatologyTest> cTests = psychotraumatologyTestRepository != null
                            ? psychotraumatologyTestRepository.findByClientUuid(cUuid)
                            : List.of();
                    latestPcl5Score = cTests.isEmpty() ? null : cTests.get(cTests.size() - 1).getScore();
                    latestPcl5Severity = cTests.isEmpty() ? null : cTests.get(cTests.size() - 1).getSeverity();
                }
            }

            Optional<Appointment> nextApt = rawAppointments.stream()
                    .filter(a -> cUuid.equals(a.getClientUuid()) && !"CANCELLED".equalsIgnoreCase(a.getStatus()))
                    .sorted(Comparator.comparing(Appointment::getStartTime))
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
                    nextApt.map(a -> a.getStartTime().toString()).orElse(null)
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
