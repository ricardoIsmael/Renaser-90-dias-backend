package com.renaser.os.users.infrastructure.adapter.out.persistence.participante;

import com.renaser.os.shared.infrastructure.pedido.LecturasDelPedido;
import com.renaser.os.shared.domain.AlcanceDeFormacion;
import com.renaser.os.shared.domain.Clock;
import com.renaser.os.shared.domain.Formacion;
import com.renaser.os.shared.infrastructure.persistence.FiltroDeFormacionSql;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.FasePrograma;
import com.renaser.os.users.api.ParticipacionPrograma;
import com.renaser.os.users.api.RolPersonalizadoAsignado;
import com.renaser.os.users.api.UserRole;
import com.renaser.os.users.api.UserStatus;
import com.renaser.os.users.application.ports.in.participante.ListTraineesUseCase.ResumenTraineeAdmin;
import com.renaser.os.users.application.ports.out.participante.ConsultarResumenParticipacionPort;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Component;

import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Set;
import com.renaser.os.users.api.ParticipacionProgramaFinder;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Implementacion CANONICA (a diferencia de las copias locales de `points`/`phasecontracts`/
 * `habits`/`rocks`/`calendar`/`community`, ver CLAUDE.MD) de la lectura compuesta
 * `usuarios` LEFT JOIN `participantes_programa`. Nunca reemplaza esas copias por si
 * misma — eso lo hace el dueño del repo cuando refactorice cada modulo consumidor.
 *
 * <p><b>FROM `usuarios`, LEFT JOIN `participantes_programa` — nunca al reves.</b> Mismo
 * criterio (y misma razon: el programa es opcional para todo rol que no sea APRENDIZ)
 * que {@code calendar.ConsultarProgresoParticipanteCalendarPersistenceAdapter}.
 */
@Component
class ConsultarResumenParticipacionPersistenceAdapter implements ConsultarResumenParticipacionPort {

    private static final ZoneId ZONA_POR_DEFECTO = ZoneId.of("America/Lima");

    private static final String QUERY_RESUMEN = """
            SELECT (pp.usuario_id IS NOT NULL) AS inscrito,
                   COALESCE(pp.dia_programa, 0) AS dia_programa,
                   pp.fecha_inicio,
                   COALESCE(pp.timezone, 'America/Lima') AS timezone,
                   pp.celula_id,
                   pp.mentor_id,
                   u.rol,
                   u.estado,
                   pp.programa_activado_en,
                   COALESCE(pp.dias_ajuste_programa, 0) AS dias_ajuste_programa,
                   COALESCE(pp.formacion, 'ESCUELA') AS formacion,
                   COALESCE(pp.duracion_dias, 90) AS duracion_dias
            FROM renaser.usuarios u
            LEFT JOIN renaser.participantes_programa pp ON pp.usuario_id = u.id
            WHERE u.id = ?1
            """;

    /** Las mismas columnas de {@link #QUERY_RESUMEN}, en el mismo orden, y el id al final (H-01: una consulta para varias personas). */
    private static final String QUERY_RESUMEN_DE_VARIOS = """
            SELECT (pp.usuario_id IS NOT NULL) AS inscrito,
                   COALESCE(pp.dia_programa, 0) AS dia_programa,
                   pp.fecha_inicio,
                   COALESCE(pp.timezone, 'America/Lima') AS timezone,
                   pp.celula_id,
                   pp.mentor_id,
                   u.rol,
                   u.estado,
                   pp.programa_activado_en,
                   COALESCE(pp.dias_ajuste_programa, 0) AS dias_ajuste_programa,
                   COALESCE(pp.formacion, 'ESCUELA') AS formacion,
                   COALESCE(pp.duracion_dias, 90) AS duracion_dias,
                   u.id
            FROM renaser.usuarios u
            LEFT JOIN renaser.participantes_programa pp ON pp.usuario_id = u.id
            WHERE u.id = ANY (CAST(?1 AS uuid[]))
            """;

