package com.platform.features.clinic;

import java.util.Optional;
import java.util.UUID;

public interface ServiceLookupPort {

    record ServiceSnapshot(
            UUID id,
            String name,
            Integer durationMinutes,
            String currency
    ) {}

    Optional<ServiceSnapshot> findServiceSnapshotById(UUID id);
}
