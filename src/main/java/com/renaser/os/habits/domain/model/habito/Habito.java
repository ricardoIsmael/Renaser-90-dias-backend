package com.renaser.os.habits.domain.model.habito;

import com.renaser.os.shared.domain.Formacion;
import com.renaser.os.shared.domain.ObjetoDeOtraFormacionException;
import com.renaser.os.shared.domain.UserId;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.experimental.Accessors;

import java.time.Instant;
import java.util.Objects;

/**
 * Catalogo (SISTEMA) o habito propio de un participante (PERSONAL) — unifica
 * `habits`+`personal_habits` del repo viejo (P-12, tabla `habitos`).
 *
 * <p>Simplificacion deliberada de esta primera version (ver docs/MODULO_HABITS.md
 * "que quedo simplificado"): no incluye el escalonamiento de horarios
 * (`habitStaggering.ts`/`staggerService.ts`, ~1470 lineas del repo viejo) ni el
 * renombre de claves del catalogo (`renameableKeys.ts`) como comportamiento
 * embebido en este agregado — esas reglas viven, simplificadas, en
 * `desbloqueos_habito`/`renombres_habito` a traves de los casos de uso
 * correspondientes, sin el algoritmo completo de relleno por lotes.
 */
@Getter
@Accessors(fluent = true)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@EqualsAndHashCode(of = "id")
public final class Habito {

    private final HabitoId id;
    private final AmbitoHabito ambito;
    private final UserId participanteId; // null si ambito == SISTEMA
    /** Spec 023: la formacion dueña de un habito del catalogo. {@code null} en uno PERSONAL, que sigue a su dueño. */
    private final Formacion formacion;
    private String titulo;
    private String descripcion;
    private final TipoHabito tipo;
    private String categoriaClave;
    private String iconoClave;
    private String claveSistema; // null si ambito == PERSONAL
    private ExigenciaEvidencia exigenciaEvidencia;
    private boolean esOpcional;
    private boolean obligatorioEnIntoxicacion;
    private final boolean desactivable; // false SOLO en los 4 habitos que el aprendiz no puede sacar de su plan
    private boolean eleccionDiaSemanal;
    private Integer horasExtraEvidencia; // null = usar el default global (VentanaEntrega)
    private Integer diaLimiteEdicionLibre; // null = usar el default global FREE_SCHEDULE_EDITS_UNTIL_DAY=7 (hueco #12)
    private PlantillaHabitoPersonal plantillaClave; // solo PERSONAL
    private String etiquetaMeta; // solo PERSONAL
    private boolean activo;
    private final Instant creadoEn;
    private Instant actualizadoEn;

    /**
     * El {@code id} entra por parametro, no se genera aca: la identidad viene del puerto
     * {@code IdGenerator} que inyecta el caso de uso. Asi la factoria es referencialmente
     * transparente y un test puede fijar el id que espera, en vez de tener que caer a
     * {@link #rehydrate} para lograrlo.
     */
    public static Habito crearDeSistema(HabitoId id, String titulo, TipoHabito tipo, String categoriaClave,
                                         ExigenciaEvidencia exigenciaEvidencia, Instant ahora) {
        Objects.requireNonNull(id, "id es obligatorio");
        return new Habito(id, AmbitoHabito.SISTEMA, null, Formacion.POR_DEFECTO, requireTitulo(titulo), null, tipo,
                requireCategoria(categoriaClave), null, null, exigenciaEvidencia, false, false, true, false, null,
                null, null, null, true, ahora, ahora);
    }

    /**
     * Alta desde el panel admin (hueco #11, docs/historial/PLAN_INTEGRACION_FRONTEND.md #11):
     * variante de {@link #crearDeSistema(HabitoId, String, TipoHabito, String, ExigenciaEvidencia, Instant)}
     * que además fija descripcion/opcionalidad desde el alta, en vez de dejarlas en su
     * default y forzar un segundo PATCH. {@code claveSistema} queda null a proposito — el
     * panel admin no crea claves funcionales (esas las siembra la migracion baseline).
     *
     * <p>El {@code id} entra por parametro: lo genera el caso de uso con el puerto
     * {@code IdGenerator} ({@code HabitoAdminService.crear}).
     */
    public static Habito crearDeSistema(HabitoId id, String titulo, TipoHabito tipo, DetallesHabito detalles,
                                         Instant ahora) {
        return crearDeSistema(id, Formacion.POR_DEFECTO, titulo, tipo, detalles, ahora);
    }

