-- V206 — Preferencia «seguir recibiendo los avisos de mis hábitos» para quien terminó su programa (spec 065, D-378)
--
-- Por qué se toca la base: la elección vive en `preferencias_notificacion`, cuya llave es el tipo. Sin fila está APAGADA, así que
-- quienes ya terminaron quedan sin esos avisos desde el despliegue sin escribir ni borrar ningún dato. Mismo criterio que V166 y V200.
--
-- Va sola porque ALTER TYPE ... ADD VALUE no se puede usar en la misma transacción que lo estrena.

SET search_path TO renaser, public;

ALTER TYPE tipo_notificacion ADD VALUE IF NOT EXISTS 'HABITOS_TRAS_TERMINAR';
