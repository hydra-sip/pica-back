-- El lock de las tareas programadas (PICA-515): con varias réplicas de la API, cada tarea corre en una sola a la vez.
-- La tabla es la que pide ShedLock (JdbcTemplateLockProvider); los tiempos son los de la base (usingDbTime).
CREATE TABLE IF NOT EXISTS shedlock (
    name       VARCHAR(64)  NOT NULL PRIMARY KEY,
    lock_until TIMESTAMP    NOT NULL,
    locked_at  TIMESTAMP    NOT NULL,
    locked_by  VARCHAR(255) NOT NULL
);
