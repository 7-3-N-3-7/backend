package com.platform.features.clinic;

import com.platform.core.BaseDomainCore.ErrorCode;
import com.platform.features.clinic.ClinicDtos.DeleteServiceResponseDto;
import com.platform.features.clinic.ClinicDtos.ServiceUpsertRequestDto;
import com.platform.features.clinic.ClinicDtos.TherapistOnboardingRequestDto;
import com.platform.features.clinic.ClinicEntities.ClientProfile;
import com.platform.features.clinic.ClinicEntities.Organisation;
import com.platform.features.clinic.ClinicEntities.ProviderProfile;
import com.platform.features.clinic.ClinicEntities.Service;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

// Package-private domain helper for organisation onboarding and service catalog management.
// Instantiated by ClinicPlatformService, which owns Spring @Transactional boundaries.
class ClinicCatalogService {

    @FunctionalInterface
    interface MissingFieldsResolver {
        List<String> resolve(ProviderProfile provider, Organisation organisation, ClientProfile clientProfile);
    }

    private final ClientProfileRepository clientProfileRepository;
    private final OrganisationRepository organisationRepository;
    private final ProviderProfileRepository providerProfileRepository;
    private final ServiceRepository serviceRepository;

    ClinicCatalogService(
            ClientProfileRepository clientProfileRepository,
            OrganisationRepository organisationRepository,
            ProviderProfileRepository providerProfileRepository,
            ServiceRepository serviceRepository
    ) {
        this.clientProfileRepository = clientProfileRepository;
        this.organisationRepository = organisationRepository;
        this.providerProfileRepository = providerProfileRepository;
        this.serviceRepository = serviceRepository;
    }

    // Matches explicitly provider-owned services first; org-wide services (provider == null) fall back to organisation ID.
    boolean isTherapistService(Service s, ProviderProfile provider) {
        Optional<ProviderProfile> serviceProvider = s.findProvider();
        if (serviceProvider.isPresent()) {
            return Objects.equals(provider.getId(), serviceProvider.get().getId());
        }
        return provider.findOrganisation()
                .map(Organisation::getId)
                .filter(orgId -> s.findOrganisation().map(Organisation::getId).filter(sOrgId -> Objects.equals(orgId, sOrgId)).isPresent())
                .isPresent();
    }

    List<Organisation> getOrganisations() {
        return organisationRepository.findAll();
    }