    /**
     * Spec 023: el alta desde el panel dentro de una formacion concreta. La categoria de {@code detalles} tiene que ser de esa
     * misma formacion; lo comprueba el servicio (necesita leer la categoria) y lo impone la llave compuesta de la base.
     */
    public static Habito crearDeSistema(HabitoId id, Formacion formacion, String titulo, TipoHabito tipo,
                                         DetallesHabito detalles, Instant ahora) {
        Objects.requireNonNull(id, "id es obligatorio");
        Objects.requireNonNull(formacion, "formacion es obligatoria para un habito del catalogo");
        Objects.requireNonNull(detalles, "detalles es obligatorio");
        Objects.requireNonNull(tipo, "tipo es obligatorio");
        return new Habito(id, AmbitoHabito.SISTEMA, null, formacion, requireTitulo(titulo), detalles.descripcion(),
                tipo, requireCategoria(detalles.categoriaClave()), null, null, detalles.exigenciaEvidencia(),
                detalles.esOpcional(), detalles.obligatorioEnIntoxicacion(), true, false, null, null, null, null,
                true, ahora, ahora);
    }

    /**
     * Spec 023, «Copiar a otra formacion»: el mismo habito en otra formacion y en una categoria de esa formacion, ya INDEPENDIENTE (otro
     * id, sin ningun vinculo con el original). Conserva todo lo que lo define —titulo, descripcion, tipo, evidencia, opcionalidad,
     * {@code claveSistema} (para que su flujo propio funcione igual), icono, ventana de entrega— y nace activo solo si el original lo estaba.
     */
    public Habito copiarA(HabitoId idNuevo, Formacion destino, String categoriaDestino, Instant ahora) {
        Objects.requireNonNull(idNuevo, "idNuevo es obligatorio");
        Objects.requireNonNull(destino, "destino es obligatorio");
        if (!esDeSistema()) {
            throw new IllegalStateException("Solo se copia un hábito del catálogo");
        }
        return new Habito(idNuevo, AmbitoHabito.SISTEMA, null, destino, titulo, descripcion, tipo,
                requireCategoria(categoriaDestino), iconoClave, claveSistema, exigenciaEvidencia, esOpcional,
                obligatorioEnIntoxicacion, desactivable, eleccionDiaSemanal, horasExtraEvidencia,
                diaLimiteEdicionLibre, null, null, activo, ahora, ahora);
    }

    /** El {@code id} entra por parametro: lo genera el caso de uso con el puerto {@code IdGenerator}. */
    /** Firma historica: un habito propio sin icono elegido cae en el de su categoria. */
    public static Habito crearPersonal(HabitoId id, UserId participanteId, String titulo, TipoHabito tipo,
                                        String categoriaClave, PlantillaHabitoPersonal plantilla, String etiquetaMeta,
                                        Instant ahora) {
        return crearPersonal(id, participanteId, titulo, tipo, categoriaClave, plantilla, etiquetaMeta, null, ahora);
    }

    /**
     * Con icono elegido por el aprendiz (2026-09-07). `icono_clave` existe en la tabla desde el
     * baseline y el alta personal nunca la escribia: los habitos propios nacian sin icono y el
     * movil les ponia el de la categoria, o sea el mismo para todos los de una dimension.
     */
    public static Habito crearPersonal(HabitoId id, UserId participanteId, String titulo, TipoHabito tipo,
                                        String categoriaClave, PlantillaHabitoPersonal plantilla, String etiquetaMeta,
                                        String iconoClave, Instant ahora) {
        Objects.requireNonNull(id, "id es obligatorio");
        Objects.requireNonNull(participanteId, "participanteId es obligatorio para un habito PERSONAL");
        // desactivable = true: un habito propio SIEMPRE lo puede quitar su dueno. Los unicos no
        // desactivables son los cuatro del catalogo que marca V18__habitos_desactivable.sql.
        // diaLimiteEdicionLibre = null: no aplica a un habito personal (es del catalogo de sistema).
        return new Habito(id, AmbitoHabito.PERSONAL, participanteId, null, requireTitulo(titulo), null, tipo,
                requireCategoria(categoriaClave), iconoClave, null, ExigenciaEvidencia.OPCIONAL, false, false, true,
                false, null, null, plantilla, etiquetaMeta, true, ahora, ahora);
    }

