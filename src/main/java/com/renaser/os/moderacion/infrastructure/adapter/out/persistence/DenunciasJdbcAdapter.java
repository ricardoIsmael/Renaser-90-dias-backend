package com.renaser.os.moderacion.infrastructure.adapter.out.persistence;

import com.renaser.os.moderacion.application.ports.out.DenunciasPort;
import com.renaser.os.moderacion.domain.model.AccionDeResolucion;
import com.renaser.os.moderacion.domain.model.ContextoDeMensaje;
import com.renaser.os.moderacion.domain.model.MotivoConCantidad;
import com.renaser.os.moderacion.domain.model.MotivoDeDenuncia;
import com.renaser.os.moderacion.domain.model.TipoDeObjetoDenunciado;
import com.renaser.os.shared.domain.UserId;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * {@code denuncias} y {@code denunciantes_de_caso} con {@link JdbcClient} (V201, spec 061). Una sola fila abierta por objeto (índice único parcial) y una sola
 * denuncia por persona y caso (índice único): las dos carreras de dos pedidos a la vez se resuelven en la base, con {@code ON CONFLICT}, no con un
 * «mirar y luego insertar».
 */
@Component
class DenunciasJdbcAdapter implements DenunciasPort {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<List<ContextoJson>> LISTA_DE_CONTEXTO = new TypeReference<>() { };
    private static final String COLUMNAS = "d.id, d.formacion, d.tipo, d.objetivo_id, d.conversacion_id, d.autor_objetivo_id, d.copia_texto, "
            + "d.copia_media_ruta, d.copia_contexto::text AS copia_contexto, d.prioridad, d.estado, d.accion, d.creada_en, d.vence_en, d.resuelta_en, "
            + "d.resuelta_por, d.ocultada_sola, (SELECT COUNT(*) FROM renaser.denunciantes_de_caso x WHERE x.denuncia_id = d.id) AS personas";

    private final JdbcClient jdbc;

    DenunciasJdbcAdapter(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean yaDenuncio(UserId persona, TipoDeObjetoDenunciado tipo, UUID objetivoId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM renaser.denunciantes_de_caso x JOIN renaser.denuncias d ON d.id = x.denuncia_id "
                        + "WHERE x.denunciante_id = :persona AND d.tipo = :tipo AND d.objetivo_id = :objetivo)")
                .param("persona", persona.value()).param("tipo", tipo.name()).param("objetivo", objetivoId)
                .query(Boolean.class).single();
    }

    @Override
    public java.util.Set<UUID> contenidoDenunciadoPor(UserId persona) {
        return new java.util.HashSet<>(jdbc.sql("SELECT d.objetivo_id FROM renaser.denunciantes_de_caso x JOIN renaser.denuncias d ON d.id = x.denuncia_id "
                        + "WHERE x.denunciante_id = :persona AND d.tipo IN ('PUBLICACION', 'COMENTARIO', 'MENSAJE')")
                .param("persona", persona.value()).query(UUID.class).list());
    }

    @Override
    public long denunciasDesde(UserId persona, Instant desde) {
        return jdbc.sql("SELECT COUNT(*) FROM renaser.denunciantes_de_caso WHERE denunciante_id = :persona AND creada_en >= :desde")
                .param("persona", persona.value()).param("desde", Timestamp.from(desde))
                .query(Long.class).single();
    }

    @Override
    public long desestimadasDesde(UserId persona, Instant desde) {
        return jdbc.sql("SELECT COUNT(*) FROM renaser.denunciantes_de_caso x JOIN renaser.denuncias d ON d.id = x.denuncia_id "
                        + "WHERE x.denunciante_id = :persona AND d.estado = 'DESESTIMADA' AND d.resuelta_en >= :desde")
                .param("persona", persona.value()).param("desde", Timestamp.from(desde))
                .query(Long.class).single();
    }

