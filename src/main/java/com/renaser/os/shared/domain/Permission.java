package com.renaser.os.shared.domain;

/**
 * Vocabulario de permisos del sistema: <b>que hace falta poder hacer</b>, nunca
 * <b>quien puede hacerlo</b> (CLAUDE.MD §5.3.4). Con la lista de roles esparcida por los
 * endpoints, agregar un rol nuevo obliga a cazarlo a mano en los ~218 handlers — paso de
 * verdad con {@code MENTOR_LEAD}. Nombrando el permiso, el rol nuevo se resuelve en un
 * solo lugar: la matriz rol -> permiso.
 *
 * <p><b>Esta enum solo declara. Todavia no ejecuta nada.</b> La matriz rol -> permiso y el
 * filtro que la aplica son la fase 4 de {@code docs/MODULO_AUTH.md} §9; hoy la autorizacion
 * real la siguen haciendo los guards dentro de los servicios. Lo que se gana ahora es que
 * cada endpoint declare, de forma verificable por el build
 * ({@code EndpointAuthorizationDeclarationTest}), que permiso va a exigir.
 *
 * <p><b>De donde salio cada valor:</b> de los guards que ya existen en
 * {@code <modulo>/application/services}, no de una lista deseada. El javadoc de cada valor
 * cita el mensaje literal del {@link NotAuthorizedException} que hoy lo hace cumplir y los
 * roles que hoy lo satisfacen — ese es el insumo con el que la fase 4 arma la matriz.
 *
 * <p><b>Lo que este vocabulario NO cubre, a proposito:</b> las preguntas de <i>relacion</i>
 * — dueño del recurso, mentor asignado, lider de la celula, participante de la conversacion.
 * No son preguntas de rol y siguen viviendo en el caso de uso (§5.3.4: {@code requireSelf} y
 * {@code requireMentorScope} no cambian). Cada endpoint que ademas depende de una relacion lo
 * dice en {@code @RequiresPermission(scope = "...")}.
 *
 * <blockquote><b>Corregido 2026-11-12 (spec 050, tramo H, D-349).</b> Varios valores de abajo dicen que MENTOR y
 * TRAINEE_GUIDE «todavía no tienen matriz (A-1, falla-abierto)» y que el 403 de un mentor lo da el servicio. Ya no es
 * así: tienen una lista de permitidos ({@code UserRole.PERMISOS_MENTOR_Y_GUIA}) y el interceptor la aplica con el modo
 * sombra / aplicar de {@code renaser.security.mentor-enforcement}; el guard del servicio se queda como segunda línea.
 * Solo ADMIN y ALCHEMIST siguen sin matriz. Cada javadoc se corrige cuando se toca ese permiso.</blockquote>
 */
public enum Permission {

    // ---------------------------------------------------------------------------------
    // Linea de base: la cuenta existe y da acceso. Todos los roles activos la tienen.
    // ---------------------------------------------------------------------------------

    /**
     * Cuenta activa, cualquier rol. Es el permiso de la mayoria de los endpoints de
     * autoservicio: el guard solo verifica {@code hasAccess()} — "Cuenta suspendida" /
     * "La cuenta esta suspendida" / "Cuenta inexistente o suspendida" / "Se requiere una
     * cuenta activa para consultar el ranking".
     *
     * <p>Roles que hoy lo satisfacen: TRAINEE, MENTOR, MENTOR_LEAD, ADMIN, ALCHEMIST.
     */
    USE_APP,

    /**
     * Participar del programa como aprendiz: rocas, Espiritu, Codigo Renaser, audioterapia
     * semanal, clase diaria, recomendaciones de Academia Adaptativa, Verdugo.
     *
     * <p>Guards: "Solo un aprendiz opera sus propias rocas", "Espiritu es exclusivo de
     * aprendices", "El Codigo Renaser es exclusivo de aprendices", "Audioterapia semanal es
     * exclusiva de aprendices", "Solo un aprendiz tiene clase diaria", "Solo un aprendiz
     * recibe recomendaciones de Academia Adaptativa", "Solo un aprendiz registra sus propios
     * eventos Verdugo".
     *
     * <p>Roles que hoy lo satisfacen: TRAINEE.
     */
    FOLLOW_OWN_PROGRAM,

    // ---------------------------------------------------------------------------------
    // community
    // ---------------------------------------------------------------------------------

