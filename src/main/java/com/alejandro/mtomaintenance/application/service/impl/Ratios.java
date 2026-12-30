package com.alejandro.mtomaintenance.application.service.impl;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Las proporciones de los informes: de 0 a 1, con cuatro decimales. */
final class Ratios {

    private static final int SCALE = 4;

    private Ratios() {
    }

    /** Nula sin total: nada de nada no es ni el 0 % ni el 100 %. */
    static BigDecimal of(long part, long total) {
        return total == 0 ? null : BigDecimal.valueOf(part).divide(BigDecimal.valueOf(total), SCALE, RoundingMode.HALF_UP);
    }
}