    /**
     * Firma de antes de las formaciones (spec 023): un habito del catalogo sin dato es de la Escuela y uno propio no es de ninguna. La
     * conservan las pruebas y los llamadores que no necesitan decir una formacion.
     */
    public static Habito rehydrate(HabitoId id, AmbitoHabito ambito, UserId participanteId, String titulo,
                                    String descripcion, TipoHabito tipo, String categoriaClave, String iconoClave,
                                    String claveSistema, ExigenciaEvidencia exigenciaEvidencia, boolean esOpcional,
                                    boolean obligatorioEnIntoxicacion, boolean desactivable, boolean eleccionDiaSemanal,
                                    Integer horasExtraEvidencia, Integer diaLimiteEdicionLibre,
                                    PlantillaHabitoPersonal plantillaClave, String etiquetaMeta, boolean activo,
                                    Instant creadoEn, Instant actualizadoEn) {
        Formacion formacion = ambito == AmbitoHabito.SISTEMA ? Formacion.POR_DEFECTO : null;
        return rehydrate(id, ambito, participanteId, formacion, titulo, descripcion, tipo, categoriaClave, iconoClave,
                claveSistema, exigenciaEvidencia, esOpcional, obligatorioEnIntoxicacion, desactivable,
                eleccionDiaSemanal, horasExtraEvidencia, diaLimiteEdicionLibre, plantillaClave, etiquetaMeta, activo,
                creadoEn, actualizadoEn);
    }

    /** Solo para el adaptador de persistencia. */
    public static Habito rehydrate(HabitoId id, AmbitoHabito ambito, UserId participanteId, Formacion formacion,
                                    String titulo, String descripcion, TipoHabito tipo, String categoriaClave,
                                    String iconoClave, String claveSistema, ExigenciaEvidencia exigenciaEvidencia,
                                    boolean esOpcional, boolean obligatorioEnIntoxicacion, boolean desactivable,
                                    boolean eleccionDiaSemanal, Integer horasExtraEvidencia,
                                    Integer diaLimiteEdicionLibre, PlantillaHabitoPersonal plantillaClave,
                                    String etiquetaMeta, boolean activo, Instant creadoEn, Instant actualizadoEn) {
        return new Habito(id, ambito, participanteId, formacion, titulo, descripcion, tipo, categoriaClave, iconoClave,
                claveSistema, exigenciaEvidencia, esOpcional, obligatorioEnIntoxicacion, desactivable,
                eleccionDiaSemanal, horasExtraEvidencia, diaLimiteEdicionLibre, plantillaClave, etiquetaMeta, activo,
                creadoEn, actualizadoEn);
    }

    public void renombrar(String nuevoTitulo, Instant ahora) {
        this.titulo = requireTitulo(nuevoTitulo);
        this.actualizadoEn = ahora;
    }

    public void desactivar(Instant ahora) {
        this.activo = false;
        this.actualizadoEn = ahora;
    }

    /** Reactiva un habito de catalogo dado de baja logica (panel admin). */
    public void activar(Instant ahora) {
        this.activo = true;
        this.actualizadoEn = ahora;
    }

    /**
     * Edicion administrativa (panel admin, hueco #11). Deliberadamente NO toca:
     * <ul>
     *   <li>{@code titulo} — tiene su propio metodo ({@link #renombrar}), con su propia
     *       validacion de "obligatorio y recortado".</li>
     *   <li>{@code ambito}/{@code participanteId} — identidad del agregado, no se
     *       reasignan jamas.</li>
     *   <li>{@code claveSistema} — clave funcional estable que {@code SelectorHabito.PorClaveSistema}
     *       usa para resolver politicas (ej. {@code PASTILLA_RENACER}); cambiarla en caliente
     *       deja politicas ya indexadas apuntando a un habito distinto sin que nadie lo note.</li>
     *   <li>{@code tipo} — {@code SelectorHabito.PorTipo} lo usa para reglas estructurales
     *       (ej. BLOQUEO = Santuario) y el flujo de un {@code registro_habito} ya generado
     *       asume el tipo que tenia el habito al crearse (Santuario vs completar directo).
     *       Reclasificar un CHECKBOX en BLOQUEO (o viceversa) despues de que ya existan
     *       tracks es un cambio de regla de negocio no confirmado — no se implementa.</li>
     * </ul>
     */
    public void actualizarDetalles(DetallesHabito detalles, Instant ahora) {
        Objects.requireNonNull(detalles, "detalles es obligatorio");
        this.descripcion = detalles.descripcion();
        this.categoriaClave = requireCategoria(detalles.categoriaClave());
        this.exigenciaEvidencia = detalles.exigenciaEvidencia();
        this.esOpcional = detalles.esOpcional();
        this.obligatorioEnIntoxicacion = detalles.obligatorioEnIntoxicacion();
        this.actualizadoEn = ahora;
    }