    /**
     * Publicar en el Muro y subir media para una publicacion. Guard:
     * {@code PublicacionMuroService.requireActorPuedePublicar} -> "Rol sin permiso para
     * publicar en el Muro".
     *
     * <p><b>Hoy ese guard no puede fallar:</b> enumera en negativo los 5 roles
     * (TRAINEE, MENTOR, MENTOR_LEAD, ADMIN, ALCHEMIST), asi que cualquier cuenta activa
     * pasa. Recien mordera cuando exista un rol nuevo — y ahi lo hara en silencio, sin que
     * nadie lo haya decidido. Es el antipatron exacto que este vocabulario existe para
     * corregir; se le da nombre propio en vez de colapsarlo en {@link #USE_APP} para que la
     * decision ("quien puede publicar") sea explicita en la matriz de la fase 4 y no un
     * {@code if} enterrado en un servicio.
     */
    PUBLISH_ON_WALL,

    /**
     * Moderar el Muro: ocultar ajeno, restaurar, borrado permanente, ver ocultos.
     * Guard: {@code requireModerador} -> "Solo ADMIN/ALCHEMIST moderan el Muro".
     */
    MODERATE_WALL,

    /**
     * Atender las denuncias de Comunidad (spec 061): ver la bandeja «Denuncias», abrir un caso y resolverlo. Guard: {@code BandejaDeDenunciasService} ->
     * "Solo Administración y Alquimista atienden las denuncias".
     *
     * <p>Roles que lo satisfacen: ADMIN, ALCHEMIST e IT_SUPPORT activos, y nadie más (decisión del dueño del 30/11: «Administración y Alquimista, nadie
     * más»; Soporte TI solo cuando no queda otro). Como MENTOR, TRAINEE_GUIDE, ADMIN y ALCHEMIST todavía no tienen matriz (A-1), el 403 de un mentor o una guía
     * y el de una cuenta suspendida los da el servicio; el de TRAINEE y el de MENTOR_LEAD, el interceptor.
     */
    HANDLE_REPORTS,

    /** Guard: {@code CategoriaMuroService.requireAdmin} -> "Solo ADMIN/ALCHEMIST administran categorias del Muro". */
    MANAGE_WALL_CATEGORIES,

    /**
     * Guard: {@code CelulaService.requireAdmin} -> "Solo ADMIN/ALCHEMIST administran celulas".
     *
     * <p><b>Corregido 2026-11-18 (spec 056, FR-010).</b> Decia que era solo de ADMIN/ALCHEMIST. Desde el 18/11 tambien lo tiene el lider de mentores
     * (decision del dueño): crear grupos, asignar su mentor y sumar o retirar aprendices, solo en las formaciones que tiene activas. Editar, programar
     * sesion y borrar un grupo siguen siendo de Administracion; el filtro lo dan los servicios de {@code community}.
     */
    MANAGE_CELLS,

    /** Guard: {@code CohorteService.requireAdmin} -> "Solo ADMIN/ALCHEMIST administran cohortes". */
    MANAGE_COHORTS,

    /** Guard: {@code TestimonioService.requireAdmin} -> "Solo administradores pueden promover publicaciones". */
    PROMOTE_TESTIMONIAL,

    // ---------------------------------------------------------------------------------
    // chat
    // ---------------------------------------------------------------------------------

    /** Guard: {@code ConversacionService.requireActivoAdmin} -> "Solo ADMIN/ALCHEMIST puede renombrar el chat global". */
    RENAME_GLOBAL_CHAT,

    /**
     * Cambiar desde la app la bienvenida automatica: sus tres mensajes y la portada de la tarjeta, y
     * volver a los originales del repo (D-210, pedido del dueño del 2026-09-27). Guard:
     * {@code BienvenidaParaAdministrar.exigirQuePuedaCambiarla} -> "Solo Administración y Alquimista
     * pueden cambiar la bienvenida" / "La cuenta esta suspendida".
     *
     * <p>Roles que lo satisfacen: ADMIN y ALCHEMIST activos, y nadie mas (el mismo criterio que D-186 para
     * el calendario). Como MENTOR, ADMIN y ALCHEMIST todavia no tienen matriz (A-1, falla-abierto en
     * {@code UserRole}), el 403 de un MENTOR y el de una cuenta ADMIN suspendida los da el servicio; el de
     * TRAINEE lo da el interceptor, y el de MENTOR_LEAD el servicio mientras su cumplimiento siga en modo
     * sombra.
     */
    MANAGE_WELCOME,

