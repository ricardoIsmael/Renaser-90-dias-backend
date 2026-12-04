package com.renaser.os.shared.infrastructure.pedido;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * E-703 — {@link LecturasDelPedido} recuerda, durante un pedido, la fila del usuario, el resumen de su participación y su
 * pertenencia a formaciones. Solo es seguro si TODA escritura a lo que esas lecturas leen la apaga. Esta prueba lee el
 * código: cualquier archivo que escriba en esas tablas (SQL nativo, JPQL o el {@code save}/{@code delete} de sus
 * repositorios de Spring Data) tiene que llamar a {@code LecturasDelPedido.olvidarTodo()}.
 *
 * <p>Si falla con un archivo nuevo: agrega {@code LecturasDelPedido.olvidarTodo();} como primera línea de cada método que
 * escribe (ver {@code UserPersistenceAdapter#save}). Si el archivo escribe en un repositorio de Spring Data, la llamada va
 * en el adaptador que lo usa.
 */
class EscriturasQueOlvidanLasLecturasDelPedidoTest {

    private static final Path FUENTES = Path.of("src/main/java");
    private static final String LLAMADA = "LecturasDelPedido.olvidarTodo()";

    /**
     * Escrituras en las tablas que leen las lecturas recordadas, y las que las cambian por clave foránea (borrar un grupo
     * deja en NULL el {@code celula_id} de la participación; borrar un perfil de mentor, el {@code mentor_id}).
     */
    private static final Pattern ESCRITURA_SQL = Pattern.compile(
            "(?i)\\b(update|insert\\s+into|delete\\s+from)\\s+(renaser\\.)?"
                    + "(usuarios|participantes_programa|formaciones_personal|roles_personalizados)\\b"
                    + "|\\bdelete\\s+from\\s+(renaser\\.)?(celulas|perfiles_mentor)\\b"
                    + "|\\b(update|delete\\s+from)\\s+(UserJpaEntity|ParticipacionProgramaJpaEntity|CelulaJpaEntity"
                    + "|MentorProfileJpaEntity)\\b");

    /** Repositorios de Spring Data de esas tablas: su {@code save}/{@code delete} heredado también escribe. */
    private static final Map<String, Pattern> REPOSITORIOS_QUE_ESCRIBEN = Map.of(
            "SpringDataUserRepository", Pattern.compile("repository\\.(save|saveAndFlush|delete)\\w*\\("),
            "SpringDataParticipacionProgramaRepository", Pattern.compile("repository\\.(save|saveAndFlush|delete|guardar)\\w*\\("),
            "SpringDataCelulaRepository", Pattern.compile("repository\\.delete\\w*\\("),
            "SpringDataMentorProfileRepository", Pattern.compile("repository\\.delete\\w*\\("));

    /** Si el código declara un campo o parámetro de ese tipo (una mención en un comentario no cuenta). */
    private static boolean declara(String codigo, String tipo) {
        return Pattern.compile("\\b" + tipo + "\\s+[a-z]\\w*").matcher(codigo).find();
    }

    @Test
    @DisplayName("toda escritura a usuarios, participación, formaciones del personal y roles personalizados apaga la memoria del pedido")
    void todaEscrituraOlvidaLasLecturasDelPedido() throws IOException {
        List<Path> archivos;
        try (Stream<Path> todos = Files.walk(FUENTES)) {
            archivos = todos.filter(p -> p.toString().endsWith(".java")).toList();
        }
        List<String> faltan = new ArrayList<>();
        int revisados = 0;
        for (Path archivo : archivos) {
            String codigo = Files.readString(archivo);
            String nombre = archivo.getFileName().toString().replace(".java", "");
            boolean escribe = ESCRITURA_SQL.matcher(codigo).find();
            if (escribe && nombre.startsWith("SpringData") && nombre.endsWith("Repository")) {
                // El SQL vive en la interfaz; quien lo ejecuta es el adaptador que la usa.
                for (Path usuario : archivos) {
                    String otro = Files.readString(usuario);
                    if (!usuario.equals(archivo) && declara(otro, nombre) && !otro.contains(LLAMADA)) {
                        faltan.add(FUENTES.relativize(usuario) + " (usa " + nombre + ", que escribe)");
                    }
                }
                revisados++;
                continue;
            }
            boolean usaRepositorioQueEscribe = REPOSITORIOS_QUE_ESCRIBEN.entrySet().stream()
                    .anyMatch(r -> !nombre.equals(r.getKey()) && declara(codigo, r.getKey())
                            && r.getValue().matcher(codigo).find());
            if (escribe || usaRepositorioQueEscribe) {
                revisados++;
                if (!codigo.contains(LLAMADA)) {
                    faltan.add(FUENTES.relativize(archivo).toString());
                }
            }
        }

        assertThat(revisados).as("la prueba encuentra las escrituras que ya existen (si da 0, el patrón se rompió)")
                .isGreaterThanOrEqualTo(8);
        assertThat(faltan)
                .as("""
                        Estos archivos escriben en lo que LecturasDelPedido recuerda durante un pedido (usuarios, \
                        participantes_programa, formaciones_personal, roles_personalizados, o borran un grupo o un perfil \
                        de mentor) y no la apagan: un pedido que escribe y después lee vería el dato de antes. Agrega \
                        `LecturasDelPedido.olvidarTodo();` como primera línea de cada método que escribe (E-703).""")
                .isEmpty();
    }
}
