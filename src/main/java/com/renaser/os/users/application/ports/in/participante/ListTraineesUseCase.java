package com.renaser.os.users.application.ports.in.participante;

import com.renaser.os.shared.domain.DuracionDelPrograma;
import com.renaser.os.shared.domain.Formacion;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.FasePrograma;
import com.renaser.os.users.api.RolPersonalizadoAsignado;
import com.renaser.os.users.api.UserRole;
import com.renaser.os.users.api.UserStatus;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Panel admin de personas (gap #7 de docs/historial/PLAN_INTEGRACION_FRONTEND.md): listado paginado.
 *
 * <p><b>Corregido 2026-09-16 (D-138).</b> Aca decia "panel admin de aprendices", y era literal: el
 * listado filtraba {@code u.rol = 'APRENDIZ'} y las 7 cuentas de staff no aparecian nunca. Ahora
 * trae TODOS los roles, cada fila con el suyo. El nombre de los metodos sigue diciendo
 * "trainees"/"aprendices" porque es el contrato HTTP ya publicado
 * ({@code GET /api/v1/admin/trainees}) y renombrarlo seria romper al cliente por prolijidad.
 */
public interface ListTraineesUseCase {

    PaginaTrainees listar(ListTraineesCommand command);

    /**
     * @param busqueda     nombre o correo, resuelto EN LA BASE. {@code null} = sin recorte.
     * @param soloSinGrupo la cola operativa de la pantalla de resumen: a quien hay que ubicar.
     *                     <b>Sigue siendo solo de APRENDICES</b> aunque el listado ya traiga todos
     *                     los roles (D-138): a un miembro de staff no se le puede asignar celula,
     *                     asi que contarlo aca lo dejaria en una cola de la que nada lo saca.
     * @param rol          {@code null} = todas las cuentas; si viene, solo las de ese rol (E-605).
     * @param formacion    {@code null} = «Todas» (el valor por defecto del filtro «Formación» de Administración, spec 022); si viene, solo las
     *                     personas de esa formación: los aprendices que la cursan y el personal que la tiene asignada.
     * @param soloActivas  {@code true} = solo las cuentas ACTIVAS: sin las solicitudes que esperan aprobación (creadas como INACTIVAS) ni las
     *                     suspendidas. Es lo que pide «Asignar a varias personas» (Fichas, spec 026: quien ya está dentro). {@code false} = todas (D-138).
     */
    record ListTraineesCommand(UserId actorId, int page, int size, String busqueda, boolean soloSinGrupo,
                               UserRole rol, Formacion formacion, boolean soloActivas) {

        /** Sin filtro de estado: todas las cuentas, que es lo que ve «Personas» (D-138). */
        public ListTraineesCommand(UserId actorId, int page, int size, String busqueda, boolean soloSinGrupo,
                                   UserRole rol, Formacion formacion) {
            this(actorId, page, size, busqueda, soloSinGrupo, rol, formacion, false);
        }

        /** Sin filtro de formación (firma anterior a la spec 022): todas las formaciones, que es lo que ve Administración. */
        public ListTraineesCommand(UserId actorId, int page, int size, String busqueda, boolean soloSinGrupo, UserRole rol) {
            this(actorId, page, size, busqueda, soloSinGrupo, rol, null);
        }

        /** Sobrecarga previa al SDD 003: listado completo, sin filtros. */
        public ListTraineesCommand(UserId actorId, int page, int size) {
            this(actorId, page, size, null, false, null);
        }

        /** Sin filtro de rol ({@code rol} = null): todas las cuentas (D-138). */
        public ListTraineesCommand(UserId actorId, int page, int size, String busqueda, boolean soloSinGrupo) {
            this(actorId, page, size, busqueda, soloSinGrupo, null);
        }

        public ListTraineesCommand {
            Objects.requireNonNull(actorId, "actorId es obligatorio");
            if (page < 0) {
                throw new IllegalArgumentException("page no puede ser negativo");
            }
            if (size <= 0 || size > 200) {
                throw new IllegalArgumentException("size debe estar entre 1 y 200");
            }
        }
    }

    record PaginaTrainees(List<ResumenTraineeAdmin> contenido, long total, int page, int size) {
    }

    /**
     * Vive aca (ports.in) y no en el puerto de salida que lo produce
     * ({@code ConsultarResumenParticipacionPort}) para que el controller pueda mapearlo sin
     * importar `ports.out` — ArchitectureTest.controllersDoNotTouchPersistence lo exige
     * (CLAUDE.MD sec. 5.4.6). El puerto de salida importa este tipo, no al reves: esa
     * direccion (out -> in) no tiene ninguna regla que la prohiba.
     *
     * @param rol el rol de la persona, <b>dato y no deduccion</b> (D-138). Mientras la lista fue
     *            solo de aprendices, el rol se inferia de "en que listado aparecio"; con los cinco
     *            roles mezclados esa inferencia ya no existe. Se agrego <b>al final</b> para no
     *            mover los parametros que ya usaba el adaptador.
     * @param rolPersonalizado el rol personalizado vigente (spec 002, fase 2; D-272), o {@code null}. Al final, como
     *                         {@code rol}, y con los constructores de antes intactos.
     * @param whatsapp el WhatsApp de la Ficha Inicial, tal como se guardó («+51 987654321»), o {@code null} si la persona no lo
     *                 tiene (D-320). Lo pone el servicio que arma la página, con UNA consulta para todas las filas, no la consulta
     *                 del padrón. Va al final y los constructores de antes quedan intactos.
     */
    record ResumenTraineeAdmin(UserId id, String fullName, String email, UserStatus status, int diaPrograma,
                                FasePrograma fase, UUID celulaId, UserId mentorId, UserRole rol,
                                java.time.Instant cerradaEn, java.time.Instant seBorraEl,
                                RolPersonalizadoAsignado rolPersonalizado, Formacion formacion, int duracionDias,
                                List<Formacion> formacionesDelPersonal, String whatsapp) {

        /** Sin WhatsApp (firma anterior a D-320): lo que arma el padrón; el WhatsApp se suma después, por {@link #conWhatsapp}. */
        public ResumenTraineeAdmin(UserId id, String fullName, String email, UserStatus status, int diaPrograma,
                                   FasePrograma fase, UUID celulaId, UserId mentorId, UserRole rol,
                                   java.time.Instant cerradaEn, java.time.Instant seBorraEl,
                                   RolPersonalizadoAsignado rolPersonalizado, Formacion formacion, int duracionDias,
                                   List<Formacion> formacionesDelPersonal) {
            this(id, fullName, email, status, diaPrograma, fase, celulaId, mentorId, rol, cerradaEn, seBorraEl,
                    rolPersonalizado, formacion, duracionDias, formacionesDelPersonal, null);
        }

        /** Firma de antes de las formaciones (D-272): la Escuela, 90 días y sin formaciones de personal. */
        public ResumenTraineeAdmin(UserId id, String fullName, String email, UserStatus status, int diaPrograma,
                                   FasePrograma fase, UUID celulaId, UserId mentorId, UserRole rol,
                                   java.time.Instant cerradaEn, java.time.Instant seBorraEl,
                                   RolPersonalizadoAsignado rolPersonalizado) {
            this(id, fullName, email, status, diaPrograma, fase, celulaId, mentorId, rol, cerradaEn, seBorraEl,
                    rolPersonalizado, Formacion.POR_DEFECTO, DuracionDelPrograma.POR_DEFECTO, List.of());
        }

        /** Sin rol personalizado (firma anterior a D-272). */
        public ResumenTraineeAdmin(UserId id, String fullName, String email, UserStatus status, int diaPrograma,
                                   FasePrograma fase, UUID celulaId, UserId mentorId, UserRole rol,
                                   java.time.Instant cerradaEn, java.time.Instant seBorraEl) {
            this(id, fullName, email, status, diaPrograma, fase, celulaId, mentorId, rol, cerradaEn, seBorraEl, null);
        }

        /** Sin cierre (firma anterior a D-243). */
        public ResumenTraineeAdmin(UserId id, String fullName, String email, UserStatus status, int diaPrograma,
                                   FasePrograma fase, UUID celulaId, UserId mentorId, UserRole rol) {
            this(id, fullName, email, status, diaPrograma, fase, celulaId, mentorId, rol, null, null, null);
        }

        /** La fecha en que se borra, si la persona cerro su cuenta (D-243). */
        public ResumenTraineeAdmin conBorradoProgramado(com.renaser.os.users.domain.model.user.PlazoDeGracia plazo) {
            return new ResumenTraineeAdmin(id, fullName, email, status, diaPrograma, fase, celulaId, mentorId, rol,
                    cerradaEn, plazo.seBorraEl(cerradaEn), rolPersonalizado, formacion, duracionDias, formacionesDelPersonal,
                    whatsapp);
        }

        /** El mismo resumen con el WhatsApp de la persona ({@code null} = no lo tiene). */
        public ResumenTraineeAdmin conWhatsapp(String whatsapp) {
            return new ResumenTraineeAdmin(id, fullName, email, status, diaPrograma, fase, celulaId, mentorId, rol,
                    cerradaEn, seBorraEl, rolPersonalizado, formacion, duracionDias, formacionesDelPersonal, whatsapp);
        }
    }
}