    /**
     * Cambiar la imagen y el nombre del animal de cada fase del programa, y volver a la imagen incluida en
     * la app (D-258, pedido del dueño del 2026-10-06). Guard:
     * {@code GuardiaDeAnimalesDeFase.exigirQuePuedaCambiarlos} -> "Solo Administración y Alquimista pueden
     * cambiar los animales de las fases" / "La cuenta esta suspendida".
     *
     * <p>Roles que lo satisfacen: ADMIN y ALCHEMIST activos, y nadie mas (el mismo criterio que
     * {@link #MANAGE_WELCOME}). Leer los animales es {@link #USE_APP}.
     */
    MANAGE_PHASE_ANIMALS,

    /**
     * Decidir si el mentor, la guía y el líder de mentores ven el Código Renaser en las fichas de los aprendices, y
     * leer cómo está (spec 034, D-299, pedido del dueño del 2026-10-31). Guard:
     * {@code VisibilidadDelCodigoRenaserService} -> "Solo Administración, Alquimista y Soporte TI deciden quién ve el
     * Código Renaser en las fichas" / "La cuenta esta suspendida".
     *
     * <p>Roles que lo satisfacen: ADMIN, ALCHEMIST e IT_SUPPORT activos, y nadie más. Como MENTOR, TRAINEE_GUIDE, ADMIN y
     * ALCHEMIST todavía no tienen matriz (A-1), el 403 de un mentor o una guía y el de una cuenta suspendida los da el
     * servicio; el de TRAINEE y el de MENTOR_LEAD, el interceptor.
     */
    MANAGE_RADAR_VISIBILITY,

    /**
     * Ver la lista paginada de TODOS los chats de soporte, con búsqueda por el nombre o el correo del
     * aprendiz (D-249, sección «Soporte» de Tribu). Guard: {@code SoportesPaginadosService} -> "Solo
     * Administración y Alquimista ven todos los chats de soporte" / "La cuenta esta suspendida".
     *
     * <p>Roles que lo satisfacen: ADMIN y ALCHEMIST activos (los que están en todos los soportes, D-136). Como
     * MENTOR, ADMIN y ALCHEMIST todavía no tienen matriz (A-1), el 403 de un MENTOR y el de una cuenta
     * suspendida los da el servicio; el de TRAINEE, el interceptor; el de MENTOR_LEAD, el servicio mientras su
     * cumplimiento siga en modo sombra.
     */
    VIEW_ALL_SUPPORT_CHATS,

    // ---------------------------------------------------------------------------------
    // onboarding: Caja Renaser
    // ---------------------------------------------------------------------------------

    /**
     * Llevar la Caja Renaser (D-219, 2026-09-28): ver la lista, el detalle y la descarga; aprobar, armar,
     * enviar, reportar un problema, marcar entregada; editar el contenido de la caja y el fondo de la carta.
     * Guard: {@code GuardiaDeCaja.exigirAdmin} (onboarding) y {@code CartaDeCajaService} (chat) -> "Solo el
     * Admin lleva la Caja Renaser" / "La cuenta esta suspendida".
     *
     * <p>Roles que lo satisfacen: <b>solo ADMIN activo</b> (respuesta del dueño: «Solo el Admin»). Ni
     * ALCHEMIST ni MENTOR_LEAD. Como MENTOR, ADMIN y ALCHEMIST todavia no tienen matriz (A-1, falla-abierto en
     * {@code UserRole}), el 403 de un MENTOR, de un ALCHEMIST y de un ADMIN suspendido lo da el servicio; el de
     * TRAINEE lo da el interceptor (no esta en su matriz), y el de MENTOR_LEAD el servicio mientras su
     * cumplimiento siga en modo sombra.
     */
    MANAGE_RENASER_BOX,

    // ---------------------------------------------------------------------------------
    // onboarding: cronograma de pagos
    // ---------------------------------------------------------------------------------