    private static final String QUERY_MIEMBROS_ACTIVOS = """
            SELECT pp.usuario_id
            FROM renaser.participantes_programa pp
            JOIN renaser.usuarios u ON u.id = pp.usuario_id
            WHERE pp.celula_id = ?1 AND u.estado = 'ACTIVO'
            """;

    private static final String QUERY_MIEMBROS_TODOS = """
            SELECT usuario_id FROM renaser.participantes_programa WHERE celula_id = ?1
            """;

    /**
     * Sin las cuentas de prueba de «ver como» (V117, D-273): de acá salen los destinatarios de los avisos por rol
     * (Admin, Alquimista, Líder), el staff que entra a cada chat de soporte, los mentores disponibles para un grupo, la
     * rotación y el total del panel de onboarding. Una cuenta de prueba no recibe avisos ni entra a chats reales.
     */
    private static final String QUERY_ACTIVOS_POR_ROL = """
            SELECT id FROM renaser.usuarios
            WHERE estado = 'ACTIVO' AND rol = ANY (CAST(?1 AS renaser.rol_usuario[])) AND NOT es_cuenta_de_prueba
            """;

    private static final String QUERY_ACTIVOS_POR_ROL_CON_DIA = """
            SELECT u.id, pp.dia_programa, pp.fecha_inicio,
                   COALESCE(pp.timezone, 'America/Lima') AS timezone,
                   pp.programa_activado_en,
                   COALESCE(pp.dias_ajuste_programa, 0) AS dias_ajuste_programa,
                   COALESCE(pp.duracion_dias, 90) AS duracion_dias
            FROM renaser.usuarios u
            LEFT JOIN renaser.participantes_programa pp ON pp.usuario_id = u.id
            WHERE u.estado = 'ACTIVO' AND u.rol = ANY (CAST(?1 AS renaser.rol_usuario[]))
            """;

    private static final String QUERY_INSCRITOS_ACTIVOS = """
            SELECT pp.usuario_id
            FROM renaser.participantes_programa pp
            JOIN renaser.usuarios u ON u.id = pp.usuario_id
            WHERE u.estado = 'ACTIVO'
            """;

    private static final String QUERY_CONTAR_MIEMBROS = """
            SELECT COUNT(*) FROM renaser.participantes_programa WHERE celula_id = ?1
            """;