    // Upserts Organisation by CVR number (presence-checked; currency is strictly ISO 4217 validated).
    // Guards against stringified JS "undefined"/"null" userUuid values before falling back to JWT sub,
    // and inherits organisation videoMeetingUrl/IBAN/currency onto the ProviderProfile when unset.
    ProviderProfile onboardTherapist(
            TherapistOnboardingRequestDto payload,
            Authentication auth,
            Function<Jwt, UUID> userUuidExtractor
    ) {
        String cvr = payload != null && payload.cvrNumber() != null ? payload.cvrNumber().trim() : "";
        String orgName = payload != null && payload.organisationName() != null ? payload.organisationName().trim() : "";
        ErrorCode.BAD_REQUEST.require(!cvr.isEmpty(), "CVR number is required");

        Organisation organisation = organisationRepository.findByCvrNumber(cvr)
                .orElseGet(() -> {
                    ErrorCode.BAD_REQUEST.require(!orgName.isEmpty(), "Organisation name is required when creating a new CVR");
                    return organisationRepository.save(new Organisation(cvr, orgName));
                });

        if (!orgName.isEmpty()) {
            organisation.setName(orgName);
        }
        if (payload.address() != null) {
            organisation.setAddress(payload.address().trim());
        }
        if (payload.postalCode() != null) {
            organisation.setPostalCode(payload.postalCode().trim());
        }
        if (payload.phoneNumber() != null) {
            organisation.setPhoneNumber(payload.phoneNumber().trim());
        }
        if (payload.email() != null) {
            organisation.setEmail(payload.email().trim());
        }
        if (payload.videoMeetingUrl() != null) {
            organisation.setVideoMeetingUrl(payload.videoMeetingUrl().trim());
        }
        if (payload.iban() != null) {
            organisation.setIban(payload.iban().trim());
        }
        if (payload.currency() != null && !payload.currency().isBlank()) {
            try {
                organisation.setCurrency(payload.currency().trim());
            } catch (IllegalArgumentException e) {
                throw ErrorCode.BAD_REQUEST.toException("Invalid ISO 4217 currency code: " + payload.currency());
            }
        }
        organisationRepository.save(organisation);

        UUID userUuid = null;
        String rawUserUuid = payload.userUuid();
        if (rawUserUuid != null && !rawUserUuid.trim().isEmpty() && !"undefined".equalsIgnoreCase(rawUserUuid.trim()) && !"null".equalsIgnoreCase(rawUserUuid.trim())) {
            try {
                userUuid = UUID.fromString(rawUserUuid.trim());
            } catch (IllegalArgumentException ignored) {
            }
        }
        if (userUuid == null) {
            userUuid = (auth != null && auth.getPrincipal() instanceof Jwt jwt)
                    ? userUuidExtractor.apply(jwt)
                    : UUID.randomUUID();
        }

        ProviderProfile profile = providerProfileRepository.findByUserUuid(userUuid)
                .orElseGet(ProviderProfile::new);
        profile.setUserUuid(userUuid);
        if (payload.displayName() != null) {
            profile.setDisplayName(payload.displayName());
        } else if (profile.getDisplayName() == null) {
            profile.setDisplayName("");
        }
        profile.setOrganisation(organisation);
        String requestedBio = payload.biography() != null ? payload.biography() : payload.bioDa();
        if (requestedBio != null) {
            profile.setBiography(requestedBio);
        } else if (profile.getBiography() == null) {
            profile.setBiography("");
        }
        if (payload.workingHoursJson() != null) {
            profile.setWorkingHoursJson(payload.workingHoursJson());
        } else if (profile.getWorkingHoursJson() == null) {
            profile.setWorkingHoursJson("");
        }
        if (payload.videoMeetingUrl() != null) {
            profile.setVideoMeetingUrl(payload.videoMeetingUrl().trim());
        } else if (profile.getVideoMeetingUrl() == null || profile.getVideoMeetingUrl().isBlank()) {
            profile.setVideoMeetingUrl(organisation.getVideoMeetingUrl());
        }
        if (payload.iban() != null) {
            profile.setIban(payload.iban().trim());
        } else if (profile.getIban() == null || profile.getIban().isBlank()) {
            profile.setIban(organisation.getIban());
        }
        if (payload.currency() != null && !payload.currency().isBlank()) {
            profile.setCurrency(organisation.getCurrency());
        }

        return providerProfileRepository.save(profile);
    }

    List<Service> getAllServices() {
        return getServices(null, false);
    }

    List<Service> getServices(UUID therapistUuid, boolean activeOnly) {
        List<Service> pool;
        if (therapistUuid == null) {
            pool = serviceRepository.findAll();
        } else {
            ProviderProfile provider = providerProfileRepository.findByUserUuid(therapistUuid).orElse(null);
            if (provider == null) {
                return List.of();
            }
            pool = serviceRepository.findAll().stream()
                    .filter(s -> isTherapistService(s, provider))
                    .collect(Collectors.toList());
        }
        if (!activeOnly) {
            return pool;
        }
        return pool.stream()
                .filter(s -> Boolean.TRUE.equals(s.getIsActive()))
                .collect(Collectors.toList());
    }