    /**
     * Llevar los pagos de una persona (spec 032, D-307, 2026-11-01): ver su cronograma, asignarlo o marcarlo «sin cronograma», agregar, editar y quitar cuotas pendientes y marcar cada
     * cuota pagada o pendiente. Guard: {@code GuardiaDePagos.exigirQuePuedaAdministrar} (onboarding) -> "Solo Administración y Alquimista llevan los pagos" / "Cuenta suspendida".
     *
     * <p>Roles que lo satisfacen: <b>solo ADMIN y ALCHEMIST activos</b> (decisión del dueño: «Administración y Alquimista, nadie más»). Ni MENTOR, ni TRAINEE_GUIDE, ni MENTOR_LEAD, ni
     * Soporte TI. Como MENTOR, TRAINEE_GUIDE, ADMIN, ALCHEMIST e IT_SUPPORT todavía no tienen matriz estricta (A-1, falla-abierto en {@code UserRole}), el 403 de un mentor, una guía o Soporte
     * TI lo da el servicio; el del aprendiz y el del líder, el interceptor (no está en sus matrices). Lo propio de la persona (su «Mi ingreso») es {@link #USE_APP}.
     */
    MANAGE_PAYMENTS,

    // ---------------------------------------------------------------------------------
    // calendar
    // ---------------------------------------------------------------------------------

    /**
     * Crear, editar, borrar o cancelar eventos del calendario. Guard:
     * {@code EventoService.requireRolCreador} -> "No tienes permiso para administrar el
     * calendario".
     *
     * <p>Roles que hoy lo satisfacen: ADMIN y ALCHEMIST (D-186). <b>MENTOR_LEAD no</b> — es
     * exactamente el tipo de omision que este vocabulario existe para hacer visible. <b>MENTOR
     * tampoco</b>: como MENTOR todavia no tiene matriz (A-1, falla-abierto en
     * {@code UserRole}), el 403 lo da {@code requireRolCreador}, no el interceptor.
     *
     * <blockquote><b>Corregido 2026-09-26 (D-186).</b> Decia <i>"ADMIN, ALCHEMIST, MENTOR"</i> y
     * listaba dos restricciones de relacion para el mentor ("Todavia no lideras una celula" y
     * "Solo puedes editar/eliminar/cancelar los eventos que creaste"). El dueño del proyecto
     * saco al MENTOR de la administracion del calendario; esas dos restricciones ya no
     * existen.</blockquote>
     *
     * <blockquote><b>Corregido 2026-11-06 (spec 044).</b> El líder de mentores, el mentor y la guía de aprendiz vuelven a crear eventos, cada uno
     * para su gente: MENTOR_LEAD suma este permiso, y el servicio ({@code EventoService.requirePuedeCrear} y
     * {@code AccesoEventoService.gestiona}) acota qué audiencia y qué eventos puede tocar cada rol.</blockquote>
     */
    MANAGE_CALENDAR,

    // ---------------------------------------------------------------------------------
    // habits
    // ---------------------------------------------------------------------------------

    /**
     * Catalogo de habitos, guias, adjuntos de guia, horarios y duracion de audioterapia.
     * Guard: {@code HabitoAdminGuard.requireAdmin} -> "Solo ADMIN/ALCHEMIST administran el
     * catalogo de habitos".
     */
    MANAGE_HABIT_CATALOG,

    // ---------------------------------------------------------------------------------
    // evidence
    // ---------------------------------------------------------------------------------

    /** Guard: {@code EvidenciaService.requireAdmin} -> "Solo ADMIN/ALCHEMIST administran evidencia ajena". */
    MANAGE_EVIDENCE,

    // ---------------------------------------------------------------------------------
    // onboarding
    // ---------------------------------------------------------------------------------

    /** Guard: {@code OnboardingDashboardService.requireAdminActivo} -> "Solo ADMIN/ALCHEMIST consultan el dashboard de onboarding". */
    VIEW_ONBOARDING_DASHBOARD,

    // ---------------------------------------------------------------------------------
    // points
    // ---------------------------------------------------------------------------------

    /** Guard: {@code PuntajeService.ajustarManualmente} -> "Solo ADMIN/ALCHEMIST activos hacen ajustes manuales de puntos". */
    ADJUST_POINTS,

    /**
     * Descargar la imagen del podio del ranking para compartirla (D-278, spec 006, pedido del dueño del
     * 2026-10-19). La imagen se arma en el teléfono con el ranking que todos ya leen; este permiso solo decide
     * si la app muestra el botón «Descargar» ({@code capabilities.canExportRanking} de
     * {@code GET /api/v1/mentor/context}). No hay endpoint de exportación que proteger.
     *
     * <p>Roles que lo satisfacen: <b>MENTOR_LEAD, ADMIN, ALCHEMIST e IT_SUPPORT</b>, y nadie más (respuesta del
     * dueño: «Líder de mentores, Alquimista, Administrador y Soporte TI»). Ni MENTOR, ni TRAINEE_GUIDE, ni TRAINEE.
     *
     * <p><b>Es de matriz explícita aunque la matriz de MENTOR y TRAINEE_GUIDE falle abierta (A-1):</b> sin el
     * tratamiento de {@code UserRole.can}, un permiso nuevo pasaría solo para ellos y el mentor vería un botón que
     * el dueño no le dio.
     */
    EXPORT_RANKING,

