package com.platform.features.clinic;

import com.platform.core.BaseDomainCore.BaseRepository;
import com.platform.features.clinic.ClinicEntities.ClientProfile;
import com.platform.features.clinic.ClinicEntities.ClientTherapistHandshake;
import com.platform.features.clinic.ClinicEntities.Organisation;
import com.platform.features.clinic.ClinicEntities.ProviderProfile;
import com.platform.features.clinic.ClinicEntities.Service;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
interface ClientProfileRepository extends BaseRepository<ClientProfile> {
    Optional<ClientProfile> findByUserId(UUID userId);
}

@Repository
interface OrganisationRepository extends BaseRepository<Organisation> {
    Optional<Organisation> findByCvrNumber(String cvrNumber);
}

@Repository
interface ProviderProfileRepository extends BaseRepository<ProviderProfile>, ProviderProfilePort {
    @Override
    Optional<ProviderProfile> findByUserUuid(UUID userUuid);
}

@Repository
interface ServiceRepository extends BaseRepository<Service>, ServiceLookupPort {
    List<Service> findByProviderId(UUID providerId);
    List<Service> findByOrganisationId(UUID organisationId);

    @Override
    default Optional<Service> findServiceById(UUID id) {
        return findById(id);
    }
}

@Repository
interface HandshakeRepository extends BaseRepository<ClientTherapistHandshake>, HandshakePort {
    List<ClientTherapistHandshake> findByClientUuid(UUID clientUuid);
    List<ClientTherapistHandshake> findByTherapistUuid(UUID therapistUuid);

    @Override
    Optional<ClientTherapistHandshake> findByClientUuidAndTherapistUuid(UUID clientUuid, UUID therapistUuid);
}
