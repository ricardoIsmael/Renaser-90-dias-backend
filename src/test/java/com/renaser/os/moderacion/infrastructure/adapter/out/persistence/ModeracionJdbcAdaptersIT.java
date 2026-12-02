package com.renaser.os.moderacion.infrastructure.adapter.out.persistence;

import com.renaser.os.TestcontainersConfiguration;
import com.renaser.os.moderacion.application.ports.out.BloqueosPort;
import com.renaser.os.moderacion.application.ports.out.DenunciasPort;
import com.renaser.os.moderacion.application.ports.out.DenunciasPort.CasoDeDenuncia;
import com.renaser.os.moderacion.application.ports.out.DenunciasPort.FiltroDeBandeja;
import com.renaser.os.moderacion.application.ports.out.DenunciasPort.NuevaDenuncia;
import com.renaser.os.moderacion.application.ports.out.DenunciasPort.ResultadoDelRegistro;
import com.renaser.os.moderacion.application.ports.out.NormasAceptadasPort;
import com.renaser.os.moderacion.domain.model.AccionDeResolucion;
import com.renaser.os.moderacion.domain.model.ContextoDeMensaje;
import com.renaser.os.moderacion.domain.model.MotivoDeDenuncia;
import com.renaser.os.moderacion.domain.model.TipoDeBloqueo;
import com.renaser.os.moderacion.domain.model.TipoDeObjetoDenunciado;
import com.renaser.os.shared.domain.UserId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Los adaptadores de persistencia de la spec 061 contra Postgres real (V201). Corre en una transacción que se deshace. Lo que prueba es lo que solo la base
 * decide: un solo caso abierto por objeto, una denuncia por persona y caso, y que el motivo y el contexto se lean tal como se escribieron.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class ModeracionJdbcAdaptersIT {

    private static final Instant AHORA = Instant.parse("2026-11-30T01:25:00Z");

    @Autowired
    private DenunciasPort denuncias;
    @Autowired
    private BloqueosPort bloqueos;
    @Autowired
    private NormasAceptadasPort normas;
    @Autowired
    private JdbcClient jdbc;

    private UserId autor;
    private UserId ana;
    private UserId beto;
    private UserId admin;
    private final UUID publicacion = UUID.randomUUID();

    @BeforeEach
    void preparar() {
        autor = persona();
        ana = persona();
        beto = persona();
        admin = persona();
    }

    private UserId persona() {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO renaser.usuarios (id, email, nombre_completo, rol, estado) VALUES (:id, :email, 'Fixture moderacion', 'APRENDIZ', 'ACTIVO')")
                .param("id", id).param("email", id + "@renaser.test").update();
        return UserId.of(id);
    }

    private NuevaDenuncia denuncia(UserId quien, MotivoDeDenuncia motivo, int peso) {
        return new NuevaDenuncia(UUID.randomUUID(), UUID.randomUUID(), quien, TipoDeObjetoDenunciado.MENSAJE, publicacion, UUID.randomUUID(), autor, "ESCUELA",
                "texto copiado", null, List.of(new ContextoDeMensaje("anterior", "TEXTO", true, AHORA)), motivo, "detalle de " + quien.value(), peso,
                motivo.esDeAltaPrioridad() ? 0 : 1, AHORA, AHORA.plus(motivo.esDePlazoCorto() ? Duration.ofHours(12) : Duration.ofHours(24)));
    }

    // spec 061 FR-005, FR-004
    @Test
    @DisplayName("dos denuncias sobre lo mismo forman un solo caso; la misma persona dos veces no suma; el contador cuenta personas")
    void unSoloCaso() {
        ResultadoDelRegistro primera = denuncias.registrar(denuncia(ana, MotivoDeDenuncia.ACOSO, 1));
        ResultadoDelRegistro segunda = denuncias.registrar(denuncia(beto, MotivoDeDenuncia.SPAM, 1));
        ResultadoDelRegistro repetida = denuncias.registrar(denuncia(ana, MotivoDeDenuncia.ACOSO, 1));

        assertThat(primera.casoNuevo()).isTrue();
        assertThat(primera.denunciaNueva()).isTrue();
        assertThat(segunda.denunciaId()).isEqualTo(primera.denunciaId());
        assertThat(segunda.casoNuevo()).isFalse();
        assertThat(segunda.denunciaNueva()).isTrue();
        assertThat(repetida.denunciaNueva()).isFalse();
        assertThat(denuncias.personasConPeso(primera.denunciaId())).isEqualTo(2);
        assertThat(denuncias.porId(primera.denunciaId()).orElseThrow().personas()).isEqualTo(2);
        assertThat(denuncias.yaDenuncio(ana, TipoDeObjetoDenunciado.MENSAJE, publicacion)).isTrue();
        assertThat(denuncias.yaDenuncio(admin, TipoDeObjetoDenunciado.MENSAJE, publicacion)).isFalse();
    }

    // spec 061 FR-006
    @Test
    @DisplayName("lo que se escribe se lee: la copia del texto, el contexto y los motivos con su cantidad")
    void loQueSeEscribeSeLee() {
        ResultadoDelRegistro registro = denuncias.registrar(denuncia(ana, MotivoDeDenuncia.ACOSO, 1));
        denuncias.registrar(denuncia(beto, MotivoDeDenuncia.ACOSO, 1));

        CasoDeDenuncia caso = denuncias.porId(registro.denunciaId()).orElseThrow();

        assertThat(caso.copiaTexto()).isEqualTo("texto copiado");
        assertThat(caso.copiaContexto()).containsExactly(new ContextoDeMensaje("anterior", "TEXTO", true, AHORA));
        assertThat(caso.autorDelObjetivo()).isEqualTo(autor);
        assertThat(denuncias.motivosConCantidad(registro.denunciaId())).hasSize(1);
        assertThat(denuncias.motivosConCantidad(registro.denunciaId()).get(0).cantidad()).isEqualTo(2);
        assertThat(denuncias.detallesDe(registro.denunciaId())).hasSize(2);
    }

    // spec 061 FR-015, FR-018
    @Test
    @DisplayName("un motivo de plazo corto baja el plazo y la prioridad del caso ya abierto")
    void prioridadYPlazoBajan() {
        ResultadoDelRegistro registro = denuncias.registrar(denuncia(ana, MotivoDeDenuncia.SPAM, 1));
        denuncias.registrar(denuncia(beto, MotivoDeDenuncia.MENOR_DE_EDAD, 1));

        CasoDeDenuncia caso = denuncias.porId(registro.denunciaId()).orElseThrow();

        assertThat(caso.prioridad()).isZero();
        assertThat(caso.venceEn()).isEqualTo(AHORA.plus(Duration.ofHours(12)));
    }

    // spec 061 FR-017, SC-002
    @Test
    @DisplayName("la bandeja no trae los casos del propio denunciado ni los que denunció quien mira, y nunca expone denunciantes")
    void bandejaSinLoPropio() {
        denuncias.registrar(denuncia(ana, MotivoDeDenuncia.ACOSO, 1));

        FiltroDeBandeja abiertas = new FiltroDeBandeja(true, null);

        assertThat(denuncias.bandeja(abiertas, admin, 0, 30)).hasSize(1);
        assertThat(denuncias.bandeja(abiertas, ana, 0, 30)).isEmpty();
        assertThat(denuncias.bandeja(abiertas, autor, 0, 30)).isEmpty();
        assertThat(denuncias.bandeja(new FiltroDeBandeja(true, "DIPLOMADO"), admin, 0, 30)).isEmpty();
        assertThat(denuncias.bandeja(new FiltroDeBandeja(false, null), admin, 0, 30)).isEmpty();
    }

    // spec 061 (decisión del 30/11)
    @Test
    @DisplayName("quien denunció deja de ver lo denunciado: sus ids salen de contenidoDenunciadoPor, y solo los suyos")
    void contenidoDenunciadoPorLaPersona() {
        denuncias.registrar(denuncia(ana, MotivoDeDenuncia.ACOSO, 1));

        assertThat(denuncias.contenidoDenunciadoPor(ana)).containsExactly(publicacion);
        assertThat(denuncias.contenidoDenunciadoPor(beto)).isEmpty();
        assertThat(denuncias.contenidoDenunciadoPor(autor)).isEmpty();
    }

    // spec 061 (decisión del 30/11)
    @Test
    @DisplayName("con más denunciantes el caso sube en la bandeja, dentro de su prioridad")
    void masDenunciantesSuben() {
        UUID otroObjetivo = UUID.randomUUID();
        UUID conUno = denuncias.registrar(denuncia(ana, MotivoDeDenuncia.ACOSO, 1)).denunciaId();
        UUID conDos = denuncias.registrar(new NuevaDenuncia(UUID.randomUUID(), UUID.randomUUID(), ana, TipoDeObjetoDenunciado.PUBLICACION, otroObjetivo, null,
                autor, "ESCUELA", "otro", null, List.of(), MotivoDeDenuncia.ACOSO, null, 1, 1, AHORA, AHORA.plus(Duration.ofHours(24)))).denunciaId();
        denuncias.registrar(new NuevaDenuncia(UUID.randomUUID(), UUID.randomUUID(), beto, TipoDeObjetoDenunciado.PUBLICACION, otroObjetivo, null,
                autor, "ESCUELA", "otro", null, List.of(), MotivoDeDenuncia.ACOSO, null, 1, 1, AHORA, AHORA.plus(Duration.ofHours(24))));

        List<CasoDeDenuncia> bandeja = denuncias.bandeja(new FiltroDeBandeja(true, null), admin, 0, 30);

        assertThat(bandeja).extracting(CasoDeDenuncia::id).containsExactly(conDos, conUno);
    }

    // spec 061 FR-014
    @Test
    @DisplayName("resolver cierra el caso una sola vez: la segunda persona no lo cierra")
    void resolverUnaVez() {
        UUID caso = denuncias.registrar(denuncia(ana, MotivoDeDenuncia.ACOSO, 1)).denunciaId();

        assertThat(denuncias.resolver(caso, AccionDeResolucion.DESESTIMAR, admin, AHORA)).isTrue();
        assertThat(denuncias.resolver(caso, AccionDeResolucion.OCULTAR, admin, AHORA)).isFalse();

        CasoDeDenuncia cerrado = denuncias.porId(caso).orElseThrow();
        assertThat(cerrado.estado()).isEqualTo("DESESTIMADA");
        assertThat(cerrado.accion()).isEqualTo(AccionDeResolucion.DESESTIMAR);
        assertThat(cerrado.resueltaPor()).isEqualTo(admin);
        assertThat(denuncias.desestimadasDesde(ana, AHORA.minus(Duration.ofDays(30)))).isEqualTo(1);
    }

    // spec 061 FR-029, SC-009
    @Test
    @DisplayName("al borrar la cuenta de quien denunció el caso sigue contando sin su identidad; al borrar la del denunciado, el caso se va")
    void borradoDeCuenta() {
        UUID caso = denuncias.registrar(denuncia(ana, MotivoDeDenuncia.ACOSO, 1)).denunciaId();
        denuncias.registrar(denuncia(beto, MotivoDeDenuncia.ACOSO, 1));

        jdbc.sql("DELETE FROM renaser.usuarios WHERE id = :id").param("id", ana.value()).update();

        assertThat(denuncias.porId(caso).orElseThrow().personas()).isEqualTo(2);
        assertThat(denuncias.denunciantesDe(caso)).containsExactly(beto);

        jdbc.sql("DELETE FROM renaser.usuarios WHERE id = :id").param("id", autor.value()).update();
        assertThat(denuncias.porId(caso)).isEmpty();
    }

    // spec 061 FR-018, SC-005
    @Test
    @DisplayName("el recordatorio de la mitad y el de vencido salen una sola vez cada uno, y un caso resuelto no se recuerda")
    void recordatoriosUnaVez() {
        UUID caso = denuncias.registrar(denuncia(ana, MotivoDeDenuncia.ACOSO, 1)).denunciaId();
        UUID resuelto = denuncias.registrar(denuncia(ana, MotivoDeDenuncia.ACOSO, 1)).denunciaId();
        assertThat(caso).isEqualTo(resuelto);

        Instant antesDeLaMitad = AHORA.plus(Duration.ofHours(11));
        Instant despuesDeLaMitad = AHORA.plus(Duration.ofHours(13));
        Instant vencido = AHORA.plus(Duration.ofHours(25));

        assertThat(denuncias.reclamarLosDeMitadDePlazo(antesDeLaMitad)).isEmpty();
        assertThat(denuncias.reclamarLosDeMitadDePlazo(despuesDeLaMitad)).extracting(CasoDeDenuncia::id).containsExactly(caso);
        assertThat(denuncias.reclamarLosDeMitadDePlazo(despuesDeLaMitad.plusSeconds(60))).isEmpty();
        assertThat(denuncias.reclamarLosVencidos(vencido)).extracting(CasoDeDenuncia::id).containsExactly(caso);
        assertThat(denuncias.reclamarLosVencidos(vencido.plusSeconds(60))).isEmpty();

        UserId otroAutor = persona();
        UUID objetivo = UUID.randomUUID();
        UUID cerrado = denuncias.registrar(new NuevaDenuncia(UUID.randomUUID(), UUID.randomUUID(), ana, TipoDeObjetoDenunciado.PUBLICACION, objetivo, null,
                otroAutor, "ESCUELA", "otro", null, List.of(), MotivoDeDenuncia.ACOSO, null, 1, 1, AHORA, AHORA.plus(Duration.ofHours(24)))).denunciaId();
        denuncias.resolver(cerrado, AccionDeResolucion.DESESTIMAR, admin, AHORA);
        assertThat(denuncias.reclamarLosVencidos(vencido)).isEmpty();
    }

    // spec 061 FR-014
    @Test
    @DisplayName("la suspensión de la cuenta denunciada resuelve sus casos abiertos como CUENTA_SUSPENDIDA")
    void cuentaSuspendida() {
        UUID caso = denuncias.registrar(denuncia(ana, MotivoDeDenuncia.ACOSO, 1)).denunciaId();

        assertThat(denuncias.resolverLosDeUnaPersona(autor, AccionDeResolucion.CUENTA_SUSPENDIDA, AHORA)).isEqualTo(1);

        assertThat(denuncias.porId(caso).orElseThrow().accion()).isEqualTo(AccionDeResolucion.CUENTA_SUSPENDIDA);
    }

    // spec 061 FR-023, FR-029
    @Test
    @DisplayName("bloquear es idempotente, se lista, se deshace y se borra con la cuenta")
    void bloqueos() {
        bloqueos.guardar(ana, beto, TipoDeBloqueo.BLOQUEO, AHORA);
        bloqueos.guardar(ana, beto, TipoDeBloqueo.BLOQUEO, AHORA);
        bloqueos.guardar(ana, autor, TipoDeBloqueo.SILENCIO, AHORA);

        assertThat(bloqueos.deQuien(ana)).hasSize(2);
        assertThat(bloqueos.quienesBloquearonA(beto)).containsExactly(ana);
        assertThat(bloqueos.quienesBloquearonA(autor)).isEmpty();

        bloqueos.quitar(ana, beto, TipoDeBloqueo.BLOQUEO);
        bloqueos.quitar(ana, beto, TipoDeBloqueo.BLOQUEO);
        assertThat(bloqueos.deQuien(ana)).hasSize(1);

        jdbc.sql("DELETE FROM renaser.usuarios WHERE id = :id").param("id", autor.value()).update();
        assertThat(bloqueos.deQuien(ana)).isEmpty();
    }

    // spec 061 FR-030
    @Test
    @DisplayName("aceptar las normas es idempotente y por versión")
    void normas() {
        assertThat(normas.aceptada(ana, 1)).isFalse();

        normas.aceptar(ana, 1, AHORA);
        normas.aceptar(ana, 1, AHORA.plusSeconds(5));

        assertThat(normas.aceptada(ana, 1)).isTrue();
        assertThat(normas.aceptada(ana, 2)).isFalse();
        assertThat(normas.aceptada(beto, 1)).isFalse();
    }
}