    public boolean esDeSistema() {
        return ambito == AmbitoHabito.SISTEMA;
    }

    /**
     * Spec 023: si este habito del catalogo es de esa formacion. Un habito PERSONAL no es de ninguna: no pasa por aqui (sigue a su dueño).
     */
    public boolean esDeFormacion(Formacion otra) {
        return formacion != null && formacion == otra;
    }

    /**
     * Un habito PERSONAL cuyo dueno es este participante. Falso para el catalogo SISTEMA, que no
     * tiene dueno, y falso para el habito personal de OTRO aprendiz.
     *
     * <p>Existe porque "es mio" es la pregunta que decide si un habito puede entrar en el plan de
     * alguien ({@code DesbloqueoHabitoService.elegir}), y resolverla desde afuera obligaba a
     * comparar {@code participanteId()} contra null a mano en cada llamador.
     */
    public boolean esPersonalDe(UserId participanteId) {
        return ambito == AmbitoHabito.PERSONAL && Objects.equals(this.participanteId, participanteId);
    }

    /**
     * Spec 023, FR-028: pedir por id un habito del catalogo de OTRA formacion responde exactamente lo mismo que un id inexistente (404, sin
     * pista de que existe). Un habito PERSONAL no es de ninguna formacion: de quien es lo decide {@link #esPersonalDe}.
     *
     * @throws ObjetoDeOtraFormacionException si es del catalogo y no es de {@code formacionDeLaPersona}
     */
    public void exigirQueSeaVisibleEn(Formacion formacionDeLaPersona) {
        if (esDeSistema() && !esDeFormacion(formacionDeLaPersona)) {
            throw new ObjetoDeOtraFormacionException();
        }
    }

    public boolean esBloqueo() {
        return tipo == TipoHabito.BLOQUEO;
    }

    /**
     * Si este habito es opcional el dia {@code diaPrograma} del programa (D-169): lo es si el
     * catalogo lo marca opcional, o si ese dia cae en un {@link CicloIntoxicacion} y el habito no
     * es de los que siguen exigibles en esos dias ({@code obligatorio_en_intoxicacion}; en el
     * catalogo, solo POST DIARIO EN COMUNIDAD, V4).
     *
     * <p>La intoxicacion solo afloja: un habito que el catalogo ya marca opcional sigue opcional
     * aunque tenga la bandera. La especificacion describe la bandera como la EXCEPCION a "todos se
     * vuelven opcionales", no como una obligacion nueva (pregunta abierta en D-169).
     *
     * <p>Es lo que {@code RegistroService} copia en {@code registros_habito.es_opcional} al
     * generar el dia, y de ahi lo leen el semaforo, el ranking y el seguimiento del mentor.
     */
    public boolean esOpcionalEnDia(int diaPrograma) {
        if (esOpcional) {
            return true;
        }
        return CicloIntoxicacion.esDiaDeIntoxicacion(diaPrograma) && !obligatorioEnIntoxicacion;
    }

    private static String requireTitulo(String titulo) {
        if (titulo == null || titulo.isBlank()) {
            throw new IllegalArgumentException("El título del hábito es obligatorio");
        }
        return titulo.trim();
    }

    private static String requireCategoria(String categoriaClave) {
        if (categoriaClave == null || categoriaClave.isBlank()) {
            throw new IllegalArgumentException("La categoría del hábito es obligatoria");
        }
        return categoriaClave.trim().toUpperCase();
    }

    @Override
    public String toString() {
        return "Habito[" + id + ", " + ambito + ", " + tipo + "]";
    }
}
