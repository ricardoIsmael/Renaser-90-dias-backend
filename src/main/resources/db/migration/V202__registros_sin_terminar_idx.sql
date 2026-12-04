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
-- Sin CONCURRENTLY (como V163): con CONCURRENTLY el CI se colgó 45 minutos. Flyway toma su candado de migraciones dentro de una transacción
-- (`postgresql.transactional.lock`, activo por defecto) y `CREATE INDEX CONCURRENTLY` espera a que terminen TODAS las transacciones abiertas,
-- incluida la de ese candado: se esperan mutuamente para siempre. En producción el despliegue se habría colgado igual. Hoy `registros_habito`
-- es chica (la base entera ocupa ~2,6 GB): armar el índice bloquea las escrituras de la tabla unos segundos durante el despliegue, que ya corta
-- el servicio. Si la tabla crece al punto en que esos segundos importen, el camino es apagar el candado transaccional de Flyway
-- (`spring.flyway.postgresql.transactional-lock: false`) y entonces sí usar CONCURRENTLY en una migración propia.
--
-- Revertir: `DROP INDEX IF EXISTS renaser.registros_sin_terminar_idx;`.

SET search_path TO renaser, public;

CREATE INDEX IF NOT EXISTS registros_sin_terminar_idx
    ON renaser.registros_habito (participante_id, fecha_ejecucion)
    WHERE estado IN ('PENDIENTE', 'EN_CURSO');
