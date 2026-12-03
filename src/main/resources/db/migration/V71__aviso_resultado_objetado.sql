-- El aviso de un resultado objetado va al centro de notificaciones (PICA-491): al organizador y a los árbitros que
-- aceptaron con permiso para resolver objeciones, con el enlace a las objeciones del torneo.
ALTER TABLE notificacion DROP CONSTRAINT ck_notificacion_tipo;
ALTER TABLE notificacion
    ADD CONSTRAINT ck_notificacion_tipo CHECK (tipo IN ('RIVAL_ASIGNADO', 'CHECKIN_ABIERTO', 'CRUCE_INICIADO',
                                                        'RECLAMO_RESUELTO', 'TORNEO_REPROGRAMADO',
                                                        'REPROGRAMACION_POR_VENCER', 'INSCRIPTOS_BAJO_EL_MINIMO',
                                                        'REPROGRAMACION_RESUELTA', 'RESULTADO_OBJETADO'));
