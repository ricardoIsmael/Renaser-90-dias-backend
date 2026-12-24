-- V204 — La Pastilla Renacer, libre todo el día y sin quedarse sin audio (decisiones del dueño, 2026-12-24; D-375 y D-376)
--
-- 1. El hábito cerraba a las 12:00 del catálogo (15:10 con la extensión y la gracia): quien lo hacía en la tarde quedaba sin puntos y vencido, aunque el audio
--    ya valga todo el día. Pasa a cerrar a las 23:50, el último límite útil del día (`VentanaDelDia.ULTIMA_HORA_LIMITE`).
-- 2. Al terminar el catálogo la Pastilla vuelve a empezar. `vuelta` distingue un recorrido del otro para no pisar lo que la persona ya respondió.
--
-- Solo cambia lo que tenía el límite de fábrica (12:00). No toca registros ni puntos ya dados.

SET search_path TO renaser, public;

UPDATE horarios_habito
   SET hora_limite = '23:50', actualizado_en = now()
 WHERE hora_limite = '12:00'
   AND habito_id IN (SELECT id FROM habitos WHERE clave_sistema = 'PASTILLA_RENACER');

UPDATE preferencias_horario
   SET hora_limite = '23:50', actualizado_en = now()
 WHERE hora_limite = '12:00'
   AND habito_id IN (SELECT id FROM habitos WHERE clave_sistema = 'PASTILLA_RENACER');

UPDATE habitos
   SET descripcion = 'Audio diario de Espíritu: escúchalo y responde las dos preguntas durante el día.', actualizado_en = now()
 WHERE clave_sistema = 'PASTILLA_RENACER'
   AND descripcion LIKE '%antes del mediodía%';

ALTER TABLE registros_espiritu
    ADD COLUMN vuelta smallint NOT NULL DEFAULT 1 CHECK (vuelta >= 1);

ALTER TABLE registros_espiritu
    DROP CONSTRAINT registros_espiritu_participante_id_dia_key;

ALTER TABLE registros_espiritu
    ADD CONSTRAINT registros_espiritu_participante_vuelta_dia_key UNIQUE (participante_id, vuelta, dia);

COMMENT ON COLUMN registros_espiritu.vuelta IS 'Qué recorrido del catálogo de audios es: 1 el primero, 2 al volver a empezar (D-376)';
