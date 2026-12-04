-- Las ventas de rifas en el backoffice (listado y descarga) van con RIFA_ADMINISTRAR (V31). Además de ADMINISTRADOR y
-- SUPER_USUARIO, ahora lo tiene SOPORTE.
INSERT INTO rol_permiso (rol_id, permiso_id)
SELECT r.id, p.id
FROM rol r, permiso p
WHERE r.nombre = 'SOPORTE'
  AND p.codigo = 'RIFA_ADMINISTRAR';
