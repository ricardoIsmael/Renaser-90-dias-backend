package com.renaser.os.shared.web;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.Customizer;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.session.web.http.HeaderHttpSessionIdResolver;
import org.springframework.session.web.http.HttpSessionIdResolver;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

@Configuration
public class SecurityConfig {

    /**
     * Origenes permitidos para el build web de Expo. Por configuracion, NUNCA `*` hardcodeado:
     * con `allowCredentials(true)` el navegador rechaza el comodin, y ademas la lista real
     * cambia por entorno (local vs desplegado). Ver `renaser.web.cors.origenes` en application.yaml.
     */
    private final List<String> origenesPermitidos;

    SecurityConfig(@Value("${renaser.web.cors.origenes}") List<String> origenesPermitidos) {
        this.origenesPermitidos = origenesPermitidos;
    }

    /**
     * BCrypt por defecto, con el prefijo del algoritmo guardado en el hash ({@code {bcrypt}$2a$...}).
     * Se declara una sola vez acá y se inyecta donde haga falta: no se escribe logica de hasheo
     * ni de comparacion en ningun servicio. El delegating (y no BCrypt pelado) es lo que permite
     * recodificar a un algoritmo mas fuerte en el siguiente login, sin pedir cambio de contrasena.
     */
    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    /**
     * El mismo bean que usa el filtro de lectura (via {@code .securityContext(...)} abajo) y que
     * {@link com.renaser.os.users.infrastructure.adapter.in.rest.autenticacion.AutenticacionController}
     * usa para escribir el contexto tras un login exitoso. Tienen que ser el MISMO bean: si cada
     * lado tuviera su propia instancia, el patron de guardado seguiria siendo compatible (los dos
     * son {@code HttpSessionSecurityContextRepository}, sin estado propio mas alla de la key del
     * atributo de sesion), pero declararlo una vez es lo que documenta la relacion y evita que
     * alguien cambie uno sin el otro.
     */
    @Bean
    SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    /**
     * Sesion por HEADER en vez de cookie (2026-08-27) — la app movil (Expo/React Native) no
     * maneja cookies como un browser (sin `credentials: 'include'` de por si, y el manejo de
     * cookies de `fetch` en RN es poco confiable entre iOS/Android). Declarar este bean
     * reemplaza el {@code CookieHttpSessionIdResolver} por defecto de Spring Session en TODO
     * el filtro de sesion — {@link SesionWebAdapter} no cambia nada: sigue llamando
     * {@code securityContextRepository.saveContext(...)}, es Spring Session quien decide
     * ahora escribir el id en el header {@code X-Auth-Token} de la respuesta en vez de un
     * `Set-Cookie`. El cliente lo guarda como si fuera un token (mismo nivel de sensibilidad,
     * mismo storage seguro) y lo reenvia en cada request con ese mismo header — no es JWT, no
     * cambia D-49 (sigue siendo un id de sesion opaco contra Redis).
     */
    @Bean
    HttpSessionIdResolver httpSessionIdResolver() {
        return HeaderHttpSessionIdResolver.xAuthToken();
    }