    // Readiness gate required before a therapist may publish or edit billable services: verifies
    // CVR, org name, working hours, contact info (org -> client profile fallback), and IBAN (provider -> org fallback).
    List<String> getMissingProfileFields(ProviderProfile provider, Organisation organisation, ClientProfile clientProfile) {
        Organisation org = organisation != null ? organisation : (provider != null ? provider.getOrganisation() : null);
        List<String> missing = new ArrayList<>();
        if (org == null || org.getCvrNumber() == null || org.getCvrNumber().trim().isBlank()) {
            missing.add("CVR-nummer");
        }
        if (org == null || org.getName() == null || org.getName().trim().isBlank()) {
            missing.add("organisationsnavn");
        }
        if (provider == null || provider.getWorkingHoursJson() == null || provider.getWorkingHoursJson().trim().isBlank()) {
            missing.add("arbejdstider");
        }

        String address = (org != null && org.getAddress() != null && !org.getAddress().trim().isBlank())
                ? org.getAddress().trim()
                : (clientProfile != null && clientProfile.getHomeAddress() != null ? clientProfile.getHomeAddress().trim() : "");
        if (address.isBlank()) {
            missing.add("hjemmeadresse");
        }

        String postalCode = (org != null && org.getPostalCode() != null && !org.getPostalCode().trim().isBlank())
                ? org.getPostalCode().trim()
                : (clientProfile != null && clientProfile.getPostalCode() != null ? clientProfile.getPostalCode().trim() : "");
        if (postalCode.isBlank()) {
            missing.add("postnummer");
        }

        String phoneNumber = (org != null && org.getPhoneNumber() != null && !org.getPhoneNumber().trim().isBlank())
                ? org.getPhoneNumber().trim()
                : (clientProfile != null && clientProfile.getPhoneNumber() != null ? clientProfile.getPhoneNumber().trim() : "");
        if (phoneNumber.isBlank()) {
            missing.add("telefonnummer");
        }

        String iban = Optional.ofNullable(provider)
                .flatMap(ProviderProfile::findIban)
                .or(() -> Optional.ofNullable(org).flatMap(Organisation::findIban))
                .orElse("");
        if (iban.isBlank()) {
            missing.add("IBAN");
        }
        return missing;
    }

