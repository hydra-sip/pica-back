-- La nómina suma jugadores recién cuando aceptan: el capitán invita y cada uno acepta o rechaza su lugar. Lo que
-- ya existe queda aceptado. Un reemplazo también espera a que el que entra acepte; hasta entonces no toca la nómina.
ALTER TABLE nomina ADD COLUMN aceptada_en TIMESTAMPTZ;
UPDATE nomina SET aceptada_en = creado_en;

ALTER TABLE reemplazo ADD COLUMN aceptado_en TIMESTAMPTZ;
UPDATE reemplazo SET aceptado_en = creado_en;

-- un solo reemplazo pendiente por jugador que entra en cada inscripción
CREATE UNIQUE INDEX uq_reemplazo_pendiente_entra
    ON reemplazo (inscripcion_id, entra_usuario_id) WHERE aceptado_en IS NULL;

ALTER TABLE notificacion DROP CONSTRAINT ck_notificacion_tipo;
ALTER TABLE notificacion
    ADD CONSTRAINT ck_notificacion_tipo CHECK (tipo IN ('RIVAL_ASIGNADO', 'CHECKIN_ABIERTO', 'CRUCE_INICIADO',
                                                        'RECLAMO_RESUELTO', 'TORNEO_REPROGRAMADO',
                                                        'REPROGRAMACION_POR_VENCER', 'INSCRIPTOS_BAJO_EL_MINIMO',
                                                        'REPROGRAMACION_RESUELTA', 'RESULTADO_OBJETADO',
                                                        'INVITACION_NOMINA', 'INVITACION_RESPONDIDA'));