    /**
     * Sin {@code sessionCreationPolicy}: la sesion la administra Spring Session sobre Redis
     * (spring-session-data-redis, docs/MODULO_AUTH.md §4), no la {@code HttpSession} generica
     * del contenedor. Poner {@code STATELESS} aca apagaria justo lo que se quiere usar.
     *
     * <p>Todavia sin {@code anyRequest().authenticated()} para el resto de la API: eso es la
     * fase 4 (migrar los 162 usos de {@code X-Actor-Id} en 54 controllers). Activarlo entero
     * ahora dejaria a toda la API existente respondiendo 401 de golpe.
     *
     * <p><b>Renasia es la excepcion, y es deliberada (2026-09-03).</b> Sus rutas SI exigen sesion
     * real. El motivo no es de estilo: fuera de esas rutas, cuando no hay sesion el actor se
     * resuelve del header {@code X-Actor-Id}, que lo escribe el propio cliente. Sobre un agente
     * conversacional eso significa que cualquiera puede hablarle como si fuera otra persona, leer
     * su progreso a traves de las herramientas del agente y gastarle la cuota diaria. La regla de
     * que ninguna herramienta reciba un id de usuario por parametro protege contra que lo elija el
     * modelo; no protege contra que lo falsee el cliente. Esto ultimo si.
     *
     * <p>Se hace acotado a propósito: exigir sesion en dos rutas no obliga a migrar los otros 54
     * controllers, asi que la fase 4 sigue pendiente igual y nada mas cambia de comportamiento.
     */
    @Bean
    SecurityFilterChain apiFilterChain(HttpSecurity http, SecurityContextRepository securityContextRepository)
            throws Exception {
        http.securityMatcher("/api/v1/**")
                .cors(Customizer.withDefaults())
                // CSRF solo existe cuando el navegador manda la sesion solo, en una cookie. Aca la sesion
                // viaja en la cabecera X-Auth-Token (httpSessionIdResolver), que el navegador nunca manda
                // por su cuenta: se exige el token CSRF solo a un pedido que trae la cookie de sesion
                // (`SESSION`), que hoy no existe. Si algun dia la sesion pasa a cookie, ya queda protegida
                // sin tocar nada (antes estaba apagado del todo: CodeQL java/spring-disabled-csrf-protection).
                .csrf(csrf -> csrf.requireCsrfProtectionMatcher(SecurityConfig::traeCookieDeSesion))
                .securityContext(ctx -> ctx.securityContextRepository(securityContextRepository))
                .authorizeHttpRequests(auth -> auth
                        // ---------------------------------------------------------------------
                        // PUBLICOS: por definicion no puede haber sesion todavia.
                        // ---------------------------------------------------------------------
                        .requestMatchers("/api/v1/auth/login", "/api/v1/auth/social",
                                "/api/v1/auth/social/complete").permitAll()
                        .requestMatchers("/api/v1/auth/password/**",
                                "/api/v1/auth/email-verification/**").permitAll()
                        // El regreso de Google al conectar la cuenta de los eventos (spec 040): lo abre el navegador, sin sesion. Solo GET y solo
                        // esa ruta; se protege con el `state` de un solo uso que ata la respuesta a quien empezo la conexion.
                        .requestMatchers(HttpMethod.GET, "/api/v1/integraciones/google/callback").permitAll()
                        // El alta y sus pasos previos: por definicion no puede haber sesion
                        // todavia. Se enumeran uno a uno y POR METODO porque `POST
                        // /account-requests` (pedir cuenta) y `GET /account-requests` (la bandeja
                        // del ADMIN) comparten ruta: un unico matcher por patron abria la bandeja.
                        .requestMatchers(HttpMethod.POST, "/api/v1/account-requests",
                                "/api/v1/account-requests/check-email",
                                "/api/v1/account-requests/exists",
                                "/api/v1/account-requests/verify-email").permitAll()
                        // El solicitante consulta su propia solicitud antes de tener cuenta: la
                        // credencial es la posesion del UUID, que no es adivinable.
                        .requestMatchers(HttpMethod.GET, "/api/v1/account-requests/*/status").permitAll()
                        // Pagina web para eliminar la cuenta sin la app (D-243, Google Play): la
                        // credencial es el codigo que llega al correo. Solo esos dos POST.
                        .requestMatchers(HttpMethod.POST, "/api/v1/account-deletion/request-code",
                                "/api/v1/account-deletion/confirm").permitAll()
                        // El webhook de YCloud (spec 041): lo abre el proveedor, que no tiene sesion. Su credencial es la firma del proveedor en la cabecera, que
                        // comprueba el controller; sin ella no se procesa nada. Solo ese POST.
                        .requestMatchers(HttpMethod.POST, "/api/v1/webhooks/whatsapp").permitAll()
                        // Listar, aprobar, rechazar y borrar son operaciones de ADMIN.
                        //
                        // Sin esta linea caian en el `permitAll()` de arriba y
                        // `ActorAutenticadoArgumentResolver` resolvia el actor desde `X-Actor-Id`:
                        // con el UUID de un administrador —que viaja en respuestas normales de la
                        // API, el propio login lo devuelve— se aprobaban cuentas sin credencial
                        // alguna. Comprobado contra el backend local el 2026-09-11: un
                        // `POST /{id}/approve` SIN sesion devolvia 204 y dejaba la cuenta ACTIVA.
                        .requestMatchers("/api/v1/account-requests/**").authenticated()

                        // ---------------------------------------------------------------------
                        // LO QUE CONSUME LA APP MOVIL: exige sesion real (2026-09-05).
                        //
                        // Estas ~40 rutas se extrajeron del frontend, de las llamadas reales a
                        // `/api/v1/...`. Cerrarlas es lo que termina con la suplantacion entre
                        // aprendices: hasta ahora el actor salia del header `X-Actor-Id`, que lo
                        // escribe el cliente, asi que cualquiera que supiera el UUID de otro
                        // podia leer y escribir como esa persona. Los UUID no son secretos: 14
                        // DTOs de respuesta los devuelven (muro, ranking, testimonios, tickets).
                        //
                        // No hace falta tocar los controllers para que esto funcione:
                        // `ActorAutenticadoArgumentResolver` YA prefiere la sesion sobre el
                        // header. Al exigir `authenticated()`, el `SecurityContext` viene poblado
                        // con el usuario real y el header deja de leerse en estas rutas.
                        //
                        // Es `authenticated()` y NO un chequeo de rol TRAINEE a proposito: un
                        // mentor o un admin abren las mismas pantallas, y filtrar por rol aca los
                        // dejaria afuera. Que puede hacer cada rol lo sigue decidiendo
                        // `@RequiresPermission` + `PermissionEnforcementInterceptor`.
                        // ---------------------------------------------------------------------
                        .requestMatchers("/api/v1/auth/me", "/api/v1/auth/logout").authenticated()
                        .requestMatchers("/api/v1/home", "/api/v1/users/me/**").authenticated()
                        .requestMatchers("/api/v1/habits", "/api/v1/habit-preferences/**",
                                "/api/v1/habit-tracks/**", "/api/v1/habit-unlocks/**").authenticated()
                        // Spec 023: las categorias de habito de la formacion de la persona (la lectura de Training). La administracion de
                        // las categorias vive bajo `/api/v1/admin/**`, que ya tiene su matcher.
                        .requestMatchers("/api/v1/habit-categories").authenticated()
                        // Spec 042 (D-323): la carrera con GPS y su ruta son de la propia persona; la identidad sale de la sesión.
                        .requestMatchers("/api/v1/carreras", "/api/v1/carreras/**").authenticated()
                        // Spec 026: el diagnostico de ingreso de la persona (`/mio`). Lo decide `@RequiresPermission`; aca solo se pide sesion.
                        .requestMatchers("/api/v1/diagnostico/**").authenticated()
                        .requestMatchers("/api/v1/evidence", "/api/v1/evidence/**").authenticated()
                        .requestMatchers("/api/v1/classroom/**", "/api/v1/cursos/**",
                                "/api/v1/lecciones/**").authenticated()
                        /* `/api/v1/me/cells` es OTRA ruta, no una sub-ruta de `/me/cell`: el
                           patron `/me/cell/**` NO la cubre. Entro sin matcher con D-142
                           (2026-09-17) y quedo alcanzable sin sesion, con la identidad saliendo del
                           header `X-Actor-Id` que escribe el cliente — o sea, los grupos y el
                           padron de cualquier aprendiz con solo saber su UUID, que no es secreto.
                           Se enumeran las dos formas a proposito en vez de acortar a `/me/cell*`:
                           un comodin que abarque las dos volveria a depender de que nadie cree una
                           tercera parecida. */
                        .requestMatchers("/api/v1/wall/**", "/api/v1/chat/**",
                                "/api/v1/me/cell/**", "/api/v1/me/cells", "/api/v1/me/cells/**")
                        .authenticated()
                        /* Semaforo del aprendiz (D-168): el propio (`/me/semaforo` y su pausa) y el
                           resumen por grupos del lider (`/semaforo/**`). Se enumeran las dos formas de
                           `/me/semaforo` por el mismo motivo que `/me/cells`: `/**` no cubre la raiz.
                           Sin esto quedaban sin sesion, con la identidad saliendo de `X-Actor-Id`
                           (lo detecto `RutasCubiertasPorElFiltroTest`). Las vistas del mentor y del
                           administrador ya caen en `/mentor/**` y `/admin/**`. */
                        .requestMatchers("/api/v1/me/semaforo", "/api/v1/me/semaforo/**",
                                "/api/v1/semaforo/**")
                        .authenticated()
                        // La formacion de la sesion y la activa del personal (spec 022): el id sale de la sesion.
                        // Spec 061: denunciar, bloquear, normas de la comunidad y la bandeja de denuncias. Siempre con sesión; el permiso lo pide cada endpoint.
                        .requestMatchers("/api/v1/reports/**", "/api/v1/admin/reports/**", "/api/v1/me/blocks/**", "/api/v1/community/rules/**")
                        .authenticated()
                        .requestMatchers("/api/v1/me/formacion", "/api/v1/me/formacion/**").authenticated()
                        // «Tu Caja Renaser» (D-219): la caja propia; el id sale de la sesion.
                        .requestMatchers("/api/v1/me/caja", "/api/v1/me/caja/**").authenticated()
                        // «Mi ingreso» (spec 032): los pasos y el cronograma de pagos propios; el id sale de la sesion.
                        .requestMatchers("/api/v1/me/ingreso", "/api/v1/me/ingreso/**").authenticated()
                        // Spec 046: el sobrenombre propio en el Muro; el id sale de la sesion.
                        .requestMatchers("/api/v1/me/sobrenombre", "/api/v1/me/sobrenombre/**").authenticated()
                        // Spec 045: el recorrido de bienvenida de la propia persona; el id sale de la sesion.
                        .requestMatchers("/api/v1/me/recorrido", "/api/v1/me/recorrido/**").authenticated()
                        // D-244: el pedido de emergencia del aprendiz. Sin esta linea quedaba bajo
                        // anyRequest().permitAll() y la identidad salia del X-Actor-Id del cliente.
                        .requestMatchers("/api/v1/me/emergency-request").authenticated()
                        /* Gestion del cuerpo de mentores por el Lider de Mentores (D-241). Lo atrapo
                           RutasCubiertasPorElFiltroTest (E-481): sin esta linea las cuatro rutas
                           quedaban sin sesion y el actor salia del header X-Actor-Id. */
                        .requestMatchers("/api/v1/leadership/**").authenticated()
                        /* `/api/v1/participants/**` no aparecia en ninguna busqueda por prefijo
                           porque su controller no declara `@RequestMapping` de clase: las rutas
                           estan escritas enteras en cada metodo. Incluye
                           `PUT /participants/{id}/mentor` con ASSIGN_MENTOR, cuyo guard comprueba
                           el rol del UUID del header — reasignar mentores sin credencial. */
                        .requestMatchers("/api/v1/participants/**").authenticated()
                        /* `POST /auth/social/link` NO era un hueco: usa `sesionWeb.actorActual()`,
                           que exige sesion de verdad y no acepta el respaldo de `X-Actor-Id`. Se
                           agrega igual para que la regla sea uniforme —toda ruta de la API esta
                           cubierta por el filtro— y para que `RutasCubiertasPorElFiltroTest` no
                           tenga que llevar una lista de excepciones que alguien acabaria ampliando
                           sin pensar. Sin cambio de comportamiento: ya exigia sesion. */
                        .requestMatchers("/api/v1/auth/social/link").authenticated()
                        .requestMatchers("/api/v1/onboarding/**", "/api/v1/rocks/**",
                                "/api/v1/spirit-audio/**").authenticated()
                        // El Mapa de Renacimiento es contenido del propio aprendiz: sin sesion no
                        // se lee ni se escribe (V41, fase 3 del plan del Mapa).
                        .requestMatchers("/api/v1/mapa-renacimiento/**").authenticated()
                        // El analisis 80/20 con IA de la propia persona (spec 031). Lo atrapo RutasCubiertasPorElFiltroTest: sin esta
                        // linea la ruta quedaba sin sesion y el actor saldria del header X-Actor-Id. Las rutas de ficha cuelgan de
                        // /api/v1/mentor/** y /api/v1/leadership/**, que ya estan arriba.
                        .requestMatchers("/api/v1/analisis-80-20/**").authenticated()
                        .requestMatchers("/api/v1/tickets/**", "/api/v1/ranking/**").authenticated()
                        // Acompanamiento (SDD 001). Faltaba: sin esta linea las rutas caian fuera
                        // de la lista y llegaban al controller sin sesion, que respondia 400 al no
                        // poder resolver el actor. No filtraba datos —sin actor no hay nada que
                        // devolver— pero el cliente no puede distinguir un 400 de "peticion mal
                        // formada", y la defensa quedaba en una sola capa. Lo encontro la prueba
                        // de extremo a extremo, no un test unitario: todos pasaban en verde.
                        .requestMatchers("/api/v1/mentor/**").authenticated()
                        // Renasia ya lo exigia desde 2026-09-03, por el mismo motivo.
                        .requestMatchers("/api/v1/renasia/**").authenticated()

                        // ---------------------------------------------------------------------
                        // ADMINISTRACION (2026-09-06). Estaba en permitAll mientras el backend
                        // corria solo en la maquina del dueno, donde nadie mas llegaba. Al salir
                        // a internet eso cambia de significado: los guards de servicio
                        // (requireAdminActivo) verifican el ROL del UUID que llega en
                        // X-Actor-Id, no que quien llama SEA ese usuario — y los UUID no son
                        // secretos, catorce DTOs de respuesta los devuelven. Sin esta linea,
                        // publicar el backend es publicar un panel de administracion sin
                        // contrasena.
                        // ---------------------------------------------------------------------
                        .requestMatchers("/api/v1/admin/**").authenticated()

                        // ---------------------------------------------------------------------
                        // LO QUE SE ESCAPO POR UN MATCHER EXACTO (auditoria NFR 2026-09-06).
                        //
                        // Arriba, `"/api/v1/habits"` es una coincidencia EXACTA: cubre GET y
                        // POST del catalogo, pero NO `/api/v1/habits/{id}/rename` (PUT renombrar,
                        // DELETE quitar del plan). Y `"/api/v1/users/me/**"` cubre lo propio, pero
                        // NO `POST /api/v1/users/invite` ni `PATCH /api/v1/users/{id}/role` — que
                        // son INVITAR USUARIOS y CAMBIAR ROLES. Su guard (`requireRoleManager`)
                        // verifica el rol del UUID que llega en `X-Actor-Id`, no que quien llama
                        // sea ese usuario; y los UUID no son secretos. Era el mismo agujero que se
                        // cerro esta manana en `/api/v1/admin/**`, en dos rutas mas.
                        //
                        // Ninguna ruta publica vive bajo estos prefijos (el alta es
                        // `/account-requests`, la activacion y el reset son `/auth/**`).
                        // ---------------------------------------------------------------------
                        .requestMatchers("/api/v1/habits/**", "/api/v1/users/**").authenticated()

                        // ---------------------------------------------------------------------
                        // EL RESTO DE LO QUE TOCA DATOS DE UNA PERSONA (2026-09-06).
                        //
                        // Estas dieciseis rutas quedaron fuera de la primera lista, que se armo
                        // leyendo las llamadas del frontend: varias no se usan todavia desde la
                        // app, y por eso no aparecieron. Pero "no se usa" no es "no se alcanza" —
                        // con el backend detras de CloudFront, cualquiera puede llamarlas.
                        //
                        // Dos son las que apuran el cambio: `journal/today` es el diario personal
                        // del aprendiz y `espejo-sombra` son sus informes del Espejo. Es el dato
                        // mas intimo que guarda el producto, y se alcanzaba poniendo un UUID en un
                        // header. `phase-contracts` es la firma del Pacto de Sangre: sin esto,
                        // alguien podia firmarlo en nombre de otro.
                        // ---------------------------------------------------------------------
                        .requestMatchers("/api/v1/journal/**", "/api/v1/espejo-sombra/**",
                                "/api/v1/radar/**", "/api/v1/profile/**").authenticated()
                        .requestMatchers("/api/v1/phase-contracts/**", "/api/v1/phase-animals/**", "/api/v1/points/**",
                                "/api/v1/weekly-habit-days/**").authenticated()
                        .requestMatchers("/api/v1/notifications/**", "/api/v1/notification-preferences/**",
                                "/api/v1/push-tokens/**").authenticated()
                        .requestMatchers("/api/v1/calendar/**", "/api/v1/support-tickets/**",
                                "/api/v1/testimonios/**").authenticated()
                        .requestMatchers("/api/v1/audio-therapy/**", "/api/v1/academia/**",
                                "/api/v1/enforcer-events/**").authenticated()
                        // Spec 002 (D-267): lo apagado para la sesion y la consola Soporte TI. La consola ademas
                        // exige OPERATE_PLATFORM (estricto) y su propio token de desbloqueo.
                        .requestMatchers("/api/v1/funcionalidades/**", "/api/v1/soporte-ti/**").authenticated()

                        // ---------------------------------------------------------------------
                        // EL RESTO sigue abierto: son rutas que la app movil todavia no consume.
                        // Ya NO incluyen `/api/v1/admin/**`, que se cerro arriba al salir a
                        // internet. Lo que queda son endpoints sueltos que no exponen datos de
                        // otras personas. `/api/v1/account-requests/**` ya NO esta entre
                        // ellos: su bandeja se cerro arriba el 2026-09-11.
                        // ---------------------------------------------------------------------
                        .anyRequest().permitAll());
        return http.build();
    }