    Service createService(
            ServiceUpsertRequestDto payload,
            Authentication auth,
            Function<Jwt, UUID> userUuidExtractor,
            MissingFieldsResolver missingFieldsResolver
    ) {
        String rawName = payload != null ? (payload.name() != null ? payload.name() : payload.nameDa()) : null;
        String name = rawName != null ? rawName.trim() : "";
        String rawDescription = payload != null ? (payload.description() != null ? payload.description() : payload.descriptionDa()) : null;
        String description = rawDescription != null ? rawDescription.trim() : "";
        int durationMinutes = payload != null && payload.durationMinutes() != null ? payload.durationMinutes() : 60;
        Double rawPrice = payload != null ? (payload.price() != null ? payload.price() : payload.priceDkk()) : null;
        double price = rawPrice != null ? rawPrice : 0.0;
        String location = payload != null && payload.location() != null ? payload.location().trim() : "";

        UUID therapistUuid = null;
        if (payload != null && payload.therapistUuid() != null && !payload.therapistUuid().isBlank()) {
            therapistUuid = UUID.fromString(payload.therapistUuid().trim());
        } else if (payload != null && payload.userUuid() != null && !payload.userUuid().isBlank()) {
            therapistUuid = UUID.fromString(payload.userUuid().trim());
        }

        ProviderProfile provider = null;
        if (payload != null && payload.providerProfileId() != null && !payload.providerProfileId().isBlank()) {
            UUID providerId = UUID.fromString(payload.providerProfileId().trim());
            provider = providerProfileRepository.findById(providerId).orElse(null);
            if (provider != null && therapistUuid == null) {
                therapistUuid = provider.getUserUuid();
            }
        }

        if (therapistUuid == null && auth != null && auth.getPrincipal() instanceof Jwt jwt) {
            therapistUuid = userUuidExtractor.apply(jwt);
        }

        if (provider == null && therapistUuid != null) {
            provider = providerProfileRepository.findByUserUuid(therapistUuid).orElse(null);
        }

        Organisation organisation = null;
        if (payload != null && payload.organisationId() != null && !payload.organisationId().isBlank()) {
            UUID orgId = UUID.fromString(payload.organisationId().trim());
            organisation = organisationRepository.findById(orgId).orElse(null);
        }
        if (organisation == null && provider != null && provider.getOrganisation() != null) {
            organisation = provider.getOrganisation();
        }

        ClientProfile clientProfile = therapistUuid != null
                ? clientProfileRepository.findByUserId(therapistUuid).orElse(null)
                : null;

        List<String> missing = missingFieldsResolver.resolve(provider, organisation, clientProfile);
        ErrorCode.BAD_REQUEST.require(
                missing.isEmpty(),
                "Du kan ikke oprette en service/ydelse før du har udfyldt: " + String.join(", ", missing)
        );

        // Idempotent upsert keyed by (case-insensitive name, providerId, organisationId); any legacy
        // duplicate rows matching the same tuple are cleaned up in place (mirrored in deleteService).
        final UUID targetProviderId = provider != null ? provider.getId() : null;
        final UUID targetOrgId = organisation != null ? organisation.getId() : null;

        List<Service> matching = serviceRepository.findAll().stream()
                .filter(s -> s.getName() != null && s.getName().trim().equalsIgnoreCase(name))
                .filter(s -> Objects.equals(s.getProvider() != null ? s.getProvider().getId() : null, targetProviderId))
                .filter(s -> Objects.equals(s.getOrganisation() != null ? s.getOrganisation().getId() : null, targetOrgId))
                .collect(Collectors.toList());

        Service service;
        if (!matching.isEmpty()) {
            service = matching.get(0);
            if (matching.size() > 1) {
                for (int i = 1; i < matching.size(); i++) {
                    serviceRepository.delete(matching.get(i));
                }
            }
        } else {
            service = new Service();
        }

        String rawCurrency = payload != null && payload.currency() != null ? payload.currency().trim() : null;
        if (rawCurrency == null || rawCurrency.isBlank()) {
            rawCurrency = provider != null ? provider.getCurrency() : (organisation != null ? organisation.getCurrency() : "DKK");
        }
        try {
            service.setCurrency(rawCurrency);
        } catch (IllegalArgumentException e) {
            throw ErrorCode.BAD_REQUEST.toException("Invalid ISO 4217 currency code: " + rawCurrency);
        }

        service.setName(name);
        service.setDescription(description);
        service.setDurationMinutes(durationMinutes);
        service.setPrice(price);
        service.setLocation(location);
        service.setIsActive(true);
        service.setProvider(provider);
        service.setOrganisation(organisation);

        return serviceRepository.save(service);
    }

