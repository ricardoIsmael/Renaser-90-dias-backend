package com.renaser.os.medicion;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.core.Ordered;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.context.support.WebApplicationContextUtils;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import javax.sql.DataSource;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Medición de cuántas sentencias SQL manda a la base cada endpoint (informe del 2026-12-03). SOLO de pruebas y
 * APAGADA por defecto: sin {@code -Dconsultas.medir=true} no registra ningún bean y la suite corre igual que siempre.
 *
 * <p>Prendida, hace dos cosas en cada contexto de Spring que importa {@code TestcontainersConfiguration}:
 * <ul>
 *   <li>Envuelve el {@link DataSource} (a nivel JDBC: cuenta JPA/Hibernate, {@code JdbcClient}, {@code JdbcTemplate} y
 *   Flyway por igual) y anota cada {@code execute*} con la petición HTTP en curso del hilo.</li>
 *   <li>Un filtro de servlet, el primero de la cadena (antes de Spring Security, para contar también lo que cuesta la
 *   sesión y los permisos), abre la petición y al cerrarla guarda método, PATRÓN del mapping
 *   ({@link HandlerMapping#BEST_MATCHING_PATTERN_ATTRIBUTE}, no la URL con ids), estado y lo contado.</li>
 * </ul>
 * Cada petición se agrega como una línea JSON a {@code target/consultas-por-peticion.jsonl} (o a
 * {@code -Dconsultas.archivo}); {@code scripts/consultas-por-endpoint.py} las junta por endpoint.
 *
 * <p>El CI la prende en las partes de integración ({@code scripts/verificar.sh}) y, al final, compara cada endpoint con
 * su tope de {@code src/test/resources/topes-de-consultas.json} (D-371). Quien necesite el pool real lo pide con
 * {@code dataSource.unwrap(HikariDataSource.class)}, nunca con un cast (E-698).
 *
 * <p>Hilos: lo que corre en un hilo VIRTUAL lanzado durante la petición ({@code @Async}, el cuerpo de una descarga en
 * streaming) se cuenta aparte como «asíncrono» del endpoint que lo originó, porque llega después de cerrada la
 * respuesta. Lo de cualquier otro hilo (tareas programadas, la preparación de datos de la propia prueba, Flyway) queda
 * como «fuera de petición», por tipo de hilo. Ambos se escriben al apagarse la JVM.
 */
@TestConfiguration(proxyBeanMethods = false)
public class ConsultasPorEndpoint {

    static final String PROPIEDAD = "consultas.medir";

    /** Desde cuántas veces la MISMA sentencia (normalizada) en una sola petición se marca como posible N+1. */
    static final int UMBRAL_REPETIDA = Integer.getInteger("consultas.umbral-repetida", 3);

    private static final ThreadLocal<Peticion> ACTUAL = new ThreadLocal<>();
    private static final InheritableThreadLocal<Peticion> ORIGEN = new InheritableThreadLocal<>();
    private static final Map<Peticion, AtomicLong> ASINCRONAS = new ConcurrentHashMap<>();
    private static final Map<String, AtomicLong> FUERA = new ConcurrentHashMap<>();
    private static final Set<String> EJECUTORES = Set.of("execute", "executeQuery", "executeUpdate",
            "executeLargeUpdate", "executeBatch", "executeLargeBatch");
    private static final Object ESCRITURA = new Object();
    private static volatile boolean ganchoInstalado;

    /** La clase de prueba en curso (la pone {@link ClaseDePruebaEnCurso}); las IT corren de a una. */
    static volatile String claseEnCurso = "(desconocida)";

    @Bean
    @ConditionalOnBooleanProperty(PROPIEDAD)
    static BeanPostProcessor medirElDataSource() {
        instalarGancho();
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String nombre) {
                if (bean instanceof DataSource base && !(bean instanceof DataSourceMedido)) {
                    return new DataSourceMedido(base);
                }
                return bean;
            }
        };
    }

    /**
     * Al arrancar cada contexto web, anota TODOS los mappings de los controladores (método + patrón) una sola vez por
     * JVM: es la lista contra la que se sacan los endpoints que ninguna IT llamó, la misma que resuelve Spring.
     */
    @Bean
    @ConditionalOnBooleanProperty(PROPIEDAD)
    static ApplicationListener<ContextRefreshedEvent> anotarLosMappings() {
        return evento -> evento.getApplicationContext().getBeanProvider(RequestMappingHandlerMapping.class)
                .orderedStream().forEach(mapping -> mapping.getHandlerMethods().forEach((info, metodo) -> {
                    Set<String> verbos = new TreeSet<>();
                    info.getMethodsCondition().getMethods().forEach(v -> verbos.add(v.name()));
                    if (verbos.isEmpty()) {
                        verbos.add("*");
                    }
                    for (String patron : info.getPatternValues()) {
                        for (String verbo : verbos) {
                            String clave = verbo + " " + patron;
                            if (MAPPINGS_ANOTADOS.add(clave)) {
                                escribir("{\"tipo\":\"mapping\",\"metodo\":" + json(verbo) + ",\"patron\":" + json(patron)
                                        + ",\"controlador\":" + json(metodo.getBeanType().getSimpleName() + "#"
                                        + metodo.getMethod().getName()) + "}");
                            }
                        }
                    }
                }));
    }

    private static final Set<String> MAPPINGS_ANOTADOS = ConcurrentHashMap.newKeySet();

    @Bean
    @ConditionalOnBooleanProperty(PROPIEDAD)
    static FilterRegistrationBean<Filter> filtroQueAbreLaPeticion() {
        FilterRegistrationBean<Filter> registro = new FilterRegistrationBean<>(new FiltroDePeticion());
        registro.setOrder(Ordered.HIGHEST_PRECEDENCE);
        registro.addUrlPatterns("/*");
        registro.setName("medicionDeConsultasPorEndpoint");
        return registro;
    }

    // ---------------------------------------------------------------- la petición

    static final class Peticion {
        final String clase = claseEnCurso;
        final Map<String, Integer> repetidas = new HashMap<>();
        final Set<String> tablas = new TreeSet<>();
        int total;
        int select;
        int insert;
        int update;
        int delete;
        int otra;
        int lotes;
        String metodo;
        String patron;

        synchronized void anotar(String sql, boolean lote) {
            total++;
            if (lote) {
                lotes++;
            }
            switch (tipo(sql)) {
                case "SELECT" -> select++;
                case "INSERT" -> insert++;
                case "UPDATE" -> update++;
                case "DELETE" -> delete++;
                default -> otra++;
            }
            tablas.addAll(tablasDe(sql));
            repetidas.merge(normalizar(sql), 1, Integer::sum);
        }
    }

    static final class FiltroDePeticion implements Filter {

        @Override
        public void doFilter(ServletRequest req, ServletResponse res, FilterChain cadena)
                throws IOException, ServletException {
            if (!(req instanceof HttpServletRequest pedido) || ACTUAL.get() != null) {
                cadena.doFilter(req, res);
                return;
            }
            Peticion peticion = new Peticion();
            peticion.metodo = pedido.getMethod();
            ACTUAL.set(peticion);
            ORIGEN.set(peticion);
            long inicio = System.nanoTime();
            try {
                cadena.doFilter(req, res);
            } finally {
                ACTUAL.remove();
                ORIGEN.remove();
                Object patron = pedido.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
                boolean llegoAlControlador = patron != null;
                if (patron == null) {
                    patron = resolverPatron(pedido);
                }
                synchronized (peticion) {
                    peticion.patron = patron != null ? patron.toString() : "(sin patrón) " + sinIds(pedido.getRequestURI());
                }
                int estado = res instanceof HttpServletResponse r ? r.getStatus() : 0;
                escribir(lineaDe(peticion, estado, llegoAlControlador, (System.nanoTime() - inicio) / 1_000_000));
            }
        }

        /**
         * Una petición que Spring Security corta (401/403) no llega al {@code DispatcherServlet} y no trae patrón: se
         * le busca con el mismo mapping de los controladores para no perder su costo (la sesión, los permisos).
         */
        private static Object resolverPatron(HttpServletRequest pedido) {
            try {
                WebApplicationContext contexto = WebApplicationContextUtils.getWebApplicationContext(pedido.getServletContext());
                if (contexto == null) {
                    return null;
                }
                RequestMappingHandlerMapping mapping = contexto.getBean("requestMappingHandlerMapping",
                        RequestMappingHandlerMapping.class);
                mapping.getHandler(pedido);
                return pedido.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
            } catch (Exception | LinkageError e) {
                return null;
            }
        }
    }

    // ---------------------------------------------------------------- JDBC

    static final class DataSourceMedido extends DelegatingDataSource {

        DataSourceMedido(DataSource destino) {
            super(destino);
        }

        @Override
        public Connection getConnection() throws SQLException {
            return medida(super.getConnection());
        }

        @Override
        public Connection getConnection(String usuario, String clave) throws SQLException {
            return medida(super.getConnection(usuario, clave));
        }
    }

    private static Connection medida(Connection real) {
        return (Connection) Proxy.newProxyInstance(ConsultasPorEndpoint.class.getClassLoader(),
                new Class<?>[]{Connection.class}, (proxy, metodo, argumentos) -> {
                    String nombre = metodo.getName();
                    if (nombre.equals("unwrap") || nombre.equals("isWrapperFor")) {
                        return invocar(real, metodo, argumentos);
                    }
                    Object resultado = invocar(real, metodo, argumentos);
                    if (nombre.equals("prepareStatement") || nombre.equals("prepareCall")) {
                        return sentenciaMedida((PreparedStatement) resultado, (String) argumentos[0]);
                    }
                    return nombre.equals("createStatement") ? sentenciaMedida((Statement) resultado, null) : resultado;
                });
    }

    private static Object sentenciaMedida(Statement real, String sqlPreparado) {
        Class<?> tipo = real instanceof PreparedStatement
                ? (real instanceof java.sql.CallableStatement ? java.sql.CallableStatement.class : PreparedStatement.class)
                : Statement.class;
        List<String> loteSimple = new ArrayList<>();
        return Proxy.newProxyInstance(ConsultasPorEndpoint.class.getClassLoader(), new Class<?>[]{tipo},
                (proxy, metodo, argumentos) -> {
                    String nombre = metodo.getName();
                    if (sqlPreparado == null && nombre.equals("addBatch") && argumentos != null
                            && argumentos.length == 1 && argumentos[0] instanceof String s) {
                        loteSimple.add(s);
                    }
                    if (EJECUTORES.contains(nombre)) {
                        boolean lote = nombre.contains("Batch");
                        String sql = sqlPreparado != null ? sqlPreparado
                                : argumentos != null && argumentos.length > 0 && argumentos[0] instanceof String s ? s
                                : loteSimple.isEmpty() ? "(lote)" : loteSimple.getFirst();
                        anotar(sql, lote);
                    }
                    return invocar(real, metodo, argumentos);
                });
    }

    private static void anotar(String sql, boolean lote) {
        Peticion peticion = ACTUAL.get();
        if (peticion != null) {
            peticion.anotar(sql, lote);
            return;
        }
        Peticion origen = ORIGEN.get();
        Thread hilo = Thread.currentThread();
        if (origen != null && hilo.isVirtual()) {
            // El patrón lo pone el filtro al cerrar; se resuelve al escribir, al apagar la JVM.
            ASINCRONAS.computeIfAbsent(origen, k -> new AtomicLong()).incrementAndGet();
            return;
        }
        FUERA.computeIfAbsent(categoriaDeHilo(hilo), k -> new AtomicLong()).incrementAndGet();
    }

    static String categoriaDeHilo(Thread hilo) {
        String nombre = hilo.getName();
        if (nombre == null || nombre.isBlank()) {
            return hilo.isVirtual() ? "(virtual sin nombre)" : "(sin nombre)";
        }
        return nombre.replaceAll("\\d+", "N");
    }

    private static Object invocar(Object destino, Method metodo, Object[] argumentos) throws Throwable {
        try {
            return metodo.invoke(destino, argumentos);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    // ---------------------------------------------------------------- análisis del SQL

    private static final Pattern COMENTARIO = Pattern.compile("/\\*.*?\\*/|--[^\\n]*", Pattern.DOTALL);
    private static final Pattern TABLA = Pattern.compile(
            "\\b(?:from|join|into|update)\\s+(?:only\\s+)?\"?([a-z_][a-z0-9_]*(?:\\.[a-z_][a-z0-9_]*)?)\"?");
    private static final Set<String> NO_TABLAS = Set.of("select", "lateral", "unnest", "generate_series", "jsonb_array_elements",
            "jsonb_each", "jsonb_to_recordset", "json_array_elements", "values", "set", "only", "the", "jsonb_array_elements_text",
            "regexp_split_to_table", "string_to_table");

    static String limpio(String sql) {
        return COMENTARIO.matcher(sql).replaceAll(" ").toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").strip();
    }

    static String tipo(String sql) {
        String s = limpio(sql);
        while (s.startsWith("(")) {
            s = s.substring(1).stripLeading();
        }
        if (s.startsWith("select")) {
            return "SELECT";
        }
        if (s.startsWith("with")) {
            Matcher m = Pattern.compile("\\)\\s*(insert|update|delete|select)\\b").matcher(s);
            String ultimo = "select";
            while (m.find()) {
                ultimo = m.group(1);
            }
            return ultimo.toUpperCase(Locale.ROOT);
        }
        for (String t : List.of("insert", "update", "delete")) {
            if (s.startsWith(t)) {
                return t.toUpperCase(Locale.ROOT);
            }
        }
        if (s.startsWith("merge")) {
            return "UPDATE";
        }
        return "OTRA";
    }

    static Set<String> tablasDe(String sql) {
        Set<String> tablas = new TreeSet<>();
        Matcher m = TABLA.matcher(limpio(sql));
        while (m.find()) {
            String tabla = m.group(1);
            if (!NO_TABLAS.contains(tabla)) {
                tablas.add(tabla);
            }
        }
        return tablas;
    }

    /** El SQL sin literales ni listas de largo variable: dos llamadas con distinto id quedan iguales. */
    static String normalizar(String sql) {
        String s = limpio(sql)
                .replaceAll("'(?:[^']|'')*'", "?")
                .replaceAll("\\b\\d+(?:\\.\\d+)?\\b", "?")
                .replaceAll("\\(\\s*\\?(?:\\s*,\\s*\\?)*\\s*\\)", "(?…)")
                .replaceAll("\\$\\d+|\\?", "?");
        return s.length() > 600 ? s.substring(0, 600) + "…" : s;
    }

    static String sinIds(String uri) {
        if (uri == null) {
            return "";
        }
        return uri.replaceAll("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}", "{uuid}")
                .replaceAll("/\\d+(?=/|$)", "/{n}")
                .replaceAll("\\?.*$", "");
    }

    // ---------------------------------------------------------------- salida

    private static String lineaDe(Peticion p, int estado, boolean llegoAlControlador, long milisegundos) {
        synchronized (p) {
            List<Map.Entry<String, Integer>> repetidas = p.repetidas.entrySet().stream()
                    .filter(e -> e.getValue() >= UMBRAL_REPETIDA)
                    .sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder()))
                    .limit(5)
                    .toList();
            StringBuilder sb = new StringBuilder(256).append('{')
                    .append("\"tipo\":\"peticion\"")
                    .append(",\"clase\":").append(json(p.clase))
                    .append(",\"metodo\":").append(json(p.metodo))
                    .append(",\"patron\":").append(json(p.patron))
                    .append(",\"estado\":").append(estado)
                    .append(",\"llegoAlControlador\":").append(llegoAlControlador)
                    .append(",\"ms\":").append(milisegundos)
                    .append(",\"total\":").append(p.total)
                    .append(",\"select\":").append(p.select)
                    .append(",\"insert\":").append(p.insert)
                    .append(",\"update\":").append(p.update)
                    .append(",\"delete\":").append(p.delete)
                    .append(",\"otra\":").append(p.otra)
                    .append(",\"lotes\":").append(p.lotes)
                    .append(",\"distintas\":").append(p.repetidas.size())
                    .append(",\"tablas\":[");
            int i = 0;
            for (String t : p.tablas) {
                sb.append(i++ > 0 ? "," : "").append(json(t));
            }
            sb.append("],\"repetidas\":[");
            i = 0;
            for (Map.Entry<String, Integer> e : repetidas) {
                sb.append(i++ > 0 ? "," : "").append("{\"veces\":").append(e.getValue())
                        .append(",\"sql\":").append(json(e.getKey())).append('}');
            }
            return sb.append("]}").toString();
        }
    }

    private static void instalarGancho() {
        if (ganchoInstalado) {
            return;
        }
        synchronized (ESCRITURA) {
            if (ganchoInstalado) {
                return;
            }
            ganchoInstalado = true;
            Runtime.getRuntime().addShutdownHook(new Thread(ConsultasPorEndpoint::escribirLoQueNoEsDeUnaPeticion,
                    "medicion-de-consultas-al-apagar"));
        }
    }

    private static void escribirLoQueNoEsDeUnaPeticion() {
        Map<String, Long> porEndpoint = new HashMap<>();
        ASINCRONAS.forEach((p, cuenta) -> {
            String clave;
            synchronized (p) {
                clave = p.metodo + " " + (p.patron != null ? p.patron : "(abierta)");
            }
            porEndpoint.merge(clave, cuenta.get(), Long::sum);
        });
        porEndpoint.forEach((clave, cuenta) -> {
            int espacio = clave.indexOf(' ');
            escribir("{\"tipo\":\"asincrona\",\"metodo\":" + json(clave.substring(0, espacio)) + ",\"patron\":"
                    + json(clave.substring(espacio + 1)) + ",\"sentencias\":" + cuenta + "}");
        });
        FUERA.forEach((hilo, cuenta) -> escribir("{\"tipo\":\"fuera\",\"hilo\":" + json(hilo) + ",\"sentencias\":"
                + cuenta.get() + "}"));
    }

    private static void escribir(String linea) {
        Path archivo = Path.of(System.getProperty("consultas.archivo", "target/consultas-por-peticion.jsonl"));
        synchronized (ESCRITURA) {
            try {
                if (archivo.getParent() != null) {
                    Files.createDirectories(archivo.getParent());
                }
                Files.writeString(archivo, linea + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                        StandardOpenOption.APPEND);
            } catch (IOException e) {
                // La medición nunca rompe una prueba: se avisa y se sigue.
                System.err.println("[medición de consultas] no se pudo escribir " + archivo + ": " + e);
            }
        }
    }

    static String json(String s) {
        if (s == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder(s.length() + 2).append('"');
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"').toString();
    }
}
