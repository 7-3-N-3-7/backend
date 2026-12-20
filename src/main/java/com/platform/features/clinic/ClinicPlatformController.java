package com.platform.features.clinic;

import com.platform.core.BaseWebCore.BaseController;
import com.platform.features.clinic.ClinicDtos.ClientOverviewDto;
import com.platform.features.clinic.ClinicDtos.ClientProfileDto;
import com.platform.features.clinic.ClinicDtos.ClientTherapistHandshakeDto;
import com.platform.features.clinic.ClinicDtos.ClinicDirectoryDto;
import com.platform.features.clinic.ClinicDtos.DeleteServiceResponseDto;
import com.platform.features.clinic.ClinicDtos.HandshakeStatusUpdateRequestDto;
import com.platform.features.clinic.ClinicDtos.MeUserContextDto;
import com.platform.features.clinic.ClinicDtos.OrganisationDto;
import com.platform.features.clinic.ClinicDtos.ProviderProfileDto;
import com.platform.features.clinic.ClinicDtos.ServiceDto;
import com.platform.features.clinic.ClinicDtos.ServiceUpsertRequestDto;
import com.platform.features.clinic.ClinicDtos.TherapistOnboardingRequestDto;
import com.platform.features.clinic.ClinicDtos.TherapistOverviewDto;
import com.platform.features.clinic.ClinicEntities.ClientProfile;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

// Package-private REST controller extending BaseController at /api/v1; remaps CRUD routes to
// /clinic/clients and overrides list endpoints to enforce GDPR role/handshake visibility filtering.
@RestController
@RequestMapping("/api/v1")
@CrossOrigin(origins = "*")
class ClinicPlatformController extends BaseController<ClientProfile, ClientProfileDto> {

    private final ClinicPlatformService clinicPlatformService;

    ClinicPlatformController(ClinicPlatformService clinicPlatformService) {
        super(clinicPlatformService);
        this.clinicPlatformService = clinicPlatformService;
    }

