package com.platform.features.clinic;

import com.platform.core.BaseDomainCore.BaseRepository;
import com.platform.features.clinic.ClinicEntities.ClientProfile;
import com.platform.features.clinic.ClinicEntities.ClientTherapistHandshake;
import com.platform.features.clinic.ClinicEntities.Organisation;
import com.platform.features.clinic.ClinicEntities.ProviderProfile;
import com.platform.features.clinic.ClinicEntities.Service;
import org.springframework.stereotype.Repository;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

// Package-private JPA repositories (Information Hiding). Cross-slice consumers inject the public
// *Port interfaces implemented via default methods below, receiving immutable Snapshots only.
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
    Optional<ProviderProfile> findByUserUuid(UUID userUuid);

    @Override
    default Optional<ProviderProfileSnapshot> findProviderProfile(UUID userUuid) {
        return findByUserUuid(userUuid).map(p -> new ProviderProfileSnapshot(
                p.getId(),
                p.getUserUuid(),
                p.getDisplayName(),
                p.getWorkingHoursJson()
        ));
    }
}

@Repository
interface ServiceRepository extends BaseRepository<Service>, ServiceLookupPort {
    List<Service> findByProviderId(UUID providerId);
    List<Service> findByOrganisationId(UUID organisationId);

    @Override
    default Optional<ServiceSnapshot> findServiceSnapshotById(UUID id) {
        return findById(id).map(s -> new ServiceSnapshot(
                s.getId(),
                s.getName(),
                s.getDurationMinutes(),
                s.getCurrency()
        ));
    }
}

@Repository
interface HandshakeRepository extends BaseRepository<ClientTherapistHandshake>, HandshakePort {
    List<ClientTherapistHandshake> findByClientUuid(UUID clientUuid);
    List<ClientTherapistHandshake> findByTherapistUuid(UUID therapistUuid);
    Optional<ClientTherapistHandshake> findByClientUuidAndTherapistUuid(UUID clientUuid, UUID therapistUuid);

    @Override
    default Optional<HandshakeSnapshot> findHandshake(UUID clientUuid, UUID therapistUuid) {
        return findByClientUuidAndTherapistUuid(clientUuid, therapistUuid).map(HandshakeRepository::toSnapshot);
    }

    static HandshakeSnapshot toSnapshot(ClientTherapistHandshake hs) {
        Map<String, List<String>> rawMap = hs.getBranchRestrictionsMap();
        Map<String, List<String>> immutableBranchMap = new LinkedHashMap<>();
        // Deep-copy inner restriction lists because Map.copyOf() in HandshakeSnapshot only guards the outer map.
        rawMap.forEach((k, v) -> immutableBranchMap.put(k, List.copyOf(v)));
        return new HandshakeSnapshot(
                hs.getId(),
                hs.getClientUuid(),
                hs.getTherapistUuid(),
                hs.getStatus(),
                hs.isCurrentlyValid(),
                hs.getHistoryStartDate(),
                hs.getHistoryEndDate(),
                hs.getAllowedBranchesList(),
                hs.getCustomRestrictionsList(),
                immutableBranchMap
        );
    }
}