    Service updateService(
            UUID id,
            ServiceUpsertRequestDto payload,
            Authentication auth,
            Function<Jwt, UUID> userUuidExtractor,
            MissingFieldsResolver missingFieldsResolver
    ) {
        Service service = serviceRepository.findById(id)
                .orElseThrow(ErrorCode.NOT_FOUND.supply("Service not found"));

        UUID therapistUuid = null;
        if (payload != null && payload.therapistUuid() != null && !payload.therapistUuid().isBlank()) {
            therapistUuid = UUID.fromString(payload.therapistUuid().trim());
        } else if (payload != null && payload.userUuid() != null && !payload.userUuid().isBlank()) {
            therapistUuid = UUID.fromString(payload.userUuid().trim());
        }

        ProviderProfile provider = service.getProvider();
        if (payload != null && payload.providerProfileId() != null && !payload.providerProfileId().isBlank()) {
            UUID providerId = UUID.fromString(payload.providerProfileId().trim());
            provider = providerProfileRepository.findById(providerId).orElse(null);
        }
        if (provider != null && therapistUuid == null) {
            therapistUuid = provider.getUserUuid();
        }
        if (therapistUuid == null && auth != null && auth.getPrincipal() instanceof Jwt jwt) {
            therapistUuid = userUuidExtractor.apply(jwt);
        }
        if (provider == null && therapistUuid != null) {
            provider = providerProfileRepository.findByUserUuid(therapistUuid).orElse(null);
        }

        Organisation organisation = service.getOrganisation();
        if (payload != null && payload.organisationId() != null && !payload.organisationId().isBlank()) {
            UUID orgId = UUID.fromString(payload.organisationId().trim());
            organisation = organisationRepository.findById(orgId).orElse(null);
        }
        if (organisation == null && provider != null && provider.getOrganisation() != null) {
            organisation = provider.getOrganisation();
        }

        ClientProfile clientProfile = therapistUuid != null
                ? clientProfileRepository.findByUserId(therapistUuid).orElse(null)
                : null;

        List<String> missing = missingFieldsResolver.resolve(provider, organisation, clientProfile);
        ErrorCode.BAD_REQUEST.require(
                missing.isEmpty(),
                "Du kan ikke opdatere en service/ydelse før du har udfyldt: " + String.join(", ", missing)
        );

        if (payload != null) {
            String updatedName = payload.name() != null ? payload.name() : payload.nameDa();
            if (updatedName != null) {
                service.setName(updatedName.trim());
            }
            String updatedDesc = payload.description() != null ? payload.description() : payload.descriptionDa();
            if (updatedDesc != null) {
                service.setDescription(updatedDesc.trim());
            }
            if (payload.durationMinutes() != null) {
                service.setDurationMinutes(payload.durationMinutes());
            }
            Double updatedPrice = payload.price() != null ? payload.price() : payload.priceDkk();
            if (updatedPrice != null) {
                service.setPrice(updatedPrice);
            }
            if (payload.currency() != null) {
                try {
                    service.setCurrency(payload.currency().trim());
                } catch (IllegalArgumentException e) {
                    throw ErrorCode.BAD_REQUEST.toException("Invalid ISO 4217 currency code: " + payload.currency());
                }
            }
            if (payload.location() != null) {
                service.setLocation(payload.location().trim());
            }
            if (payload.isActive() != null) {
                service.setIsActive(payload.isActive());
            }
            service.setProvider(provider);
            service.setOrganisation(organisation);
        }

        return serviceRepository.save(service);
    }

    // Removes the target service plus any legacy duplicate rows matching the same (name, provider, org) tuple.
    DeleteServiceResponseDto deleteService(UUID id) {
        Service service = serviceRepository.findById(id)
                .orElseThrow(ErrorCode.NOT_FOUND.supply("Service not found"));

        String targetName = service.getName() != null ? service.getName().trim() : "";
        UUID targetProviderId = service.getProvider() != null ? service.getProvider().getId() : null;
        UUID targetOrgId = service.getOrganisation() != null ? service.getOrganisation().getId() : null;

        List<Service> toDelete = serviceRepository.findAll().stream()
                .filter(s -> Objects.equals(s.getId(), id) || (
                        s.getName() != null
                                && s.getName().trim().equalsIgnoreCase(targetName)
                                && Objects.equals(s.getProvider() != null ? s.getProvider().getId() : null, targetProviderId)
                                && Objects.equals(s.getOrganisation() != null ? s.getOrganisation().getId() : null, targetOrgId)
                ))
                .collect(Collectors.toList());

        serviceRepository.deleteAll(toDelete);
        return new DeleteServiceResponseDto(id, toDelete.size());
    }

    Service toggleServiceActive(UUID id) {
        Service service = serviceRepository.findById(id)
                .orElseThrow(ErrorCode.NOT_FOUND.supply("Service not found"));
        service.setIsActive(!service.getIsActive());
        return serviceRepository.save(service);
    }
}
