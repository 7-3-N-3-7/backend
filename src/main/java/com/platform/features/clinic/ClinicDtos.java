package com.platform.features.clinic;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.platform.core.BaseDomainCore.HasId;
import com.platform.features.clinic.ClinicEntities.ClientTherapistHandshake;
import com.platform.features.clinic.ClinicEntities.Organisation;
import com.platform.features.clinic.ClinicEntities.ProviderProfile;
import com.platform.features.clinic.ClinicEntities.Service;
import com.platform.features.journal.JournalFeature.JournalEntryDto;
import com.platform.features.psychotraumatology.PsychotraumatologyFeature.PsychotraumatologyTestDto;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

// Public OpenAPI/REST DTO contracts for the clinic slice. @JsonAlias("phone") on ClientProfileDto
// preserves compatibility with legacy frontend payloads sending "phone" instead of "phoneNumber".
public final class ClinicDtos {

    private ClinicDtos() {}

    public record ClientProfileDto(
            UUID id,
            UUID userId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String fullName,
            String dateOfBirth,
            String homeAddress,
            String postalCode,
            @JsonAlias("phone") String phoneNumber,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String email
    ) implements HasId {}

    public record OrganisationDto(
            UUID id,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String cvrNumber,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
            String address,
            String postalCode,
            String phoneNumber,
            String email,
            String videoMeetingUrl,
            String iban,
            String currency
    ) implements HasId {
        static OrganisationDto fromEntity(Organisation org) {
            return new OrganisationDto(
                    org.getId(),
                    org.getCvrNumber(),
                    org.getName(),
                    org.getAddress(),
                    org.getPostalCode(),
                    org.getPhoneNumber(),
                    org.getEmail(),
                    org.getVideoMeetingUrl(),
                    org.getIban(),
                    org.getCurrency()
            );
        }
    }

    public record ProviderProfileDto(
            UUID id,
            UUID userUuid,
            String displayName,
            UUID organisationId,
            String organisationName,
            OrganisationDto organisation,
            String biography,
            String workingHoursJson,
            String videoMeetingUrl,
            String iban,
            String currency
    ) implements HasId {
        static ProviderProfileDto fromEntity(ProviderProfile profile) {
            Organisation org = profile.getOrganisation();
            return new ProviderProfileDto(
                    profile.getId(),
                    profile.getUserUuid(),
                    profile.getDisplayName(),
                    org != null ? org.getId() : null,
                    org != null ? org.getName() : null,
                    org != null ? OrganisationDto.fromEntity(org) : null,
                    profile.getBiography(),
                    profile.getWorkingHoursJson(),
                    profile.getVideoMeetingUrl(),
                    profile.getIban(),
                    profile.getCurrency()
            );
        }
    }

    public record ServiceDto(
            UUID id,
            UUID providerProfileId,
            UUID organisationId,
            ProviderProfileDto provider,
            OrganisationDto organisation,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String name,
            String description,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Integer durationMinutes,
            Double price,
            String location,
            String currency,
            Boolean isActive
    ) implements HasId {
        static ServiceDto fromEntity(Service svc) {
            return new ServiceDto(
                    svc.getId(),
                    svc.getProvider() != null ? svc.getProvider().getId() : null,
                    svc.getOrganisation() != null ? svc.getOrganisation().getId() : null,
                    svc.getProvider() != null ? ProviderProfileDto.fromEntity(svc.getProvider()) : null,
                    svc.getOrganisation() != null ? OrganisationDto.fromEntity(svc.getOrganisation()) : null,
                    svc.getName(),
                    svc.getDescription(),
                    svc.getDurationMinutes(),
                    svc.getPrice(),
                    svc.getLocation(),
                    svc.getCurrency(),
                    svc.getIsActive()
            );
        }
    }