    /** Panel admin de personas (gap #7): TODOS los usuarios, con o sin fila de programa. */
    /**
     * El WHERE compartido por el listado y el conteo. Se escribe UNA vez a proposito: dos copias
     * se desincronizan y la pantalla termina diciendo "1 de 340" con una sola fila en la lista.
     *
     * <p>{@code ?1} llega null cuando no hay busqueda y el {@code IS NULL} deja pasar todo: un solo
     * SQL en vez de concatenar el WHERE segun los filtros, que es como se cuela una inyeccion o un
     * plan distinto por combinacion. {@code ?2} hace lo mismo con "solo sin grupo", y {@code ?3} con el rol
     * (E-605, null = todos; se castea el TEXTO al enum, como los literales, porque un parametro ligado llega como
     * varchar y Postgres no lo compara solo contra {@code rol_usuario}, E-47).
     *
     * <blockquote><b>Corregido 2026-09-16 (E-191, D-138).</b> Aca arrancaba con
     * {@code WHERE u.rol = 'APRENDIZ'}, asi que la pantalla "Personas" no mostraba <b>nunca</b> a
     * las 7 cuentas de staff. El dueno: <i>"tambien los mentores hacen el recorrido"</i>. El filtro
     * de rol no desaparecio: <b>se mudo adentro de la rama de {@code ?2}</b>, y ahi sigue diciendo
     * APRENDIZ. Esa rama es la cola operativa "a quien hay que ubicar en un grupo", y un mentor no
     * entra en ella: a un miembro de staff <b>no se le puede</b> asignar celula
     * ({@code ComposicionDeCelulaService.requireAprendizElegible} rechaza cualquier rol que no sea
     * aprendiz), asi que los 7 quedarian en esa cola para siempre, sin ninguna accion que los
     * saque. Un contador que no puede llegar a cero no es una cola, es ruido.</blockquote>
     *
     * <blockquote><b>El filtro «Formación» (spec 022)</b> es {@code ?4} («sin filtro»: Administración mira «Todas» y ahí entra también quien no
     * pertenece a ninguna, como ella misma) y {@code ?5} (los códigos). Con una formación elegida salen los aprendices que la cursan y el
     * personal que la tiene asignada.</blockquote>
     *
     * <blockquote><b>Los filtros van PRIMERO y la paginacion despues, y no al reves.</b> Con la
     * numeracion invertida —filtros en {@code ?3}/{@code ?4}— el listado funcionaba y el conteo
     * reventaba con {@code ParameterLabelException: Ordinal parameter labels start from '?3'}: al
     * pegar este fragmento detras de un {@code SELECT COUNT(*)} sin LIMIT ni OFFSET, la consulta se
     * quedaba sin {@code ?1} ni {@code ?2}, y Hibernate exige que la numeracion arranque en 1 y sea
     * contigua. Salio en la pantalla de Personas, no en las pruebas: el doble del EntityManager no
     * valida etiquetas.</blockquote>
     */
    // Sin las cuentas de prueba de «ver como» (V117, D-273): el panel «Personas» y su conteo no las muestran.
    private static final String FILTRO_PADRON = """
            FROM renaser.usuarios u
            LEFT JOIN renaser.participantes_programa pp ON pp.usuario_id = u.id
            WHERE (CAST(?1 AS text) IS NULL
                   OR u.nombre_completo ILIKE '%' || CAST(?1 AS text) || '%'
                   OR u.email ILIKE '%' || CAST(?1 AS text) || '%')
              AND (?2 = FALSE OR (pp.celula_id IS NULL AND u.rol = 'APRENDIZ'))
              AND (CAST(?3 AS text) IS NULL OR u.rol = CAST(CAST(?3 AS text) AS renaser.rol_usuario))
              AND NOT u.es_cuenta_de_prueba
              AND (?4 = TRUE
                   OR pp.formacion IN (?5)
                   OR EXISTS (SELECT 1 FROM renaser.formaciones_personal fp
                              WHERE fp.usuario_id = u.id AND fp.formacion IN (?5)))
              AND (?6 = FALSE OR u.estado = 'ACTIVO')
            """;

