package com.renaser.os.moderacion.domain.model;

/**
 * La lista cerrada de motivos de una denuncia (spec 061, FR-002). El nombre del valor es lo que viaja por la API y lo que guarda la base; la etiqueta es el
 * texto que la app muestra, en español de Perú y en tipo oración.
 */
public enum MotivoDeDenuncia {

    ACOSO("Acoso o insultos"),
    SEXUAL("Contenido sexual o desnudez"),
    VIOLENCIA("Violencia o amenazas"),
    SPAM("Spam o venta no permitida"),
    PRIVACIDAD("Comparte información privada"),
    MENOR_DE_EDAD("Sospecho que es menor de edad"),
    SEGURIDAD("Me preocupa su seguridad"),
    OTRO("Otro");

    private final String etiqueta;

    MotivoDeDenuncia(String etiqueta) {
        this.etiqueta = etiqueta;
    }

    public String etiqueta() {
        return etiqueta;
    }

    /** Un menor de edad o un riesgo para la seguridad: el plazo para atenderlo es el corto (12 h en vez de 24 h, FR-018). */
    public boolean esDePlazoCorto() {
        return this == MENOR_DE_EDAD || this == SEGURIDAD;
    }

    /** Sale primero en la bandeja: lo de plazo corto y el contenido sexual (FR-015). */
    public boolean esDeAltaPrioridad() {
        return esDePlazoCorto() || this == SEXUAL;
    }

    /** «Sospecho que es menor de edad» nunca se oculta sola: solo decide Administración (spec 061, casos límite). */
    public boolean impideOcultarSola() {
        return this == MENOR_DE_EDAD;
    }
}