    // ---------------------------------------------------------------------------------
    // rag
    // ---------------------------------------------------------------------------------

    /** Guard: {@code ConocimientoService.requireAdmin} -> "Solo ADMIN/ALCHEMIST indexan conocimiento". */
    MANAGE_KNOWLEDGE_BASE,

    // ---------------------------------------------------------------------------------
    // support
    // ---------------------------------------------------------------------------------

    /** Guard: {@code TicketSoporteService.requireAdmin} -> "Solo ADMIN/ALCHEMIST administran tickets de soporte". */
    MANAGE_SUPPORT_TICKETS,

    /**
     * Abrir un ticket de soporte, listar los propios y adjuntar archivos.
     * {@code TicketSoporteService.requireActorExiste} <b>no verifica que la cuenta este
     * activa</b>: solo que el actor exista (si no, 404 "Actor no encontrado"). Es
     * deliberado — alguien suspendido tiene que poder escribirle a soporte justamente para
     * reclamar su suspension. Se le da nombre propio para que la fase 4 no lo colapse con
     * {@link #USE_APP} y le cierre la puerta sin querer.
     *
     * <p>Roles que hoy lo satisfacen: todos, activos o suspendidos.
     */
    OPEN_SUPPORT_TICKET,

    /**
     * Listar los tickets de mentoria propios y buscar en la biblioteca de respuestas.
     * Guards: "Solo un aprendiz o un mentor pueden listar estos tickets" / "...pueden buscar
     * en la biblioteca".
     *
     * <p>Roles que hoy lo satisfacen: TRAINEE, MENTOR.
     */
    USE_MENTOR_TICKETS,

    /** Guard: {@code TicketMentorService.requireRol(TRAINEE)} -> "Solo un aprendiz puede abrir un ticket". */
    OPEN_MENTOR_TICKET,

    /**
     * Responder un ticket de mentoria y guardar la respuesta en la biblioteca.
     * Guard de rol: {@code requireRol(MENTOR)}. La restriccion de relacion — "Solo el mentor
     * asignado a ese aprendiz puede operar su ticket" — es {@code requireMentorScope} y se
     * queda en el servicio.
     *
     * <p><b>Corregido 2026-11-18 (spec 056, FR-030).</b> Desde el 18/11 tambien el lider de mentores puede responder la consulta de un aprendiz de
     * SU formacion (decision del dueño); guardarla en la biblioteca sigue siendo del mentor asignado.
     */
    ANSWER_MENTOR_TICKET,

    /**
     * Ver la bandeja completa de tickets de mentoria, no solo los propios.
     * Guard: "Solo MENTOR_LEAD/ADMIN/ALCHEMIST ven todos los tickets" — el unico permiso del
     * sistema cuyo conjunto de roles es mas amplio que {@code canManageRoles()} sin llegar a
     * ser todos.
     */
    VIEW_ALL_MENTOR_TICKETS,

    // ---------------------------------------------------------------------------------
    // phasecontracts
    // ---------------------------------------------------------------------------------

    /**
     * Consultar los contratos de fase propios y el pendiente.
     * Guard: {@code ContratoService.requireProgreso(actor, {TRAINEE, MENTOR})} ->
     * "Rol sin permiso para esta operacion: &lt;rol&gt;".
     *
     * <p>Roles que hoy lo satisfacen: TRAINEE, MENTOR (el mentor tambien recorre el programa).
     */
    VIEW_OWN_PHASE_CONTRACTS,

    /**
     * Firmar un contrato de fase y pedir la URL de subida de la firma.
     * Guard: {@code requireProgreso(actor, {TRAINEE})} -> "Rol sin permiso para esta
     * operacion: &lt;rol&gt;". Mas estricto que {@link #VIEW_OWN_PHASE_CONTRACTS} a proposito.
     */
    SIGN_PHASE_CONTRACT,

    // ---------------------------------------------------------------------------------
    // users
    // ---------------------------------------------------------------------------------

