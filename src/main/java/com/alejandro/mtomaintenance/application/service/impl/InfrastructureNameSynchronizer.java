package com.alejandro.mtomaintenance.application.service.impl;

import com.alejandro.mtomaintenance.application.dto.messaging.MasterDataChangedMessage;
import com.alejandro.mtomaintenance.application.dto.messaging.MasterDataEventContext;
import com.alejandro.mtomaintenance.application.exception.ValidationException;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.InfrastructureNameRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.InfrastructureNameRepository.Kind;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Guarda el nombre que trae el evento de un paquete, una via o una estacion (V31). Lo comparten sus tres manejadores. */
@Component
@RequiredArgsConstructor
class InfrastructureNameSynchronizer {

    private static final Logger LOGGER = LoggerFactory.getLogger(InfrastructureNameSynchronizer.class);
    private static final int MAX_NAME_LENGTH = 255;

    private final InfrastructureNameRepository repository;

    void synchronize(Kind kind, MasterDataChangedMessage message, MasterDataEventContext context) {
        String entityId = MasterDataPayload.sourceEntityId(message.data(), message.data().entityName());
        long sourceId;
        try {
            sourceId = Long.parseLong(entityId);
        } catch (NumberFormatException exception) {
            throw new ValidationException(kind + " entityId '" + entityId + "' is not numeric");
        }
        MasterDataPayload payload = MasterDataPayload.of(message.data());
        String name = truncate(payload.string("name"));
        if (name == null) {
            // Sin nombre no hay nada que guardar, y lo que ya hubiera sigue valiendo mas que un hueco.
            LOGGER.info("{} {} came without a name, nothing to keep", kind, sourceId);
            return;
        }
        Long executionPackageId = kind == Kind.EXECUTION_PACKAGE ? null : payload.nested("executionPackage").longValue("id");
        int applied = repository.upsert(kind, sourceId, name, kind == Kind.STATION ? truncate(payload.string("fullName")) : null,
                executionPackageId, context.sequenceNumber());
        LOGGER.info(applied == 0 ? "Name of {} {} discarded, a newer one was already applied: sequenceNumber={}"
                : "Name of {} {} kept: sequenceNumber={}", kind, sourceId, context.sequenceNumber());
    }

    private static String truncate(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        return text.length() <= MAX_NAME_LENGTH ? text : text.substring(0, MAX_NAME_LENGTH);
    }
}
