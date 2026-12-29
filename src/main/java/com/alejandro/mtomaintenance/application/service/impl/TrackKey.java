package com.alejandro.mtomaintenance.application.service.impl;

import com.alejandro.mtomaintenance.application.service.impl.MaintenanceOverview.Names;
import com.alejandro.mtomaintenance.domain.model.NaturalOrder;

import java.util.Comparator;

/** Una via de un paquete o, sin via, el paquete entero: por lo que se agrupa el panel y se ordena el mapa. */
record TrackKey(Long executionPackageId, Long trackId) {

    private static final Comparator<Long> BY_ID = Comparator.nullsLast(Comparator.naturalOrder());

    /** Por el nombre de su paquete y el suyo, como lo leeria una persona; sin nombre, por su id y al final. */
    static Comparator<TrackKey> byName(Names names) {
        return Comparator.comparing((TrackKey key) -> names.ofPackage(key.executionPackageId()), NaturalOrder.INSTANCE)
                .thenComparing(TrackKey::executionPackageId, BY_ID)
                .thenComparing(key -> names.ofTrack(key.trackId()), NaturalOrder.INSTANCE)
                .thenComparing(TrackKey::trackId, BY_ID);
    }
}
