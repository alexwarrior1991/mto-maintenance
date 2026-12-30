package com.alejandro.mtomaintenance.application.dto.export;

/**
 * Lo que significa un color en un informe. Son los del panel y el mapa de las aplicaciones
 * ({@code maintenanceColors.js} de mto-frontend y mto-backoffice), para que un informe impreso y la pantalla se lean
 * igual: un cambio aqui se lleva alli.
 */
public enum ReportTone {

    CHECKED(0x17804A),
    IN_PROGRESS(0x80CF9E),
    PENDING(0xC3CFC7),

    LOW(0x3B82C4),
    MEDIUM(0xE8A400),
    HIGH(0xE2510F),
    CRITICAL(0x93164A),

    DETECTED(0x9AAAA1),
    RESOLVED(0x17804A),

    AGE_FIRST(0xF6C3A6),
    AGE_SECOND(0xF09A6C),
    AGE_THIRD(0xE2510F),
    AGE_FOURTH(0xA83605);

    private final int rgb;

    ReportTone(int rgb) {
        this.rgb = rgb;
    }

    public int rgb() {
        return rgb;
    }
}
