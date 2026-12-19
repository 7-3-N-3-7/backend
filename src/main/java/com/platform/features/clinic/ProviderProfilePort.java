package com.platform.features.clinic;

import java.util.Optional;
import java.util.UUID;

public interface ProviderProfilePort {

    record ProviderProfileSnapshot(
            UUID id,
            UUID userUuid,
            String displayName,
            String workingHoursJson
    ) {}

    Optional<ProviderProfileSnapshot> findProviderProfile(UUID userUuid);
}