    @Override
    public ResultadoDelRegistro registrar(NuevaDenuncia nueva) {
        var caso = jdbc.sql("INSERT INTO renaser.denuncias AS d (id, formacion, tipo, objetivo_id, conversacion_id, autor_objetivo_id, copia_texto, "
                        + "copia_media_ruta, copia_contexto, prioridad, estado, creada_en, vence_en) "
                        + "VALUES (:id, :formacion, :tipo, :objetivo, :conversacion, :autor, :texto, :media, CAST(:contexto AS jsonb), :prioridad, "
                        + "'ABIERTA', :creada, :vence) "
                        + "ON CONFLICT (tipo, objetivo_id) WHERE estado = 'ABIERTA' "
                        + "DO UPDATE SET prioridad = LEAST(d.prioridad, EXCLUDED.prioridad), vence_en = LEAST(d.vence_en, EXCLUDED.vence_en) "
                        + "RETURNING id, (xmax = 0) AS nuevo")
                .param("id", nueva.id()).param("formacion", nueva.formacion()).param("tipo", nueva.tipo().name())
                .param("objetivo", nueva.objetivoId()).param("conversacion", nueva.conversacionId())
                .param("autor", nueva.autorDelObjetivo() == null ? null : nueva.autorDelObjetivo().value())
                .param("texto", nueva.copiaTexto()).param("media", nueva.copiaMediaRuta()).param("contexto", aJson(nueva.copiaContexto()))
                .param("prioridad", nueva.prioridad()).param("creada", Timestamp.from(nueva.creadaEn())).param("vence", Timestamp.from(nueva.venceEn()))
                .query((rs, fila) -> new CasoRegistrado(rs.getObject("id", UUID.class), rs.getBoolean("nuevo")))
                .single();
        int filas = jdbc.sql("INSERT INTO renaser.denunciantes_de_caso (id, denuncia_id, denunciante_id, motivo, detalle, peso, creada_en) "
                        + "VALUES (:id, :denuncia, :denunciante, :motivo, :detalle, :peso, :creada) ON CONFLICT (denuncia_id, denunciante_id) DO NOTHING")
                .param("id", nueva.denuncianteFilaId()).param("denuncia", caso.id()).param("denunciante", nueva.denunciante().value())
                .param("motivo", nueva.motivo().name()).param("detalle", nueva.detalle()).param("peso", nueva.peso())
                .param("creada", Timestamp.from(nueva.creadaEn()))
                .update();
        return new ResultadoDelRegistro(caso.id(), caso.nuevo(), filas == 1);
    }

    @Override
    public int personasConPeso(UUID denunciaId) {
        return jdbc.sql("SELECT COUNT(*) FROM renaser.denunciantes_de_caso WHERE denuncia_id = :id AND peso = 1")
                .param("id", denunciaId).query(Integer.class).single();
    }

    @Override
    public List<MotivoDeDenuncia> motivosDe(UUID denunciaId) {
        return jdbc.sql("SELECT DISTINCT motivo FROM renaser.denunciantes_de_caso WHERE denuncia_id = :id")
                .param("id", denunciaId).query((rs, fila) -> MotivoDeDenuncia.valueOf(rs.getString("motivo"))).list();
    }

    @Override
    public void marcarOcultadaSola(UUID denunciaId) {
        jdbc.sql("UPDATE renaser.denuncias SET ocultada_sola = true, prioridad = 0 WHERE id = :id").param("id", denunciaId).update();
    }

    @Override
    public Optional<CasoDeDenuncia> porId(UUID denunciaId) {
        return jdbc.sql("SELECT " + COLUMNAS + " FROM renaser.denuncias d WHERE d.id = :id")
                .param("id", denunciaId).query(this::aCaso).optional();
    }

    @Override
    public List<CasoDeDenuncia> bandeja(FiltroDeBandeja filtro, UserId mirando, int pagina, int tamano) {
        String estado = filtro.soloAbiertas() ? "d.estado = 'ABIERTA'" : "d.estado <> 'ABIERTA'";
        // Más personas denunciando suben el caso dentro de su prioridad (con el ocultamiento automático apagado, es lo único que hace la cantidad).
        String orden = filtro.soloAbiertas() ? "d.prioridad, personas DESC, d.vence_en, d.id" : "d.resuelta_en DESC, d.id";
        return jdbc.sql("SELECT " + COLUMNAS + " FROM renaser.denuncias d WHERE " + estado
                        + " AND (CAST(:formacion AS text) IS NULL OR d.formacion = CAST(:formacion AS text))"
                        + " AND d.autor_objetivo_id IS DISTINCT FROM :yo"
                        + " AND NOT EXISTS (SELECT 1 FROM renaser.denunciantes_de_caso x WHERE x.denuncia_id = d.id AND x.denunciante_id = :yo)"
                        + " ORDER BY " + orden + " LIMIT :tamano OFFSET :desde")
                .param("formacion", filtro.formacion()).param("yo", mirando.value()).param("tamano", tamano).param("desde", (long) pagina * tamano)
                .query(this::aCaso).list();
    }

    @Override
    public List<MotivoConCantidad> motivosConCantidad(UUID denunciaId) {
        return jdbc.sql("SELECT motivo, COUNT(*) AS cantidad FROM renaser.denunciantes_de_caso WHERE denuncia_id = :id "
                        + "GROUP BY motivo ORDER BY COUNT(*) DESC, motivo")
                .param("id", denunciaId)
                .query((rs, fila) -> new MotivoConCantidad(MotivoDeDenuncia.valueOf(rs.getString("motivo")), rs.getInt("cantidad"))).list();
    }

    @Override
    public List<String> detallesDe(UUID denunciaId) {
        return jdbc.sql("SELECT detalle FROM renaser.denunciantes_de_caso WHERE denuncia_id = :id AND detalle IS NOT NULL")
                .param("id", denunciaId).query(String.class).list();
    }

