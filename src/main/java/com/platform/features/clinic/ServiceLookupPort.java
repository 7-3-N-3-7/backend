package com.platform.features.clinic;

import java.util.Optional;
import java.util.UUID;

/**
 * Cross-slice lookup port exposing immutable service metadata (duration, currency) to other slices
 * such as AppointmentFeature without exposing ClinicEntities.Service.
 */
public interface ServiceLookupPort {

    record ServiceSnapshot(
            UUID id,
            String name,
            Integer durationMinutes,
            String currency
    ) {}

    Optional<ServiceSnapshot> findServiceSnapshotById(UUID id);
}