    /**
     * Sin esto, el build web de Expo (un navegador) rechaza TODA llamada cross-origin a
     * `/api/v1/**` antes de que la ruta, el metodo o el cuerpo importen — no afectaba a la
     * app nativa, pero bloqueaba el 100% del target web.
     *
     * <p>`X-Actor-Id` viaja en la lista de headers permitidos porque es, por ahora, el
     * mecanismo de identidad (temporal, ver nota de los controllers); `Authorization` ya
     * queda habilitado para cuando el JWT real lo reemplace, asi que ese cambio no obliga
     * a tocar esta clase de nuevo. `X-Auth-Token` es el id de sesion por header
     * ({@link #httpSessionIdResolver()}): va en {@code allowedHeaders} porque el build web
     * lo MANDA en cada request, y en {@code exposedHeaders} porque despues de {@code /login}
     * el JS del navegador necesita LEER ese header de la respuesta para poder guardarlo — sin
     * exponerlo, `fetch` desde un origen cruzado lo esconde aunque el header viaje igual. Lo mismo vale
     * para {@code Retry-After} (spec 050): el 429 del limite por cuenta lo manda y la app web lo respeta.
     */
    @Bean
    CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(origenesPermitidos);
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        // X-Consola-Token, X-Reautenticacion e If-None-Match / ETag: la consola Soporte TI y la lectura de
        // interruptores con 304 desde el build web (spec 002, contrato §6).
        config.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Actor-Id", "X-Auth-Token",
                "X-Consola-Token", "X-Reautenticacion", "If-None-Match"));
        // Retry-After (spec 050, FR-015 y FR-020): el 429 del límite por cuenta dice cuánto esperar y el build web, que es de otro origen, no
        // la puede leer si no se expone (no es una cabecera de respuesta «segura» de CORS).
        config.setExposedHeaders(List.of("X-Auth-Token", "ETag", "Retry-After"));
        config.setAllowCredentials(true);
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/v1/**", config);
        return source;
    }

    /** ¿El pedido trae la cookie de sesion de Spring Session? Solo ese caso necesita CSRF (ver {@code apiFilterChain}). */
    static boolean traeCookieDeSesion(jakarta.servlet.http.HttpServletRequest request) {
        jakarta.servlet.http.Cookie[] cookies = request.getCookies();
        if (cookies == null) return false;
        for (jakarta.servlet.http.Cookie cookie : cookies) {
            if ("SESSION".equals(cookie.getName())) return true;
        }
        return false;
    }
}