    public record ClientTherapistHandshakeDto(
            UUID id,
            UUID clientUuid,
            String clientName,
            UUID therapistUuid,
            String therapistName,
            String organisationName,
            // Schema retains legacy alias statuses (ACCEPTED/TERMINATED), though active consent checks require "ACTIVE".
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, allowableValues = {"PENDING", "REQUESTED", "ACTIVE", "ACCEPTED", "TERMINATED", "REVOKED"})
            String status,
            LocalDateTime grantedAt,
            LocalDateTime revokedAt,
            LocalDate validFrom,
            LocalDate validTo,
            LocalDate historyStartDate,
            LocalDate historyEndDate,
            String allowedBranches,
            String customRestrictions,
            String branchRestrictions
    ) implements HasId {
        static ClientTherapistHandshakeDto fromEntity(ClientTherapistHandshake hs) {
            return new ClientTherapistHandshakeDto(
                    hs.getId(),
                    hs.getClientUuid(),
                    hs.getClientName(),
                    hs.getTherapistUuid(),
                    hs.getTherapistName(),
                    hs.getOrganisationName(),
                    hs.getStatus(),
                    hs.getGrantedAt(),
                    hs.getRevokedAt(),
                    hs.getValidFrom(),
                    hs.getValidTo(),
                    hs.getHistoryStartDate(),
                    hs.getHistoryEndDate(),
                    hs.getAllowedBranches(),
                    hs.getCustomRestrictions(),
                    hs.getBranchRestrictions()
            );
        }
    }

    public record OnboardingRequestDto(
            UUID id,
            UUID userUuid,
            String displayName,
            String cvrNumber,
            String organisationName,
            String biography,
            String workingHoursJson,
            String iban,
            String currency
    ) implements HasId {}

    public record HandshakeRequestDto(
            UUID id,
            UUID clientUuid,
            String clientName,
            UUID therapistUuid,
            String therapistName,
            String organisationName,
            String status
    ) implements HasId {}

    // Legacy localized/alias fields (bioDa, nameDa, descriptionDa, priceDkk, userUuid) across onboarding and
    // service request DTOs are accepted as fallbacks for older clients; canonical fields always take precedence in ClinicCatalogService.
    public record TherapistOnboardingRequestDto(
            String userUuid,
            String displayName,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String cvrNumber,
            String organisationName,
            String address,
            String postalCode,
            String phoneNumber,
            String email,
            String videoMeetingUrl,
            String iban,
            String currency,
            String biography,
            String bioDa,
            String workingHoursJson
    ) {}

    public record ServiceUpsertRequestDto(
            String name,
            String nameDa,
            String description,
            String descriptionDa,
            Integer durationMinutes,
            Double price,
            Double priceDkk,
            String location,
            String currency,
            Boolean isActive,
            String therapistUuid,
            String userUuid,
            String providerProfileId,
            String organisationId
    ) {}

    public record DeleteServiceResponseDto(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID deletedId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int deletedCount
    ) {}

    public record HandshakeStatusUpdateRequestDto(
            // Schema retains legacy alias statuses (ACCEPTED/TERMINATED), though active consent checks require "ACTIVE".
            @Schema(allowableValues = {"PENDING", "REQUESTED", "ACTIVE", "ACCEPTED", "TERMINATED", "REVOKED"})
            String status,
            String validFrom,
            String validTo,
            String historyStartDate,
            String historyEndDate,
            String allowedBranches,
            String customRestrictions,
            String branchRestrictions
    ) {}

    public record MeUserContextDto(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID userUuid,
            String username,
            String fullName,
            String email,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> roles,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean isTherapist,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean isAdmin,
            ClientProfileDto clientProfile,
            ProviderProfileDto providerProfile,
            Boolean canCreateServices,
            List<String> missingProfileFields
    ) {}

    public record ClinicDirectoryDto(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<OrganisationDto> organisations,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ProviderProfileDto> providers,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ServiceDto> services
    ) {}

    public record ClientOverviewAppointmentDto(
            UUID id,
            UUID clientUuid,
            UUID therapistUuid,
            String therapistName,
            String organisationName,
            String cvrNumber,
            UUID serviceId,
            String serviceName,
            Double price,
            String currency,
            String location,
            String videoMeetingUrl,
            LocalDateTime startTime,
            LocalDateTime endTime,
            String title,
            String status,
            String gitCommitHash,
            UUID journalEntryId
    ) {}

    public record ClientOverviewHandshakeDto(
            UUID id,
            UUID clientUuid,
            UUID therapistUuid,
            String therapistName,
            String organisationName,
            String cvrNumber,
            @Schema(allowableValues = {"PENDING", "REQUESTED", "ACTIVE", "ACCEPTED", "TERMINATED", "REVOKED"})
            String status,
            LocalDateTime grantedAt,
            LocalDateTime revokedAt,
            LocalDate validFrom,
            LocalDate validTo,
            LocalDate historyStartDate,
            LocalDate historyEndDate,
            String allowedBranches,
            List<String> allowedBranchesList,
            String customRestrictions,
            List<String> customRestrictionsList,
            boolean isCurrentlyValid
    ) {}

    public record ClientOverviewDto(
            ClientProfileDto clientProfile,
            ProviderProfileDto providerProfile,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ClientOverviewAppointmentDto> appointments,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ClientOverviewHandshakeDto> handshakes,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<JournalEntryDto> journals,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PsychotraumatologyTestDto> pcl5Tests,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ProviderProfileDto> providers,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ServiceDto> services
    ) {}

    public record TherapistOverviewAppointmentDto(
            UUID id,
            UUID clientUuid,
            String clientName,
            String clientPhone,
            String clientEmail,
            String clientAddress,
            String clientPostalCode,
            UUID therapistUuid,
            UUID serviceId,
            String serviceName,
            String location,
            String videoMeetingUrl,
            Double price,
            String currency,
            LocalDateTime startTime,
            LocalDateTime endTime,
            String title,
            String status,
            String gitCommitHash,
            UUID journalEntryId
    ) {}

    public record TherapistOverviewClientDto(
            UUID uuid,
            String name,
            String dob,
            String phone,
            String email,
            String address,
            String postalCode,
            UUID handshakeId,
            String handshakeStatus,
            String allowedBranches,
            String customRestrictions,
            String branchRestrictions,
            Integer latestMood,
            Integer latestPcl5Score,
            String latestPcl5Severity,
            String nextAppointment
    ) {}

    public record TherapistOverviewDto(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID therapistUuid,
            ProviderProfileDto providerProfile,
            ClientProfileDto clientProfile,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean canCreateServices,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> missingProfileFields,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<TherapistOverviewAppointmentDto> appointments,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Map<String, Integer> dailyCounts,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<TherapistOverviewClientDto> clients,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<ServiceDto> services
    ) {}
}
