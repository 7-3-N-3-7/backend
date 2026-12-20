package com.platform.features.clinic;

import java.util.Optional;
import java.util.UUID;

/**
 * Cross-slice read port providing minimal immutable therapist projections (e.g., workingHoursJson
 * for Timefold scheduling) while keeping ProviderProfile and its repository package-private.
 */
public interface ProviderProfilePort {

    record ProviderProfileSnapshot(
            UUID id,
            UUID userUuid,
            String displayName,
            String workingHoursJson
    ) {}

    Optional<ProviderProfileSnapshot> findProviderProfile(UUID userUuid);
}