    @Override
    @GetMapping("/clinic/clients")
    public ResponseEntity<List<ClientProfileDto>> getAll() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return ResponseEntity.ok(clinicPlatformService.findVisibleClients(auth));
    }

    @Override
    @GetMapping("/clinic/clients/paged")
    public ResponseEntity<Page<ClientProfileDto>> getAllPaged(Pageable pageable) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return ResponseEntity.ok(clinicPlatformService.findVisibleClientsPaged(pageable, auth));
    }

    @Override
    @GetMapping("/clinic/clients/{id}")
    public ResponseEntity<ClientProfileDto> getById(@PathVariable UUID id) {
        return super.getById(id);
    }

    @Override
    @PostMapping("/clinic/clients")
    public ResponseEntity<ClientProfileDto> create(@Valid @RequestBody ClientProfileDto dto) {
        return super.create(dto);
    }

    @Override
    @PutMapping("/clinic/clients/{id}")
    public ResponseEntity<ClientProfileDto> update(@PathVariable UUID id, @Valid @RequestBody ClientProfileDto dto) {
        return super.update(id, dto);
    }

    @Override
    @DeleteMapping("/clinic/clients/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        return super.delete(id);
    }

    @GetMapping("/clinic/me")
    public ResponseEntity<MeUserContextDto> getCurrentUserContext(Authentication auth) {
        return ResponseEntity.ok(clinicPlatformService.getCurrentUserContext(auth));
    }

    @GetMapping("/clinic/directory")
    public ResponseEntity<ClinicDirectoryDto> getMarketplaceDirectory() {
        return ResponseEntity.ok(clinicPlatformService.getMarketplaceDirectory());
    }

    @GetMapping("/clinic/client/{clientUuid}/overview")
    public ResponseEntity<ClientOverviewDto> getClientOverview(@PathVariable UUID clientUuid) {
        return ResponseEntity.ok(clinicPlatformService.getClientOverview(clientUuid));
    }

    @GetMapping("/clinic/therapist/{therapistUuid}/overview")
    public ResponseEntity<TherapistOverviewDto> getTherapistOverview(@PathVariable UUID therapistUuid) {
        return ResponseEntity.ok(clinicPlatformService.getTherapistOverview(therapistUuid));
    }

    // Public endpoint permitted in SecurityConfig for initial post-registration profile creation;
    // authenticated profile edits reuse the same idempotent upsert via PUT /clinic/client-profile.
    @PostMapping("/public/client-profile")
    public ResponseEntity<ClientProfileDto> savePublicClientProfile(@RequestBody ClientProfileDto profile) {
        return clinicPlatformService.savePublicClientProfile(profile);
    }

    @PutMapping("/clinic/client-profile")
    public ResponseEntity<ClientProfileDto> updateClientProfile(@RequestBody ClientProfileDto profile) {
        return savePublicClientProfile(profile);
    }

    @GetMapping("/clinic/client-profile/{userUuid}")
    public ResponseEntity<ClientProfileDto> getClientProfile(@PathVariable UUID userUuid) {
        return clinicPlatformService.getClientProfileByUserId(userUuid)
                .map(clinicPlatformService::toDto)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/clinic/organisations")
    public ResponseEntity<List<OrganisationDto>> getOrganisations() {
        return ResponseEntity.ok(clinicPlatformService.getOrganisations().stream()
                .map(OrganisationDto::fromEntity)
                .toList());
    }

    // Programmatic/test convenience overload without Authentication (not mapped as an HTTP endpoint).
    public ResponseEntity<ProviderProfileDto> onboardTherapist(TherapistOnboardingRequestDto payload) {
        return onboardTherapist(payload, null);
    }

    @PostMapping("/clinic/therapist-onboarding")
    public ResponseEntity<ProviderProfileDto> onboardTherapist(
            @RequestBody TherapistOnboardingRequestDto payload,
            Authentication auth
    ) {
        return ResponseEntity.ok(ProviderProfileDto.fromEntity(clinicPlatformService.onboardTherapist(payload, auth)));
    }

    // Programmatic/test convenience overload without Authentication (not mapped as an HTTP endpoint).
    public ResponseEntity<List<ServiceDto>> getAllServices() {
        return ResponseEntity.ok(clinicPlatformService.getAllServices().stream()
                .map(ServiceDto::fromEntity)
                .toList());
    }

    @GetMapping("/clinic/services")
    public ResponseEntity<List<ServiceDto>> getServices(
            @RequestParam(required = false) UUID therapistUuid,
            @RequestParam(required = false, defaultValue = "false") boolean activeOnly
    ) {
        return ResponseEntity.ok(clinicPlatformService.getServices(therapistUuid, activeOnly).stream()
                .map(ServiceDto::fromEntity)
                .toList());
    }

    @PostMapping("/clinic/services")
    public ResponseEntity<ServiceDto> createService(
            @RequestBody ServiceUpsertRequestDto payload,
            Authentication auth
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ServiceDto.fromEntity(clinicPlatformService.createService(payload, auth)));
    }

    // Programmatic/test convenience overload without Authentication (not mapped as an HTTP endpoint).
    public ResponseEntity<ServiceDto> createService(ServiceUpsertRequestDto payload) {
        return createService(payload, null);
    }

    @PutMapping("/clinic/services/{id}")
    public ResponseEntity<ServiceDto> updateService(
            @PathVariable UUID id,
            @RequestBody ServiceUpsertRequestDto payload,
            Authentication auth
    ) {
        return ResponseEntity.ok(ServiceDto.fromEntity(clinicPlatformService.updateService(id, payload, auth)));
    }

    // Programmatic/test convenience overload without Authentication (not mapped as an HTTP endpoint).
    public ResponseEntity<ServiceDto> updateService(UUID id, ServiceUpsertRequestDto payload) {
        return updateService(id, payload, null);
    }

    @DeleteMapping("/clinic/services/{id}")
    public ResponseEntity<DeleteServiceResponseDto> deleteService(@PathVariable UUID id) {
        return ResponseEntity.ok(clinicPlatformService.deleteService(id));
    }

    @PatchMapping("/clinic/services/{id}/toggle")
    public ResponseEntity<ServiceDto> toggleServiceActive(@PathVariable UUID id) {
        return ResponseEntity.ok(ServiceDto.fromEntity(clinicPlatformService.toggleServiceActive(id)));
    }

    @GetMapping("/clinic/handshakes/client/{clientUuid}")
    public ResponseEntity<List<ClientTherapistHandshakeDto>> getClientHandshakes(@PathVariable UUID clientUuid) {
        return ResponseEntity.ok(clinicPlatformService.getClientHandshakes(clientUuid).stream()
                .map(ClientTherapistHandshakeDto::fromEntity)
                .toList());
    }

    @GetMapping("/clinic/handshakes/therapist/{therapistUuid}")
    public ResponseEntity<List<ClientTherapistHandshakeDto>> getTherapistHandshakes(@PathVariable UUID therapistUuid) {
        return ResponseEntity.ok(clinicPlatformService.getTherapistHandshakes(therapistUuid).stream()
                .map(ClientTherapistHandshakeDto::fromEntity)
                .toList());
    }

    @PostMapping("/clinic/handshakes")
    public ResponseEntity<ClientTherapistHandshakeDto> createOrUpdateHandshake(@RequestBody ClientTherapistHandshakeDto req) {
        return clinicPlatformService.createOrUpdateHandshake(req);
    }

    // Supports both legacy /status PATCH and canonical PUT/PATCH /{id} routes for client compatibility.
    @PatchMapping({"/clinic/handshakes/{id}/status", "/clinic/handshakes/{id}"})
    @PutMapping("/clinic/handshakes/{id}")
    public ResponseEntity<ClientTherapistHandshakeDto> updateHandshakeStatus(
            @PathVariable UUID id,
            @RequestBody HandshakeStatusUpdateRequestDto body
    ) {
        return ResponseEntity.ok(ClientTherapistHandshakeDto.fromEntity(
                clinicPlatformService.updateHandshakeStatus(id, body)
        ));
    }
}
