package com.alejandro.mtomaintenance.application.service.impl;

import com.alejandro.mtomaintenance.application.dto.messaging.MasterDataChangedMessage;
import com.alejandro.mtomaintenance.application.dto.messaging.MasterDataEntityNames;
import com.alejandro.mtomaintenance.application.dto.messaging.MasterDataEventContext;
import com.alejandro.mtomaintenance.application.service.MasterDataEntityHandler;
import com.alejandro.mtomaintenance.infrastructure.persistence.repository.InfrastructureNameRepository.Kind;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** De una estacion solo se guarda su nombre (V31), que es lo que se imprime. Un borrado no lo quita. */
@Service
@RequiredArgsConstructor
class StationMasterDataHandler implements MasterDataEntityHandler {

    private final InfrastructureNameSynchronizer names;

    @Override
    public String entityName() {
        return MasterDataEntityNames.STATION;
    }

    @Override
    public void onCreated(MasterDataChangedMessage message, MasterDataEventContext context) {
        names.synchronize(Kind.STATION, message, context);
    }

    @Override
    public void onUpdated(MasterDataChangedMessage message, MasterDataEventContext context) {
        names.synchronize(Kind.STATION, message, context);
    }
}
