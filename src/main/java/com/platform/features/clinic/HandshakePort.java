package com.platform.features.clinic;

import com.platform.features.clinic.ClinicEntities.ClientTherapistHandshake;

import java.util.Optional;
import java.util.UUID;

public interface HandshakePort {
    Optional<ClientTherapistHandshake> findByClientUuidAndTherapistUuid(UUID clientUuid, UUID therapistUuid);
}
