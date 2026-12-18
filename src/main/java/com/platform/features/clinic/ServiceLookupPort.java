package com.platform.features.clinic;

import com.platform.features.clinic.ClinicEntities.Service;

import java.util.Optional;
import java.util.UUID;

public interface ServiceLookupPort {
    Optional<Service> findServiceById(UUID id);
}