    /**
     * Activar/desactivar el seguimiento personal opcional del programa siendo staff.
     * Guard: {@code ParticipacionProgramaService.requireStaffRole} -> "El seguimiento personal
     * opcional es solo para MENTOR/MENTOR_LEAD/ADMIN/ALCHEMIST".
     *
     * <p>Roles que hoy lo satisfacen: MENTOR, MENTOR_LEAD, ADMIN, ALCHEMIST (todos menos TRAINEE).
     */
    TRACK_PROGRAM_AS_STAFF,

    /** Panel de staff. Guard: {@code RequireAdminGuard} -> "Solo ADMIN/ALCHEMIST administran este panel". */
    MANAGE_STAFF,

    /** Panel de aprendices (listado, detalle, dia de programa). Guard: {@code RequireAdminGuard}. */
    MANAGE_TRAINEES,

    /**
     * Bandeja de solicitudes de cuenta: listar, aprobar, rechazar, eliminar.
     * Guards: {@code RequireAdminGuard} -> "Solo ADMIN/ALCHEMIST administran este panel" y
     * {@code AccountRequest.requireManager} -> "Solo ADMIN/ALCHEMIST deciden solicitudes de alta".
     */
    APPROVE_ACCOUNT_REQUEST,

    /**
     * Cambiar nivel o estado operativo de un mentor.
     * Guard: {@code MentorProfileService} -> "Solo ADMIN/ALCHEMIST cambian nivel o estado
     * operativo de un mentor". La edicion de la bio del propio mentor es una relacion
     * ("Solo el propio mentor o ADMIN/ALCHEMIST editan esta bio") y se queda en el servicio.
     */
    MANAGE_MENTOR_PROFILE,

    /** Guard: {@code ParticipacionProgramaService} -> "Solo ADMIN/ALCHEMIST asignan mentor a un participante". */
    ASSIGN_MENTOR,

    /**
     * Cambiar el rol de un usuario e invitar a alguien con un rol dado. Guard:
     * {@code User.requireRoleManager} -> "Solo ADMIN/ALCHEMIST cambian roles"
     * ({@code UserRole.canManageRoles()}). Es el unico permiso que CLAUDE.MD §5.3.2 ya
     * nombraba antes de esta enum.
     */
    MANAGE_ROLES,

    // ---------------------------------------------------------------------------------
    // leadership — el cuerpo de mentores (SDD 002, rol MENTOR_LEAD)
    // ---------------------------------------------------------------------------------

    /**
     * Ver el padron de mentores y la ficha de uno: identidad, nivel, estado operativo,
     * cuantos aprendices lleva, que celula acompana y como viene atendiendo sus tickets.
     *
     * <p><b>De donde sale:</b> de la matriz de roles de la especificacion del cliente
     * ({@code docs/spec/Especificacion_Requisitos_Renaser_OS.docx} §2.3, <i>"Supervision Global
     * de Celulas y Mentores: visibilidad integral de todas las celulas activas, asignacion de
     * mentores y volumen de aprendices por celula"</i>), no de una lista deseada.
     *
     * <p>No es {@link #MANAGE_STAFF}: eso es el panel de personal de ADMIN, con alta, baja,
     * suspension y edicion de perfil. Este permiso es de <b>lectura</b> y solo sobre mentores.
     *
     * <p>Roles que lo satisfacen: MENTOR_LEAD, ADMIN, ALCHEMIST.
     */
    VIEW_MENTOR_CORPS,

    /**
     * Registrar una observacion sobre un mentor — reconocimiento, sugerencia o alerta — y,
     * opcionalmente, enviarsela por el chat directo que ya existe.
     *
     * <p><b>De donde sale:</b> HU-05 de la especificacion del cliente, <i>"puedo ... intervenir
     * directamente con feedback al mentor responsable"</i>.
     *
     * <p>La restriccion de que el destinatario sea un MENTOR es de <b>relacion</b>, no de rol
     * del actor, y se queda en el caso de uso.
     *
     * <p>Roles que lo satisfacen: MENTOR_LEAD, ADMIN, ALCHEMIST.
     */
    FOLLOW_UP_MENTOR,

