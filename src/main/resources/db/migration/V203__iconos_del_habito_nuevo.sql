-- V203 — Cinco claves nuevas en el catálogo de íconos de hábito (rediseño de Entrenar, 2026-12-21; D-372)
--
-- Qué problema resuelve
-- ---------------------
-- En «Nuevo hábito» la app muestra 23 dibujos y la persona elige uno. Lo elegido se guarda en `habitos.icono_clave`, que tiene
-- una FK a `iconos_habito(clave)`. Cinco de esos dibujos no tenían clave propia (Despertar, Descanso profundo, Audioterapia,
-- Ritual de domingo e Hidratación), así que la app solo podía guardar la más parecida: quien elegía «Despertar» guardaba
-- `SLEEP` y después veía el dibujo de Dormir. Lo que se elige tiene que ser lo que se ve.
--
-- Por qué no se reusa lo que ya hay
-- ---------------------------------
--   · Las claves existentes ya tienen su dibujo: `SLEEP` es Dormir, `PODCAST` la Pastilla Renacer, `RITUAL_MORNING` el ritual de la mañana y
--     `WATER` el agua tibia con limón. Compartirlas es justamente el problema.
--   · `habitos.clave_sistema` no sirve: identifica a los hábitos del catálogo (es UNIQUE) y un hábito propio no la lleva.
--   · Guardar el nombre del dibujo en otra columna duplicaría la identidad que `icono_clave` ya da.
--
-- Por qué estos nombres
-- ---------------------
-- Siguen la convención del catálogo (V1): mayúsculas, en inglés, y dicen qué es, no cómo se dibuja. `WAKE_UP` es el mismo nombre que
-- Despertar ya tiene como `clave_sistema` (V26); son columnas distintas y no chocan. `RITUAL_SUNDAY` continúa la serie `RITUAL_*`.
--
-- Qué NO cambia
-- -------------
-- No toca ningún hábito: los del programa conservan su clave. Una versión anterior de la app que reciba una clave que no conoce
-- pinta el ícono de la dimensión, como ya hacía con cualquier clave nueva.
--
-- Revertir: `DELETE FROM renaser.iconos_habito WHERE clave IN ('WAKE_UP','DEEP_REST','AUDIO_THERAPY','RITUAL_SUNDAY','HYDRATION');`
-- (la FK es ON DELETE SET NULL: un hábito que la use se queda sin ícono propio, no se borra).

SET search_path TO renaser, public;

INSERT INTO iconos_habito (clave, nombre) VALUES
    ('WAKE_UP', 'Despertar'),
    ('DEEP_REST', 'Descanso profundo'),
    ('AUDIO_THERAPY', 'Audioterapia'),
    ('RITUAL_SUNDAY', 'Ritual de domingo'),
    ('HYDRATION', 'Hidratación')
ON CONFLICT (clave) DO NOTHING;