    /**
     * <b>El padron se ordena por ALTA MAS RECIENTE, no por abecedario</b> (E-185, 2026-09-15).
     *
     * <p><b>Corregido 2026-09-15.</b> Aca decia {@code ORDER BY u.nombre_completo, u.id}. Con 26
     * aprendices y una pantalla que trae 20 por vez, seis no entraban nunca en la primera tanda, y
     * un alta nueva caia donde la pusiera el abecedario. El dueno lo reporto como "no cargan los
     * usuarios nuevos": lo que fallaba no era la carga sino el ORDEN. A quien se acaba de dar de
     * alta no se lo encuentra sin buscarlo a mano, y su nombre es justo lo que todavia no se sabe
     * de memoria.
     *
     * <p><b>Por que la fecha de alta y no "los recientes arriba, el resto alfabetico".</b> Un
     * {@code ORDER BY (u.creado_en > now() - interval '7 days') DESC, u.nombre_completo} tambien
     * taparia el sintoma, pero cuanto dura "reciente" es una regla de negocio que nadie decidio:
     * elegir siete dias seria inventarla. La fecha de alta no necesita que nadie fije nada — el
     * ultimo que entro es el ultimo que entro, y manana sigue siendolo.
     *
     * <p><b>Lo que se pierde, y por que se acepta.</b> Se va el recorrido alfabetico. La pantalla
     * tiene buscador, y la busqueda va contra la BASE y no contra lo ya descargado — es
     * exactamente lo que fija la prueba E16 del repo frontend
     * ({@code e2e/admin-alquimista/E15-E17-permisos-y-resiliencia.spec.ts}) — asi que buscar por
     * nombre sigue funcionando igual. "El que acabo de crear", en cambio, no tenia ninguna otra
     * forma de aparecer.
     *
     * <p><b>El desempate por {@code u.id} no es decorativo, y por eso se conserva.</b>
     * {@code creado_en} no es unica: una siembra que inserta a todos dentro de una transaccion les
     * pone el MISMO {@code now()} — en Postgres es el instante de la transaccion, no el de cada
     * fila. Sin segunda clave el orden entre empatados lo elige el plan en cada consulta, y dos
     * paginas seguidas podrian repetir a una persona y saltearse a otra. E16 se apoya justo en
     * eso: pide la pagina 0 y la 1, y exige que quien salio en la 1 no estuviera en la 0.
     *
     * <p><b>Que NO cambia:</b> {@link #QUERY_CONTAR_APRENDICES} no lleva ORDER BY y no se toca —
     * ordenar no altera cuantas filas hay. El WHERE sigue siendo el mismo
     * {@link #FILTRO_PADRON} compartido, que es lo que evita que la lista y el total se
     * desincronicen.
     *
     * <p>{@code usuarios.creado_en} es {@code NOT NULL DEFAULT now()} desde V1, asi que no hay que
     * decidir donde van los nulos: no hay. Tampoco se agrega indice — el padron son decenas de
     * filas, y un indice nuevo pide su propia migracion justificada (regla 04).
     *
     * <p><b>{@code u.rol} viaja en la fila desde 2026-09-16</b> (D-138). Va <b>al final</b> del
     * SELECT y no junto a {@code u.estado}, que seria su lugar natural, para no correr los indices
     * del {@code Object[]} que lee {@link #aResumenTraineeAdmin}: renumerar diez posiciones por
     * prolijidad es la clase de cambio que rompe una sola columna y no lo nota ninguna prueba.
     */
    private static final String QUERY_LISTAR_APRENDICES = """
            SELECT u.id, u.nombre_completo, u.email, u.estado,
                   COALESCE(pp.dia_programa, 0) AS dia_programa,
                   pp.celula_id, pp.mentor_id, pp.fecha_inicio,
                   COALESCE(pp.timezone, 'America/Lima') AS timezone,
                   pp.programa_activado_en,
                   COALESCE(pp.dias_ajuste_programa, 0) AS dias_ajuste_programa,
                   u.rol, u.baja_solicitada_en,
                   (SELECT rp.id FROM renaser.roles_personalizados rp
                     WHERE rp.id = u.rol_personalizado_id AND rp.activo AND rp.rol_base = u.rol) AS rol_personalizado_id,
                   (SELECT rp.nombre FROM renaser.roles_personalizados rp
                     WHERE rp.id = u.rol_personalizado_id AND rp.activo AND rp.rol_base = u.rol) AS rol_personalizado,
                   pp.formacion, COALESCE(pp.duracion_dias, 90) AS duracion_dias,
                   (SELECT string_agg(fp.formacion, ',' ORDER BY fp.formacion)
                      FROM renaser.formaciones_personal fp WHERE fp.usuario_id = u.id) AS formaciones_del_personal
            """ + FILTRO_PADRON + """
            ORDER BY u.creado_en DESC, u.id
            LIMIT ?7 OFFSET ?8
            """;

    private static final String QUERY_CONTAR_APRENDICES = "SELECT COUNT(*) " + FILTRO_PADRON;

    private final EntityManager entityManager;
    private final Clock clock;

    ConsultarResumenParticipacionPersistenceAdapter(EntityManager entityManager, Clock clock) {
        this.entityManager = entityManager;
        this.clock = clock;
    }

    /** Espacio de {@link LecturasDelPedido}: la fila cruda de {@link #QUERY_RESUMEN} por persona. */
    private static final String LECTURA_RESUMEN = "participacion.resumen";

    /**
     * E-703: la consulta sale una vez por pedido (antes, 4–18). Se recuerda la FILA y no el resumen: el día del programa
     * se sigue calculando con el reloj en cada llamada, igual que antes.
     */
    @Override
    @SuppressWarnings("unchecked")
    public Optional<ParticipacionPrograma> resumenDe(UserId usuarioId) {
        Optional<Object[]> fila = LecturasDelPedido.recordar(LECTURA_RESUMEN, usuarioId, () -> {
            List<Object[]> filas = entityManager.createNativeQuery(QUERY_RESUMEN)
                    .setParameter(1, usuarioId.value())
                    .getResultList();
            return filas.isEmpty() ? Optional.<Object[]>empty() : Optional.of(filas.get(0));
        });
        return fila.map(f -> aResumen(usuarioId, f));
    }

