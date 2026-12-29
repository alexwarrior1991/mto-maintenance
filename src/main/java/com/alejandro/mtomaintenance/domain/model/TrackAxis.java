package com.alejandro.mtomaintenance.domain.model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Una via vista como la fila de sus postes en su orden fisico: el poste {@code i} esta en la posicion
 * {@code i}, y lo demas (un seccionador sin poste, un aislador, un defecto) cae entre dos segun su kp.
 *
 * <p>Las reglas y las medidas son las del esquema de via ({@code TrackSchematicService.TrackLine} de
 * mto-configuration y {@code schematicLayout.js} de las aplicaciones), para que el mapa de mantenimiento y
 * el esquema pongan cada cosa en el mismo sitio: hay vias con la kilometracion reiniciada (la TRACK 1 del
 * EP11 salta del 17+967 al -0+077.96), y el salto, que contiene casi todo, no es un vano.</p>
 */
public final class TrackAxis {

    /** Mas alla, en m, dos postes seguidos no son un vano sino un cambio de kilometracion. */
    static final BigDecimal JUMP = BigDecimal.valueOf(1000);

    /** Lo que no cae en un vano es de la via si esta como mucho a esto, en m, de su primer o su ultimo poste. */
    static final BigDecimal NEAR_END = BigDecimal.valueOf(500);

    /** Lo que sobresale del primer y del ultimo poste lo de antes y lo de despues: medio vano. */
    private static final BigDecimal OVERHANG = new BigDecimal("0.5");

    private static final int SCALE = 3;

    /** En el orden fisico; un poste sin kp ocupa su sitio y no delimita ningun vano. */
    private final List<BigDecimal> kps;

    public TrackAxis(List<BigDecimal> kps) {
        this.kps = Collections.unmodifiableList(new ArrayList<>(kps));
    }

    /**
     * La posicion de un kp: la del vano mas corto que lo contiene, o medio vano fuera del extremo que tenga
     * cerca. Nula sin kp, sin postes con kp o si no es de esta via.
     */
    public BigDecimal position(BigDecimal kp) {
        if (kp == null) {
            return null;
        }
        int best = -1;
        BigDecimal bestLength = null;
        int first = -1;
        int last = -1;
        for (int index = 0; index < kps.size(); index++) {
            BigDecimal from = kps.get(index);
            if (from == null) {
                continue;
            }
            first = first < 0 ? index : first;
            last = index;
            BigDecimal length = spanAfter(index);
            if (length == null) {
                continue;
            }
            BigDecimal to = kps.get(index + 1);
            if (kp.compareTo(from.min(to)) >= 0 && kp.compareTo(from.max(to)) <= 0
                    && (bestLength == null || length.compareTo(bestLength) < 0)) {
                best = index;
                bestLength = length;
            }
        }
        if (best >= 0) {
            BigDecimal from = kps.get(best);
            BigDecimal to = kps.get(best + 1);
            BigDecimal fraction = from.compareTo(to) == 0 ? OVERHANG
                    : kp.subtract(from).divide(to.subtract(from), 6, RoundingMode.HALF_UP);
            return scaled(BigDecimal.valueOf(best).add(fraction));
        }
        if (first < 0) {
            return null;
        }
        BigDecimal toFirst = kp.subtract(kps.get(first)).abs();
        BigDecimal toLast = kp.subtract(kps.get(last)).abs();
        if (toFirst.compareTo(toLast) <= 0 && toFirst.compareTo(NEAR_END) <= 0) {
            return scaled(BigDecimal.valueOf(first).subtract(OVERHANG));
        }
        return toLast.compareTo(NEAR_END) <= 0 ? scaled(BigDecimal.valueOf(last).add(OVERHANG)) : null;
    }

    /** Los metros de un poste al siguiente; nulo en el ultimo, sin kp o en un salto de la kilometracion. */
    public BigDecimal spanAfter(int index) {
        if (index + 1 >= kps.size() || kps.get(index) == null || kps.get(index + 1) == null) {
            return null;
        }
        BigDecimal length = kps.get(index + 1).subtract(kps.get(index)).abs();
        return length.compareTo(JUMP) <= 0 ? length : null;
    }

    private static BigDecimal scaled(BigDecimal position) {
        return position.setScale(SCALE, RoundingMode.HALF_UP);
    }
}
