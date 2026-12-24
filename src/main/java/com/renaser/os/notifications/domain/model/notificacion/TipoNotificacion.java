package com.renaser.os.notifications.domain.model.notificacion;

/**
 * Espejo 1:1 del tipo Postgres {@code tipo_notificacion} (V1__baseline_renaser.sql:84).
 * Igual que en {@code support}/{@code phasecontracts}, el dominio de este modulo esta en
 * espanol (patron de los modulos nuevos, `users` es la excepcion historica en ingles,
 * ver docs/MODULO_SUPPORT.md §1.1).
 */
public enum TipoNotificacion {
    RECORDATORIO_HABITO,
    RECORDATORIO_ROCA,
    RECORDATORIO_RADAR,
    MENSAJE_MENTOR,
    ANUNCIO_SISTEMA,
    RESUMEN_SEMANAL,
    LOGRO_DESBLOQUEADO,
    HITO_PROGRAMA,
    MENSAJE_CHAT,
    TICKET_RESPONDIDO,
    TICKET_ABIERTO,
    SANTUARIO_ROTO,
    HABITO_PERSONAL_MODIFICADO,
    /** V46: el mentor debería mirar a un aprendiz suyo (ausencia o evidencia vencida). */
    ACOMPANAMIENTO_ALUMNO,

    /** A un grupo programado se le acaba el periodo y el administrador tiene que reprogramarlo. */
    GRUPO_POR_VENCER,

    /**
     * V59: un aprendiz repitio, en pocos dias, expresiones de malestar al escribirle al asistente.
     * <b>No es un diagnostico</b> — es un patron de texto que se repitio y conviene mirar. Le llega
     * a ADMIN y ALCHEMIST, y nunca lleva una sola palabra de lo que la persona escribio.
     */
    PATRON_DE_MALESTAR_REPETIDO,

    /**
     * V70 (D-183): un recordatorio de la cola {@code recordatorios_evento} de `calendar` — "tu evento
     * empieza en 10 min", la alarma de 04:50 de la Semana de Manifestacion, o el anuncio de un evento
     * nuevo. Tipo propio y no {@code ANUNCIO_SISTEMA} para que se pueda silenciar por separado.
     */
    RECORDATORIO_EVENTO,

    /**
     * V87 (D-240): falta armar algo para que la gente tenga grupo — no hay ningún grupo en curso al
     * que trasladar a quien terminó la bienvenida (al administrador y al líder), o un grupo en curso
     * no tiene mentor (al líder).
     */
    ARMADO_DE_GRUPOS,

    /**
     * V102 (D-267, spec 002): Soporte TI cambió el interruptor de una funcionalidad. Le llega a Soporte TI siempre, y al
     * Admin y al Alquimista si es crítica o quedó apagada para todos. No se pospone con las notificaciones apagadas
     * ({@link #seEntregaConLasNotificacionesApagadas()}).
     */
    OPERACION_PLATAFORMA,

    /**
     * V109 (D-274, spec 005): el líder de mentores revisó a personas de tu grupo. Le llega al mentor (o a la guía) una vez
     * al día, a las 20:00 de su zona. Tipo propio y no {@code RESUMEN_SEMANAL} para que se pueda silenciar por separado.
     */
    REVISION_DEL_LIDER,

    /**
     * V154 (D-306, spec 031): tu análisis 80/20 de la semana o del mes está listo. Tipo propio y no {@code RESUMEN_SEMANAL} (el del
     * semáforo) para que se pueda silenciar por separado desde Yo → Notificaciones. El texto es fijo: nunca lleva el análisis.
     */
    ANALISIS_80_20,

    /**
     * V166 (D-322, spec 041): los recordatorios de eventos por WhatsApp. <b>Solo es una preferencia</b>: nunca se emite una notificacion de este tipo (el aviso de la app y el
     * mensaje del chat son {@link #RECORDATORIO_EVENTO}). Sirve para que la persona se de de baja del WhatsApp sin perder el aviso del telefono: el boton «No recibir más», un
     * «BAJA» que responde a un mensaje nuestro y el interruptor de Yo → Notificaciones apagan ESTA preferencia. Sin fila esta encendida, como todas.
     */
    RECORDATORIO_EVENTO_WHATSAPP,

    /**
     * V200 (spec 057, FR-030): un aprendiz del grupo del mentor cayó a rojo hoy, según el semáforo del día. Le llega al mentor a las 19:00 de su
     * zona, una vez por aprendiz y semana, con los botones «Escribirle» y «Ver ficha». Tipo propio y no {@code ACOMPANAMIENTO_ALUMNO} para que se
     * pueda apagar por separado («Aprendices en rojo» en Yo → Notificaciones).
     */
    ROJO_DEL_DIA,

    /**
     * V206 (spec 065, D-378): quien terminó su programa quiere seguir recibiendo los avisos automáticos de sus hábitos.
     * <b>Solo es una preferencia</b>: nunca se emite una notificación de este tipo. Es la única que sin fila está APAGADA.
     */
    HABITOS_TRAS_TERMINAR;

    /** Lo que vale la preferencia de quien no la tocó. */
    public boolean habilitadaPorDefecto() {
        return this != HABITOS_TRAS_TERMINAR;
    }

    /**
     * Si este aviso sale aunque Soporte TI haya apagado la funcionalidad {@code notificaciones} (spec 002). Solo el de
     * operación de la plataforma: es el que le cuenta a Soporte TI, al Admin y al Alquimista qué se apagó —incluido el
     * apagado de las propias notificaciones—; posponerlo sería no enterarse.
     */
    public boolean seEntregaConLasNotificacionesApagadas() {
        return this == OPERACION_PLATAFORMA;
    }

    /**
     * Si el aviso se ve en la campana de la app (D-221). Los mensajes de chat no: el chat tiene sus
     * propios no leídos, como WhatsApp, y la comunidad llenaría la campana con cada mensaje. Su fila se
     * guarda igual (deduplica el push ante un reintento) y se purga antes
     * ({@code Notificacion.RETENCION_MENSAJES_CHAT_DIAS}).
     */
    public boolean seVeEnLaCampana() {
        return this != MENSAJE_CHAT;
    }
}