    @Override
    @SuppressWarnings("unchecked")
    public java.util.Map<UserId, ParticipacionPrograma> resumenDeVarios(java.util.Collection<UserId> usuarios) {
        if (usuarios.isEmpty()) {
            return java.util.Map.of();
        }
        String[] ids = usuarios.stream().map(u -> u.value().toString()).distinct().toArray(String[]::new);
        List<Object[]> filas = entityManager.createNativeQuery(QUERY_RESUMEN_DE_VARIOS).setParameter(1, ids).getResultList();
        java.util.Map<UserId, ParticipacionPrograma> resumenes = new java.util.LinkedHashMap<>();
        for (Object[] fila : filas) {
            UserId id = UserId.of(aUuid(fila[12]));
            // Las doce primeras columnas son las de QUERY_RESUMEN, en el mismo orden: la lectura de a uno la reusa.
            LecturasDelPedido.anotar(LECTURA_RESUMEN, id, Optional.of(java.util.Arrays.copyOf(fila, 12)));
            resumenes.put(id, aResumen(id, fila));
        }
        return resumenes;
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<UserId> miembrosActivosDeCelula(UUID celulaId) {
        List<Object> filas = entityManager.createNativeQuery(QUERY_MIEMBROS_ACTIVOS)
                .setParameter(1, celulaId)
                .getResultList();
        return filas.stream().map(fila -> UserId.of(aUuid(fila))).collect(Collectors.toList());
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<UserId> miembrosDeCelula(UUID celulaId) {
        List<Object> filas = entityManager.createNativeQuery(QUERY_MIEMBROS_TODOS)
                .setParameter(1, celulaId)
                .getResultList();
        return filas.stream().map(fila -> UserId.of(aUuid(fila))).collect(Collectors.toList());
    }

    /**
     * `= ANY (?)` con un array en vez de un `IN (...)` armado a mano: evita concatenar
     * placeholders.
     *
     * <p><b>El CAST no es opcional</b> (E-47, 2026-08-27). La version anterior pasaba el array
     * sin castear, confiando en que Postgres compararia el enum nativo {@code rol_usuario}
     * contra texto por su cuenta; no lo hace, y la consulta reventaba en runtime con
     * <em>"operator does not exist: renaser.rol_usuario = character varying"</em>. Es distinto
     * del {@code estado = 'ACTIVO'} de al lado, que si funciona: un literal en el SQL llega
     * SIN tipo y Postgres lo coacciona al enum, mientras que un parametro ligado llega tipado
     * como {@code varchar} y ya no hay coercion posible.
     *
     * <p>Se castea el ARRAY al enum y no la columna a texto ({@code rol::text = ANY (?)}):
     * castear la columna descartaria cualquier indice sobre {@code rol}. Es seguro porque
     * {@link #aClave} mapea de forma exhaustiva a las cinco etiquetas reales del enum.
     */
    @Override
    @SuppressWarnings("unchecked")
    public List<UserId> usuariosActivosConRol(Set<UserRole> roles) {
        if (roles.isEmpty()) {
            return List.of();
        }
        List<Object> filas = entityManager.createNativeQuery(QUERY_ACTIVOS_POR_ROL)
                .setParameter(1, clavesDe(roles))
                .getResultList();
        return filas.stream().map(fila -> UserId.of(aUuid(fila))).collect(Collectors.toList());
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<ParticipacionProgramaFinder.UsuarioConDiaPrograma> usuariosActivosConDiaPrograma(Set<UserRole> roles) {
        if (roles.isEmpty()) {
            return List.of();
        }
        List<Object[]> filas = entityManager.createNativeQuery(QUERY_ACTIVOS_POR_ROL_CON_DIA)
                .setParameter(1, clavesDe(roles))
                .getResultList();
        return filas.stream()
                .map(fila -> new ParticipacionProgramaFinder.UsuarioConDiaPrograma(UserId.of(aUuid(fila[0])),
                        fila[1] == null ? null
                                : diaVigente((Number) fila[1], aLocalDate(fila[2]), aZona(fila[3]), fila[4],
                                        (Number) fila[5], ((Number) fila[6]).intValue()),
                        ((Number) fila[6]).intValue()))
                .collect(Collectors.toList());
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<UserId> participantesInscritosActivos() {
        List<Object> filas = entityManager.createNativeQuery(QUERY_INSCRITOS_ACTIVOS).getResultList();
        return filas.stream().map(fila -> UserId.of(aUuid(fila))).collect(Collectors.toList());
    }

    /** Traduce el enum Java a las etiquetas reales de `rol_usuario` en Postgres. */
    private static String[] clavesDe(Set<UserRole> roles) {
        return roles.stream().map(ConsultarResumenParticipacionPersistenceAdapter::aClave).toArray(String[]::new);
    }

    private static String aClave(UserRole rol) {
        return switch (rol) {
            case ALCHEMIST -> "ALQUIMISTA";
            case ADMIN -> "ADMIN";
            case MENTOR_LEAD -> "LIDER_MENTORES";
            case MENTOR -> "MENTOR";
            case TRAINEE_GUIDE -> "GUIA_APRENDIZ";
            case TRAINEE -> "APRENDIZ";
            case IT_SUPPORT -> "SOPORTE_TI";
        };
    }

    @Override
    public int contarMiembrosDeCelula(UUID celulaId) {
        Number total = (Number) entityManager.createNativeQuery(QUERY_CONTAR_MIEMBROS)
                .setParameter(1, celulaId)
                .getSingleResult();
        return total.intValue();
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<ResumenTraineeAdmin> listarAprendices(int offset, int limit, String busqueda,
                                                       boolean soloSinGrupo, UserRole rol, AlcanceDeFormacion alcance,
                                                       boolean soloActivas) {
        List<Object[]> filas = entityManager.createNativeQuery(QUERY_LISTAR_APRENDICES)
                .setParameter(1, normalizar(busqueda))
                .setParameter(2, soloSinGrupo)
                .setParameter(3, rol == null ? null : aClave(rol))
                .setParameter(4, alcance.esTodas())
                .setParameter(5, FiltroDeFormacionSql.codigos(alcance))
                .setParameter(6, soloActivas)
                .setParameter(7, limit)
                .setParameter(8, offset)
                .getResultList();
        return filas.stream().map(this::aResumenTraineeAdmin).collect(Collectors.toList());
    }

    @Override
    public long contarAprendices(String busqueda, boolean soloSinGrupo, UserRole rol, AlcanceDeFormacion alcance, boolean soloActivas) {
        Number total = (Number) entityManager.createNativeQuery(QUERY_CONTAR_APRENDICES)
                .setParameter(1, normalizar(busqueda))
                .setParameter(2, soloSinGrupo)
                .setParameter(3, rol == null ? null : aClave(rol))
                .setParameter(4, alcance.esTodas())
                .setParameter(5, FiltroDeFormacionSql.codigos(alcance))
                .setParameter(6, soloActivas)
                .getSingleResult();
        return total.longValue();
    }

    /** Vacio y solo-espacios se tratan como "sin busqueda": si no, el ILIKE '%%' pasa igual pero
     * el total dejaria de coincidir con lo que ve quien borro el texto del buscador. */
    private static String normalizar(String busqueda) {
        return busqueda == null || busqueda.isBlank() ? null : busqueda.trim();
    }

    private ResumenTraineeAdmin aResumenTraineeAdmin(Object[] fila) {
        UserId id = UserId.of(aUuid(fila[0]));
        String fullName = String.valueOf(fila[1]);
        String email = String.valueOf(fila[2]);
        boolean suspendido = "SUSPENDIDO".equals(String.valueOf(fila[3]));
        UUID celulaId = fila[5] == null ? null : aUuid(fila[5]);
        UserId mentorId = fila[6] == null ? null : UserId.of(aUuid(fila[6]));
        int duracion = ((Number) fila[16]).intValue();
        int diaPrograma = diaVigente((Number) fila[4], aLocalDate(fila[7]), aZona(fila[8]), fila[9],
                (Number) fila[10], duracion);
        // El rol se traduce ACA a UserRole, no viaja crudo: la etiqueta en espanol es un detalle de
        // la base, y quien lo consuma no tiene por que saber como se escribe `rol_usuario`.
        return new ResumenTraineeAdmin(id, fullName, email,
                suspendido ? UserStatus.SUSPENDED : UserStatus.ACTIVE,
                diaPrograma, FasePrograma.paraDiaPrograma(diaPrograma, duracion), celulaId, mentorId,
                mapearRol(String.valueOf(fila[11])), aInstante(fila[12]), null,
                fila[13] == null ? null : new RolPersonalizadoAsignado(aUuid(fila[13]), String.valueOf(fila[14])),
                fila[15] == null ? null : Formacion.desde(String.valueOf(fila[15])), duracion,
                formacionesDe(fila[17]));
    }

    /** `string_agg` de los códigos de las formaciones asignadas al personal ('DIPLOMADO,ESCUELA'), o NULL si no tiene. */
    private static List<Formacion> formacionesDe(Object agregado) {
        if (agregado == null) {
            return List.of();
        }
        return java.util.Arrays.stream(String.valueOf(agregado).split(",")).map(Formacion::desde).toList();
    }

    /**
     * String.valueOf(...) para `rol`/`estado`/`fase` (tipos ENUM nativos de Postgres,
     * pueden llegar como String o PGobject segun la ruta de Hibernate/pgjdbc — mismo
     * criterio ya verificado por `rocks`/`phasecontracts` contra Postgres real).
     */
    private ParticipacionPrograma aResumen(UserId usuarioId, Object[] fila) {
        boolean inscrito = Boolean.TRUE.equals(fila[0]);
        LocalDate fechaInicio = inscrito ? aLocalDate(fila[2]) : null;
        ZoneId zona = aZona(fila[3]);
        UUID celulaId = fila[4] == null ? null : aUuid(fila[4]);
        UserId mentorId = fila[5] == null ? null : UserId.of(aUuid(fila[5]));
        UserRole rol = mapearRol(String.valueOf(fila[6]));
        boolean suspendido = "SUSPENDIDO".equals(String.valueOf(fila[7]));
        int duracion = ((Number) fila[11]).intValue();
        int diaPrograma = diaVigente((Number) fila[1], fechaInicio, zona, fila[8], (Number) fila[9], duracion);
        // fila[8] es programa_activado_en: NULL = aprobado pero sin Terminos firmados.
        boolean activado = inscrito && fila[8] != null;
        return new ParticipacionPrograma(usuarioId, inscrito, diaPrograma, fechaInicio, zona,
                FasePrograma.paraDiaPrograma(diaPrograma, duracion), celulaId, mentorId, rol, suspendido, activado,
                Formacion.desde(String.valueOf(fila[10])), duracion,
                activado ? terminoEl(fechaInicio, zona, (Number) fila[9], duracion) : null);
    }

    /** Spec 065: el último día del programa (inicio + duración + ajuste − 1) si ya quedó atrás en la zona de la persona. */
    private LocalDate terminoEl(LocalDate fechaInicio, ZoneId zona, Number diasAjuste, int duracion) {
        if (fechaInicio == null) {
            return null;
        }
        LocalDate ultimo = fechaInicio.plusDays(duracion + diasAjuste.longValue() - 1);
        return clock.now().atZone(zona).toLocalDate().isAfter(ultimo) ? ultimo : null;
    }

    /**
     * <b>El dia de programa que se DEVUELVE, derivado de las fechas</b> (A-1, 2026-09-08).
     *
     * <p>Antes esta proyeccion devolvia {@code participantes_programa.dia_programa} crudo, y esa
     * columna la escribe UNICAMENTE {@code AvanzarDiaProgramaScheduler}. V20 hizo el dia derivado
     * "en el dominio", pero el camino de lectura —{@code GET /api/v1/home}, el panel admin y los
     * 7 modulos que consumen {@code ParticipacionProgramaFinder}— seguia leyendo lo ultimo que
     * alguien hubiera guardado. Efecto real (E-91 otra vez, por otra puerta): si el backend no
     * estuvo arriba en el minuto :05 de la hora que cruza la medianoche del participante, la app
     * muestra <b>dia 0</b> todo el dia aunque el dominio sepa que va por el 2. Derivar aca lo
     * vuelve independiente de que el barrido haya corrido.
     *
     * <p><b>Cuando NO se deriva</b>: mientras el reloj no arranco (sin {@code programa_activado_en},
     * o con {@code fecha_inicio} en el futuro) manda la columna, no un 0. Es la misma distincion
     * que hace {@code ParticipacionPrograma.sincronizarDiaDelPrograma}: un participante
     * pre-activacion conserva el dia que un ADMIN le haya fijado a mano.
     *
     * <p>La cuenta NO se copia aca: la hace {@code ParticipacionPrograma.diaProgramaDerivado},
     * el mismo metodo que usa el barrido.
     */
    private int diaVigente(Number diaAlmacenado, LocalDate fechaInicio, ZoneId zona, Object programaActivadoEn,
                           Number diasAjuste, int duracionDias) {
        int almacenado = diaAlmacenado == null ? 0 : diaAlmacenado.intValue();
        if (programaActivadoEn == null || fechaInicio == null) {
            return almacenado;
        }
        LocalDate hoyEnSuZona = clock.now().atZone(zona).toLocalDate();
        if (fechaInicio.isAfter(hoyEnSuZona)) {
            return almacenado;
        }
        return com.renaser.os.users.domain.model.participante.ParticipacionPrograma.diaProgramaDerivado(
                fechaInicio, hoyEnSuZona, diasAjuste == null ? 0 : diasAjuste.intValue(), true, duracionDias);
    }

    /** `timezone` es NULL para quien no tiene fila de programa: mismo default que la columna. */
    private static ZoneId aZona(Object valor) {
        return valor == null ? ZONA_POR_DEFECTO : ZoneId.of(String.valueOf(valor));
    }

    private static LocalDate aLocalDate(Object valor) {
        if (valor == null) {
            return null;
        }
        if (valor instanceof LocalDate localDate) {
            return localDate;
        }
        if (valor instanceof Date sqlDate) {
            return sqlDate.toLocalDate();
        }
        return LocalDate.parse(String.valueOf(valor));
    }

    /** {@code timestamptz} nativo: segun la ruta de pgjdbc llega como Instant, OffsetDateTime o Timestamp. */
    private static java.time.Instant aInstante(Object valor) {
        if (valor == null) {
            return null;
        }
        if (valor instanceof java.time.Instant instante) {
            return instante;
        }
        if (valor instanceof java.time.OffsetDateTime conZona) {
            return conZona.toInstant();
        }
        if (valor instanceof java.sql.Timestamp timestamp) {
            return timestamp.toInstant();
        }
        return java.time.OffsetDateTime.parse(String.valueOf(valor)).toInstant();
    }

    private static UUID aUuid(Object valor) {
        if (valor instanceof UUID uuid) {
            return uuid;
        }
        return UUID.fromString(String.valueOf(valor));
    }

    /** Espejo de FaseProgramaJpa (este mismo paquete). */

    /** Espejo de `users/infrastructure/adapter/out/persistence/user/RolUsuarioJpa.java`. */
    private static UserRole mapearRol(String rolCrudo) {
        return switch (rolCrudo) {
            case "ALQUIMISTA" -> UserRole.ALCHEMIST;
            case "ADMIN" -> UserRole.ADMIN;
            case "LIDER_MENTORES" -> UserRole.MENTOR_LEAD;
            case "MENTOR" -> UserRole.MENTOR;
            case "GUIA_APRENDIZ" -> UserRole.TRAINEE_GUIDE;
            case "APRENDIZ" -> UserRole.TRAINEE;
            case "SOPORTE_TI" -> UserRole.IT_SUPPORT;
            default -> throw new IllegalStateException("Rol de usuario desconocido: " + rolCrudo);
        };
    }
}
