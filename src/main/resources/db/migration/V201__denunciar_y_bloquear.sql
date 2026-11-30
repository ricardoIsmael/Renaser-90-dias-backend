-- V201 — Denunciar y bloquear en Comunidad y el chat (spec 061)
--
-- Por qué se toca la base: la norma 1.2 de la App Store y la política de Contenido Generado por Usuarios de Google Play exigen que una persona pueda
-- denunciar contenido de otras, bloquear a quien abusa y aceptar unas normas antes de participar. Hoy no hay dónde guardar nada de eso: `mensajes.oculto`
-- existe pero ningún endpoint lo usa, y no hay una sola tabla de denuncias, bloqueos ni aceptaciones. Se reutiliza lo que ya hay (las columnas `oculta` /
-- `oculto` de publicaciones, comentarios y mensajes, las notificaciones y las cuentas suspendidas) y solo se suman cuatro tablas, todas nuevas y aditivas:
--
--  · `denuncias`: un caso por objeto denunciado (publicación, comentario, mensaje o persona), con una copia del texto para que el caso sobreviva a un borrado.
--  · `denunciantes_de_caso`: quién denunció y por qué. Es el ÚNICO lugar donde queda la identidad de quien denuncia; ninguna API la devuelve (spec 061, FR-016).
--  · `bloqueos_de_personas`: bloquear y silenciar son la misma relación con dos tipos; el estado «en pausa» NO se guarda, se calcula al leer.
--  · `aceptaciones_de_normas`: quién aceptó qué versión de las normas.
--
-- Por qué texto con CHECK y no tipos enum de Postgres: los valores de una lista cerrada que el dueño todavía puede ajustar (motivos, acciones) cambian con un
-- CHECK nuevo, sin el `ALTER TYPE ... ADD VALUE` que obliga a una migración aparte (V109, V154, V166, V200). Los umbrales (3 denuncias, 24 h, 20 al día), las
-- normas y las palabras NO van en la base: son configuración (`renaser.moderacion.*`) y recursos, y cambian sin migración.
--
-- Borrado de cuenta: todas las llaves a `usuarios` son ON DELETE CASCADE (la persona denunciada o bloqueada, quien bloquea, quien acepta) o SET NULL (quien
-- denunció: el caso sigue contando sin su identidad, spec 061 FR-029 y SC-009). Por eso no hace falta tocar `BorradoDeDatosDeCuenta`.

SET search_path TO renaser, public;

CREATE TABLE denuncias (
    id                     uuid        PRIMARY KEY,
    formacion              text        NOT NULL,
    tipo                   text        NOT NULL CHECK (tipo IN ('PUBLICACION', 'COMENTARIO', 'MENSAJE', 'PERSONA')),
    objetivo_id            uuid        NOT NULL,
    conversacion_id        uuid        NULL,
    autor_objetivo_id      uuid        NULL REFERENCES usuarios (id) ON DELETE CASCADE,
    copia_texto            text        NULL,
    copia_media_ruta       text        NULL,
    copia_contexto         jsonb       NULL,
    prioridad              smallint    NOT NULL DEFAULT 1 CHECK (prioridad IN (0, 1)),
    estado                 text        NOT NULL DEFAULT 'ABIERTA' CHECK (estado IN ('ABIERTA', 'RESUELTA', 'DESESTIMADA')),
    accion                 text        NULL CHECK (accion IN ('OCULTAR', 'ELIMINAR', 'SUSPENDER', 'DESESTIMAR', 'YA_OCULTO', 'CUENTA_SUSPENDIDA')),
    creada_en              timestamptz NOT NULL,
    vence_en               timestamptz NOT NULL,
    recordada_mitad_en     timestamptz NULL,
    recordada_vence_en     timestamptz NULL,
    resuelta_en            timestamptz NULL,
    resuelta_por           uuid        NULL REFERENCES usuarios (id) ON DELETE SET NULL,
    ocultada_sola          boolean     NOT NULL DEFAULT false,
    CHECK ((estado = 'ABIERTA') = (accion IS NULL))
);

-- Un solo caso abierto por objeto: dos denuncias a la vez sobre lo mismo se juntan en un caso (idempotencia, FR-004 y FR-005).
CREATE UNIQUE INDEX denuncias_caso_abierto_uk ON denuncias (tipo, objetivo_id) WHERE estado = 'ABIERTA';
CREATE INDEX denuncias_bandeja_idx ON denuncias (estado, prioridad, vence_en);
CREATE INDEX denuncias_objetivo_idx ON denuncias (tipo, objetivo_id);

CREATE TABLE denunciantes_de_caso (
    id              uuid        PRIMARY KEY,
    denuncia_id     uuid        NOT NULL REFERENCES denuncias (id) ON DELETE CASCADE,
    denunciante_id  uuid        NULL REFERENCES usuarios (id) ON DELETE SET NULL,
    motivo          text        NOT NULL CHECK (motivo IN ('ACOSO', 'SEXUAL', 'VIOLENCIA', 'SPAM', 'PRIVACIDAD', 'MENOR_DE_EDAD', 'SEGURIDAD', 'OTRO')),
    detalle         text        NULL,
    peso            smallint    NOT NULL DEFAULT 1 CHECK (peso IN (0, 1)),
    creada_en       timestamptz NOT NULL
);

-- «Una denuncia por persona y caso»; con `denunciante_id` NULL (cuenta borrada) Postgres no choca entre varias filas.
CREATE UNIQUE INDEX denunciantes_uno_por_caso_uk ON denunciantes_de_caso (denuncia_id, denunciante_id);
CREATE INDEX denunciantes_de_quien_idx ON denunciantes_de_caso (denunciante_id, creada_en);

CREATE TABLE bloqueos_de_personas (
    bloqueador_id  uuid        NOT NULL REFERENCES usuarios (id) ON DELETE CASCADE,
    bloqueado_id   uuid        NOT NULL REFERENCES usuarios (id) ON DELETE CASCADE,
    tipo           text        NOT NULL DEFAULT 'BLOQUEO' CHECK (tipo IN ('BLOQUEO', 'SILENCIO')),
    creado_en      timestamptz NOT NULL,
    PRIMARY KEY (bloqueador_id, bloqueado_id, tipo),
    CHECK (bloqueador_id <> bloqueado_id)
);
CREATE INDEX bloqueos_bloqueado_idx ON bloqueos_de_personas (bloqueado_id);

CREATE TABLE aceptaciones_de_normas (
    usuario_id   uuid        NOT NULL REFERENCES usuarios (id) ON DELETE CASCADE,
    version      smallint    NOT NULL,
    aceptada_en  timestamptz NOT NULL,
    PRIMARY KEY (usuario_id, version)
);
