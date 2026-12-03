-- V202 — Índice parcial de los registros de hábito sin terminar (plan de escala, parte 2, R1; issue #203)
--
-- Qué problema resuelve
-- ---------------------
-- Dos consultas de `registros_habito` buscan solo lo que está sin terminar y hoy no tienen un índice que lo diga:
--
--   · Pendientes vencidos (`PendientesVencidosJdbcAdapter`, la expiración): `estado = 'PENDIENTE' AND fecha_ejecucion < :tope AND participante_id >
--     :despuesDe ORDER BY participante_id LIMIT`. Por el ORDER BY + LIMIT el planificador recorre `registros_dia_idx` ENTERO filtrando el estado.
--     Medido con 10.000 aprendices (15,5 M de registros): 2.521 ms y ~9 GB leídos para devolver 59 filas. Crece con toda la historia.
--   · Barrido de avisos cada 5 minutos (`participantesConRegistrosSinTerminarEntre`, H-05): bitmap sobre `registros_estado_idx`, 289.036 filas, 234 ms.
--
-- Con este índice: 0,8 ms y 20 ms (solo índice). Pesa 2,8 MB con 10.000 personas (lo sin terminar es hoy y mañana), contra 102 MB de
-- `registros_estado_idx`. Costo: +17 % de WAL al insertar la jornada, 0 al completar (la fila sale del índice).
--
-- Por qué un índice nuevo y no cambiar uno existente
-- --------------------------------------------------
-- `registros_dia_idx (participante_id, fecha_ejecucion)` es el de «mi día» y lo necesitan todas las lecturas por persona; volverlo parcial las rompería.
-- `registros_estado_idx (estado, fecha_ejecucion)` NO se borra acá: el informe pide mirar antes su `idx_scan` en producción (puede haber otra consulta por
-- estado y fecha). Nombre: `registros_` como los demás índices de la tabla, y `sin_terminar` porque es lo que guarda (PENDIENTE y EN_CURSO).
--
-- CONCURRENTLY: no bloquea las escrituras de `registros_habito` mientras se arma (la tabla se escribe todo el día). No puede ir dentro de una
-- transacción: por eso este script tiene UNA sola sentencia y ningún SET (el nombre va con el esquema). Flyway detecta en PostgreSQL que
-- `CREATE INDEX CONCURRENTLY` no es transaccional y corre el script sin transacción; si hubiera otra sentencia transaccional en el mismo archivo
-- fallaría por mezclar las dos (`mixed` está apagado).
--
-- Si falla a la mitad deja un índice INVALID y la migración queda fallida: `DROP INDEX CONCURRENTLY renaser.registros_sin_terminar_idx;`, `flyway
-- repair` y se repite. Revertir: `DROP INDEX CONCURRENTLY renaser.registros_sin_terminar_idx;`.

CREATE INDEX CONCURRENTLY IF NOT EXISTS registros_sin_terminar_idx
    ON renaser.registros_habito (participante_id, fecha_ejecucion)
    WHERE estado IN ('PENDIENTE', 'EN_CURSO');
