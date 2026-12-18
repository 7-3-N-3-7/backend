package com.platform.features.clinic;

import com.platform.features.clinic.ClinicEntities.ProviderProfile;

import java.util.Optional;
import java.util.UUID;

public interface ProviderProfilePort {
    Optional<ProviderProfile> findByUserUuid(UUID userUuid);
}
