package com.renaser.os.notifications.infrastructure.adapter.out.persistence.notificacion;

/** Espejo de {@code com.renaser.os.notifications.domain.model.notificacion.TipoNotificacion} —
 * tipo propio para que la entidad JPA nunca importe un tipo de dominio (CLAUDE.MD §5.4.5). */
public enum TipoNotificacionJpa {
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
    /** V46. Espejo del valor homonimo del enum de Postgres. */
    ACOMPANAMIENTO_ALUMNO,
    GRUPO_POR_VENCER,
    /** V53. Espejo del valor homonimo del enum de Postgres. */
    PATRON_DE_MALESTAR_REPETIDO,
    /** V70. Espejo del valor homonimo del enum de Postgres. */
    RECORDATORIO_EVENTO,
    /** V87. Espejo del valor homonimo del enum de Postgres. */
    ARMADO_DE_GRUPOS,
    /** V102. Espejo del valor homonimo del enum de Postgres. */
    OPERACION_PLATAFORMA,
    /** V109. Espejo del valor homonimo del enum de Postgres. */
    REVISION_DEL_LIDER,
    /** V154. Espejo del valor homonimo del enum de Postgres. */
    ANALISIS_80_20,
    /** V166 (spec 041): solo existe como preferencia de la persona; nunca se emite una notificacion de este tipo. */
    RECORDATORIO_EVENTO_WHATSAPP,
    /** V200 (spec 057): un aprendiz del grupo del mentor cayó a rojo hoy. */
    ROJO_DEL_DIA,
    HABITOS_TRAS_TERMINAR
}
