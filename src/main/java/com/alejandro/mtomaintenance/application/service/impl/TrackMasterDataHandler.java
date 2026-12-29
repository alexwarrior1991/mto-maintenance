package com.alejandro.mtomaintenance.application.service.impl;

import com.alejandro.mtomaintenance.application.dto.messaging.MasterDataChangedMessage;
import com.alejandro.mtomaintenance.application.dto.messaging.MasterDataEntityNames;
import com.alejandro.mtomaintenance.application.dto.messaging.MasterDataEventContext;
import com.alejandro.mtomaintenance.application.exception.ValidationException;
import com.alejandro.mtomaintenance.application.service.MasterDataEntityHandler;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.CatenaryAssetRepository;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.InfrastructureNameRepository.Kind;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Via: su borrado deja sin sentido todo lo que hay sobre ella (perfiles y tramos incluidos). De las
 * altas y los cambios solo se guarda su nombre (V31), en su propia tabla: los activos no se tocan, porque
 * eso obligaria a una segunda marca de agua de otro agregado sobre la misma fila.
 */
@Service
@RequiredArgsConstructor
class TrackMasterDataHandler implements MasterDataEntityHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(TrackMasterDataHandler.class);

    private final CatenaryAssetRepository repository;
    private final InfrastructureNameSynchronizer names;

    @Override
    public String entityName() {
        return MasterDataEntityNames.TRACK;
    }

    @Override
    public void onCreated(MasterDataChangedMessage message, MasterDataEventContext context) {
        names.synchronize(Kind.TRACK, message, context);
    }

    @Override
    public void onUpdated(MasterDataChangedMessage message, MasterDataEventContext context) {
        names.synchronize(Kind.TRACK, message, context);
    }

    @Override
    public void onDeleted(MasterDataChangedMessage message, MasterDataEventContext context) {
        String entityId = MasterDataPayload.sourceEntityId(message.data(), entityName());
        long trackId;
        try {
            trackId = Long.parseLong(entityId);
        } catch (NumberFormatException exception) {
            throw new ValidationException("Track entityId '" + entityId + "' is not numeric");
        }
        int disabled = repository.deactivateByTrack(trackId, context.sequenceNumber());
        LOGGER.info("Track deleted: trackId={}, assets disabled={}, sequenceNumber={}", trackId, disabled, context.sequenceNumber());
    }
}
