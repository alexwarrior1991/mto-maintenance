package com.alejandro.mtomaintenance.domain.model;



/** Cuanto lleva abierto un defecto, en los cuatro tramos del panel. */
public enum DefectAge {

    UNDER_ONE_WEEK,
    UNDER_ONE_MONTH,
    UNDER_THREE_MONTHS,
    OVER_THREE_MONTHS;

    private static final int WEEK = 7;
    private static final int MONTH = 30;
    private static final int THREE_MONTHS = 90;

    /** @param days dias enteros desde que se detecto; menos de 7 es la primera semana */
    public static DefectAge of(long days) {
        if (days < WEEK) {
            return UNDER_ONE_WEEK;
        }
        if (days <= MONTH) {
            return UNDER_ONE_MONTH;
        }
        return days <= THREE_MONTHS ? UNDER_THREE_MONTHS : OVER_THREE_MONTHS;
    }
}
