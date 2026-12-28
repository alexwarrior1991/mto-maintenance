package com.alejandro.mtomaintenance.application.dto.stock;

import java.util.Objects;
import java.util.UUID;

/**
 * De donde viene una reserva o una salida de mto-stock: el {@code origin} de sus peticiones. Almacen
 * lo enseña con el enlace a la ficha, y por eso lleva el id ademas del codigo. Van los tres o no va:
 * con uno ausente, stock responde 400.
 *
 * <p>Ejemplo, el de la orden MO-000001, tal como viaja en {@code POST /reservations} y en
 * {@code POST /movements/outputs}:</p>
 * <pre>{@code
 * "origin": {"type": "MAINTENANCE_ORDER", "id": "0b7c…", "code": "MO-000001"}
 * }</pre>
 */
public record StockOrigin(String type, UUID id, String code) {

    /** El unico tipo que manda este servicio; el otro que conoce stock es el parte de produccion. */
    public static final String MAINTENANCE_ORDER = "MAINTENANCE_ORDER";

    public StockOrigin {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(code, "code");
    }

    public static StockOrigin maintenanceOrder(UUID orderId, String orderCode) {
        return new StockOrigin(MAINTENANCE_ORDER, orderId, orderCode);
    }
}