    /**
     * Leer el reporte del cuerpo de mentores de un periodo: carga, atencion de tickets,
     * cumplimiento y observaciones registradas.
     *
     * <p><b>De donde sale:</b> §2.3, <i>"Metricas de Rendimiento y SLAs de Mentoria"</i>.
     *
     * <p>Se le da nombre propio y no se colapsa con {@link #VIEW_MENTOR_CORPS} porque el
     * reporte agrega datos de varios modulos y es la superficie que mas facil se ensancha:
     * conviene poder quitarselo a un rol sin quitarle el padron.
     *
     * <p>Roles que lo satisfacen: MENTOR_LEAD, ADMIN, ALCHEMIST.
     */
    VIEW_MENTOR_REPORT,

    /**
     * Mover el semaforo operativo de un mentor (VERDE/AMARILLO/ROJO de {@code perfiles_mentor}).
     *
     * <p><b>Se separa a proposito de {@link #MANAGE_MENTOR_PROFILE}</b>, que hasta ahora cubria
     * nivel y estado operativo juntos con un solo guard
     * ({@code MentorProfileService.requireRoleManager} -> <i>"Solo ADMIN/ALCHEMIST cambian nivel
     * o estado operativo de un mentor"</i>). Decision del dueno del proyecto del 2026-09-09
     * (SDD 002, DL-09): el semaforo es la herramienta de seguimiento del lider; el
     * <b>nivel N0-N3 es una promocion</b> y sigue siendo de ADMIN/ALCHEMIST. La especificacion
     * del cliente §2.5 reserva al ALCHEMIST el ascenso entre <i>roles de usuario</i>, que es
     * otra cosa y no se toca.
     *
     * <p>Ojo con el nombre: este semaforo es el del <b>mentor</b>. El semaforo de cumplimiento del
     * <b>aprendiz</b> (Verde &ge;80 %, RF-25) es otro concepto: existe desde D-168
     * ({@code points.api.ColorSemaforo}) y no comparte umbrales ni permisos con este.
     *
     * <p>Roles que lo satisfacen: MENTOR_LEAD, ADMIN, ALCHEMIST.
     */
    SET_MENTOR_OPERATIONAL_STATUS,

    // ---------------------------------------------------------------------------------
    // plataforma — consola Soporte TI (spec 002, D-267)
    // ---------------------------------------------------------------------------------

    /**
     * Operar la plataforma desde la consola Soporte TI: desbloquearla con la contraseña, listar y cambiar los
     * interruptores de las funcionalidades, leer la auditoría y el estado del circuito de la IA.
     *
     * <p>Roles que lo satisfacen: <b>solo IT_SUPPORT activo</b>. Ni ADMIN ni ALCHEMIST (FR-025).
     *
     * <p><b>Es exclusivo ({@link #exclusivoDeSoporteTi()}) porque la matriz falla abierta:</b>
     * {@code UserRole.can()} devuelve {@code true} para MENTOR, TRAINEE_GUIDE, ADMIN y ALCHEMIST (deuda A-1), y un
     * permiso nuevo pasaría solo para todos ellos. El interceptor lo verifica estricto antes del paso libre, y cada
     * servicio de la consola repite el guard ({@code GuardiaDeSoporteTi}).
     */
    OPERATE_PLATFORM;

    /**
     * Si este permiso lo tiene solo Soporte TI, sin pasar por el falla-abierto de la matriz (A-1). Lo leen
     * {@code UserRole.can} y {@code PermissionEnforcementInterceptor}: un permiso exclusivo se niega a cualquier otro
     * rol aunque su matriz todavía no esté definida.
     */
    public boolean exclusivoDeSoporteTi() {
        return this == OPERATE_PLATFORM;
    }

    /**
     * Si una cuenta SUSPENDIDA sigue teniendo este permiso. Por defecto, no — una cuenta
     * suspendida corta antes de llegar a cualquier regla de negocio (defensa en profundidad,
     * CLAUDE.MD §5.3.4/D-11). La unica excepcion hoy es {@link #OPEN_SUPPORT_TICKET}: su
     * propio javadoc documenta que {@code TicketSoporteService.requireActorExiste} NO exige
     * cuenta activa a proposito — alguien suspendido tiene que poder reclamar su suspension.
     *
     * <p>Usado por el interceptor que ejecuta {@code @RequiresPermission} (A-1,
     * {@code docs/historial/ENDPOINTS_FALTANTES.md}): sin este metodo, activar la verificacion
     * bloquearia a un aprendiz suspendido justo en el unico canal que le queda para escribirle
     * a soporte.
     */
    public boolean toleraCuentaSuspendida() {
        return this == OPEN_SUPPORT_TICKET;
    }
}