    @Override
    public boolean tieneDenuncianteMarcado(UUID denunciaId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM renaser.denunciantes_de_caso WHERE denuncia_id = :id AND peso = 0)")
                .param("id", denunciaId).query(Boolean.class).single();
    }

    @Override
    public List<UserId> denunciantesDe(UUID denunciaId) {
        return jdbc.sql("SELECT denunciante_id FROM renaser.denunciantes_de_caso WHERE denuncia_id = :id AND denunciante_id IS NOT NULL")
                .param("id", denunciaId).query(UUID.class).list().stream().map(UserId::of).toList();
    }

    @Override
    public boolean resolver(UUID denunciaId, AccionDeResolucion accion, UserId resueltaPor, Instant ahora) {
        return jdbc.sql("UPDATE renaser.denuncias SET estado = :estado, accion = :accion, resuelta_en = :ahora, resuelta_por = :por "
                        + "WHERE id = :id AND estado = 'ABIERTA'")
                .param("estado", accion.estadoFinal()).param("accion", accion.name()).param("ahora", Timestamp.from(ahora))
                .param("por", resueltaPor.value()).param("id", denunciaId)
                .update() == 1;
    }

    @Override
    public int resolverLosDeUnaPersona(UserId persona, AccionDeResolucion accion, Instant ahora) {
        return jdbc.sql("UPDATE renaser.denuncias SET estado = :estado, accion = :accion, resuelta_en = :ahora "
                        + "WHERE autor_objetivo_id = :persona AND estado = 'ABIERTA'")
                .param("estado", accion.estadoFinal()).param("accion", accion.name()).param("ahora", Timestamp.from(ahora))
                .param("persona", persona.value())
                .update();
    }

    @Override
    public List<CasoDeDenuncia> reclamarLosDeMitadDePlazo(Instant ahora) {
        // A la mitad y todavía no vencido: si el servidor estuvo caído y ya venció, solo sale el aviso de vencido (uno por caso, no dos).
        return reclamar("recordada_mitad_en", "creada_en + (vence_en - creada_en) / 2 <= :ahora AND vence_en > :ahora", ahora);
    }

    @Override
    public List<CasoDeDenuncia> reclamarLosVencidos(Instant ahora) {
        return reclamar("recordada_vence_en", "vence_en <= :ahora", ahora);
    }

    private List<CasoDeDenuncia> reclamar(String columna, String condicion, Instant ahora) {
        List<UUID> ids = jdbc.sql("UPDATE renaser.denuncias SET " + columna + " = :ahora WHERE estado = 'ABIERTA' AND " + columna + " IS NULL AND "
                        + condicion + " RETURNING id")
                .param("ahora", Timestamp.from(ahora)).query(UUID.class).list();
        return ids.stream().map(this::porId).flatMap(Optional::stream).toList();
    }

    private CasoDeDenuncia aCaso(ResultSet rs, int fila) throws SQLException {
        String accion = rs.getString("accion");
        return new CasoDeDenuncia(rs.getObject("id", UUID.class), rs.getString("formacion"), TipoDeObjetoDenunciado.valueOf(rs.getString("tipo")),
                rs.getObject("objetivo_id", UUID.class), rs.getObject("conversacion_id", UUID.class), usuario(rs, "autor_objetivo_id"),
                rs.getString("copia_texto"), rs.getString("copia_media_ruta"), deJson(rs.getString("copia_contexto")), rs.getInt("prioridad"),
                rs.getString("estado"), accion == null ? null : AccionDeResolucion.valueOf(accion), instante(rs, "creada_en"), instante(rs, "vence_en"),
                instante(rs, "resuelta_en"), usuario(rs, "resuelta_por"), rs.getBoolean("ocultada_sola"), rs.getInt("personas"));
    }

    private static UserId usuario(ResultSet rs, String columna) throws SQLException {
        UUID valor = rs.getObject(columna, UUID.class);
        return valor == null ? null : UserId.of(valor);
    }

    private static Instant instante(ResultSet rs, String columna) throws SQLException {
        Timestamp valor = rs.getTimestamp(columna);
        return valor == null ? null : valor.toInstant();
    }

    private static String aJson(List<ContextoDeMensaje> contexto) {
        List<ContextoJson> filas = (contexto == null ? List.<ContextoDeMensaje>of() : contexto).stream()
                .map(c -> new ContextoJson(c.texto(), c.tipo(), c.delDenunciado(), c.creadoEn().toString())).toList();
        return JSON.writeValueAsString(filas);
    }

    private static List<ContextoDeMensaje> deJson(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        return JSON.readValue(json, LISTA_DE_CONTEXTO).stream()
                .map(c -> new ContextoDeMensaje(c.texto(), c.tipo(), c.delDenunciado(), Instant.parse(c.creadoEn()))).toList();
    }

    /** La fila del contexto tal como se guarda en la columna {@code copia_contexto}. */
    record ContextoJson(String texto, String tipo, boolean delDenunciado, String creadoEn) {
    }

    record CasoRegistrado(UUID id, boolean nuevo) {
    }
}
