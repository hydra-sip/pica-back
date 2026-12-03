# Estrategia de testing de PICA

Cómo se prueba PICA, qué herramienta se usa en cada nivel y por qué, qué corre en el CI y cómo correr cada cosa en local. Abarca los tres repos: `pica-back`, `pica-web` y `pica-contracts`.

## La pirámide

La forma que buscamos es la de la pirámide de Mike Cohn: muchos tests rápidos y aislados abajo, menos de integración en el medio y pocos E2E arriba. La referencia es el 70/20/10 que propone el Google Testing Blog («Just Say No to More End-to-End Tests», 2015). El mismo artículo aclara que la mezcla exacta depende de cada equipo y que lo que importa es mantener la forma. *Software Engineering at Google* (cap. 11) habla de 80/15/5.

- **Base**: unitarios, controllers con MockMvc y los de Vitest. Ninguno usa base de datos ni red, y no necesitan el sistema levantado.
- **Medio**: integración contra Postgres real.
- **Arriba**: los E2E de Playwright, solo de los flujos donde se mueve plata o se decide un resultado. Son los más lentos y los más frágiles, así que no se usan para probar lo que se puede probar más abajo (el «cono de helado»).

| Nivel | Tests | Proporción |
|---|---|---|
| Base (unitarios, MockMvc y Vitest) | 3.053 | 81 % |
| Integración | 681 | 18 % |
| E2E | 22 | 1 % |

Antes la integración del back pesaba casi lo mismo que la base: 1.385 casos contra 1.458. Muchos de esos tests de integración probaban reglas que no dependen de la base: una validación, un cálculo, un código de error. El 03/12/2026 se pasaron a unitarios, con los repositorios mockeados: la integración bajó a 681 casos. Además se sumaron 363 unitarios de las funciones puras del front.

**Qué sigue en integración**: lo que solo se prueba en serio contra Postgres:
- el SQL nativo, los CHECK y los índices parciales;
- los bloqueos (`FOR UPDATE`) y la concurrencia;
- las consultas con filtros, orden y paginado;
- los listeners `AFTER_COMMIT`;
- el camino feliz de cada flujo de plata, que termina verificando `BalanceCero`.

Cada test de integración tarda unos milisegundos, porque comparten el contenedor de Postgres y se deshacen con un rollback.

| Nivel | Repo | Herramienta | Tests | Tiempo en el CI |
|---|---|---|---|---|
| E2E (sistema levantado) | pica-web | Playwright (y axe para accesibilidad) | 22 | ~3 min, en paralelo con Vitest |
| Integración (con base real) | pica-back | Spring Boot Test + Testcontainers (Postgres 16) | 681 en 109 clases | ~7 min, los tres niveles del back juntos |
| Controllers (HTTP, sin base) | pica-back | `@WebMvcTest` + MockMvc | 412 en 51 clases | |
| Unitarios | pica-back | JUnit 5 + Mockito + AssertJ | 1.662 en 191 clases | |
| Funciones puras, componentes y páginas | pica-web | Vitest + Testing Library + MSW | 979 en 104 archivos | ~3 min, con el lint y el build |
| Contrato inteligente | pica-contracts | Foundry (unitarios, fuzz, invariantes e integración) | 80 | ~2 min, con cobertura y Slither |

Cantidades al 03/12/2026, contadas como las corre cada herramienta (un `@ParameterizedTest` cuenta un caso por fila): back 2.755 casos (`./mvnw verify`), front 979 (`npm test`) y 22 E2E (`npm run e2e`: 17 de flujos y 5 de accesibilidad). Los 80 de Foundry quedan aparte, porque prueban otro sistema.

## Qué se usa en cada nivel y por qué

### pica-back
- **Unitarios (JUnit 5, Mockito, AssertJ)**: toda regla que no dependa de la base. Entran los cálculos, las validaciones, el armado de un mail y qué hace un listener cuando falla el SMTP. También los servicios, con los repositorios mockeados: qué excepción tiran, con su `CodigoError` y su status, qué devuelven y qué guardan (`ArgumentCaptor`). Mockito solo reemplaza a los colaboradores, nunca lo que se prueba. Si un servicio necesita más de unos 8 mocks, o los stubs terminan repitiendo la implementación, el test se queda en integración.
- **Controllers (`@WebMvcTest` + MockMvc)**: el contrato HTTP sin levantar la base. Cubre el código de estado, la forma del JSON, el `ProblemDetail` con su `codigo`, y el 401 y el 403 por permiso (`@WithMockUser(authorities = ...)`). Un controller se prueba siempre por HTTP, nunca llamando al método.
- **Integración (`@SpringBootTest` o `@DataJpaTest` + Testcontainers)**: lo que necesita la base para probarse en serio, con el servicio contra la base real (Postgres 16 en Docker, el mismo motor que en producción) y las migraciones de Flyway. Hay SQL nativo, CHECKs, índices parciales, bloqueos (`FOR UPDATE`) y baja lógica, y eso solo se prueba en serio contra Postgres: no se usa H2 ni repositorios mockeados. Cada test corre en una transacción que se deshace al final. Los flujos de plata además verifican al final que el balance cierre (`BalanceCero`).
- **Concurrencia**: veinte pagos por el último lugar, cargas con la misma referencia y retiros simultáneos, con hilos reales contra la base.
- **Cobertura**: JaCoCo, con un mínimo de 70 % de líneas que corta el build. Hoy: 95,9 % de líneas y 86,1 % de ramas.

### pica-web
- **Vitest, funciones puras**: las validaciones, la economía del torneo, el recálculo del sorteo para la verificación pública, los reducers de cripto y los formatos se prueban sueltos, con su `*.test.ts` al lado.
- **Vitest + Testing Library + MSW**: se renderiza la ruta real (`renderRuta`) y la API se contesta con los handlers de MSW, que siguen el contrato (`openapi.yaml`). Se busca por rol y texto accesible, como lo usa una persona, y se prueba lo que se ve y lo que se manda al back, no el estado interno de los componentes.
- **Playwright (E2E)**: el front compilado sin mocks contra el back real (la imagen de `dev` con el seed). Cubre:
  - el login de cada rol;
  - la inscripción pagando con saldo;
  - un torneo de punta a punta hasta el premio;
  - la rifa con el sorteo verificado en el portal público;
  - la cancelación con gastos aprobada por soporte;
  - el acceso al backoffice por permisos.

  Usa Page Objects (`e2e/pages/`), y los datos de cada test se arman por la API (`e2e/support/datos.ts`), no con clics. Cada test crea lo suyo con un sufijo único, así no dependen del orden.

### pica-contracts
- **Foundry**: tests unitarios del contrato `PasarelaCargas` y fuzzing de los montos y las referencias. Además hay invariantes: el saldo del contrato cubre lo cargado menos lo retirado, y solo figuran pagadas las referencias que se pagaron. Y tests de integración (varios pagadores con retiros parciales, una devolución que intenta reentrar) y del script de deploy. La pasarela pide más del 90 % de cobertura; hoy es del 100 % de líneas, sentencias, ramas y funciones (`forge coverage`). El análisis estático corre con Slither.

## Qué corre en el CI

| Repo | Job | Cuándo | Qué hace | ¿Obligatorio para mergear? |
|---|---|---|---|---|
| pica-back | `verify` | cada PR y cada push a dev y main | `./mvnw verify`: todos los tests y el mínimo de JaCoCo | sí, a dev y a main |
| pica-back | `imagen` | después de `verify` | construye la imagen Docker; en dev además la publica en GHCR | sí, a dev y a main |
| pica-back | `migraciones` | cada PR | que las migraciones nuevas sigan a la última de dev, sin números repetidos | sí, a dev |
| pica-back | `contrato` | cada push a dev, después del deploy | la prueba de humo del contrato contra staging (`scripts/prueba-de-humo.sh`) | no: corre después del merge |
| pica-web | `verify` | cada PR y cada push a dev y main | lint (sin warnings), Vitest y build | sí, a dev y a main |
| pica-web | `imagen` | después de `verify` | construye la imagen; en dev además la publica | sí, a dev y a main |
| pica-web | `e2e` | cada PR y cada push a dev y main, en paralelo con `verify` | Playwright contra el back de dev; si falla, sube el reporte, las trazas y el log del back | todavía no: deja el PR en rojo, pero falta sumarlo a la protección de la rama |
| pica-contracts | `contratos` | cada PR y cada push | `forge fmt --check`, build, tests, cobertura de al menos 90 % y Slither | sí, a dev |

Los reportes quedan como artifacts del run: `jacoco` y `surefire-reports` en el back, y `playwright-report` en el front.

## Cómo correr cada nivel en local

```bash
# pica-back (necesita Docker para Testcontainers)
./mvnw verify                          # todo, con la cobertura en target/site/jacoco/index.html
./mvnw test -Dtest=CargaIntegracionTest
./mvnw test -Dtest='CargaIntegracionTest#cargaExitosaViaEndpointAcreditaSaldoYRegistraMovimiento'

# pica-web
npm test                               # Vitest
npx vitest src/torneos                 # una carpeta, en modo watch
npx playwright install chromium        # una vez
npm run e2e:back && npm run e2e        # E2E: el back en Docker y los tests headless
npx playwright show-report             # el reporte, con capturas y trazas de lo que falló

# pica-contracts
forge test -vvv
forge coverage --report summary --no-match-coverage '^(test|script)/'
```

## No funcionales: carga y accesibilidad (PICA-441)

### Carga con k6
`carga/pica.js` mide los tres caminos con más tráfico, con usuarios virtuales en paralelo:
- **Catálogo público**: 20 usuarios pidiendo la primera página durante 30 s.
- **Inscripción a un torneo**: 60 jugadores distintos, de a 10 a la vez. Cada uno crea el borrador, confirma y paga con saldo.
- **Compra de números de una rifa**: 60 compras de a 10 a la vez. Cada una reserva un número distinto y lo paga.

Los umbrales son p95 menor a 500 ms en cada escenario y menos del 1 % de errores. Se corre contra un ambiente local o de prueba, nunca contra producción, porque crea usuarios y carga saldo:

```bash
# con el back de pica-web/e2e/docker-compose.yml levantado (npm run e2e:back)
docker run --rm --network host -u "$(id -u)" -v "$PWD/carga:/carga" grafana/k6:1.8.1 run \
  --summary-export /carga/resultado.json /carga/pica.js
```

Resultado del 20/11/2026, con la API y Postgres en Docker en una notebook:

| Escenario | Pedidos | p95 | Máximo | Umbral |
|---|---|---|---|---|
| Catálogo | ~97.700 en 30 s | 12 ms | 119 ms | cumple |
| Inscripción (alta, confirmación y pago) | 180 | 93 ms | 120 ms | cumple |
| Compra de rifa (reserva y pago) | 120 | 117 ms | 174 ms | cumple |
| Errores | 0 de 98.227 | | | cumple (< 1 %) |

Los 60 pagos de inscripción y las 60 compras se hicieron en paralelo, sin errores ni dobles cobros. Es un ambiente local: sirve para encontrar cuellos de botella (ninguno) y comparar versiones, no como número de producción, que depende de Railway y Supabase.

### Accesibilidad con axe
`pica-web/e2e/tests/accesibilidad.spec.ts` pasa [axe](https://github.com/dequelabs/axe-core) (WCAG 2.1 A y AA) por el login, el catálogo, la ficha de un torneo, el portal de verificación y la billetera, y falla si encuentra una violación seria o crítica. Corre en el CI con los demás E2E y adjunta al reporte todo lo que encontró.

- **Corregido**: el filtro de estado del catálogo era un `select` sin etiqueta (crítico: un lector de pantalla no dice para qué es). Ahora tiene `aria-label="Estado del torneo"`.
- **Pendiente, el contraste de color (serio)**: los colores del tema no llegan al 4,5:1 de AA sobre fondo blanco:
  - el verde de los badges (`#10b981`, 2,4:1);
  - el botón esmeralda con texto blanco (2,5:1);
  - el amarillo del aviso de perfil incompleto (`#f59e0b`, 2,1:1);
  - el celeste de los badges (`#0284c7`, 3,8:1);
  - el gris de los textos secundarios (`#8796a6`, 3,0:1).

  Se arregla oscureciendo esos tokens en el CSS, así que queda excluido del test (`REGLAS_PENDIENTES`) hasta que se cambien. Cualquier otra violación seria hace fallar el CI.

## Cómo se arma un test

Cada test tiene tres partes separadas por una línea en blanco: **Arrange** (los datos), **Act** (una sola acción, la que se prueba) y **Assert** (lo que tiene que pasar, con valores concretos). El nombre dice qué se prueba, en castellano y como una regla de negocio. Por ejemplo, `ParametrosPlataformaIntegracionTest`:

```java
@ParameterizedTest(name = "{0} = {1} no entra")
@CsvSource({
        "MARGEN_CIERRE_INICIO_MIN, 1.5",
        "MARGEN_CIERRE_INICIO_MIN, -1",
        "GASTOS_ADMINISTRATIVOS, 101",
        "GASTOS_ADMINISTRATIVOS, -0.01"
})
void unValorFueraDeRangoLoRechazaLaBase(String clave, BigDecimal valor) {
    assertThatThrownBy(() -> jdbc.update("UPDATE parametro_plataforma SET valor = ? WHERE clave = ?", valor, clave))
            .isInstanceOf(DataIntegrityViolationException.class);
}
```

Y un E2E (`e2e/tests/inscripcion.spec.ts`):

```ts
test('inscribirse a un torneo pagando con saldo deja el total retenido en custodia', async ({ admin, organizador, request, sesionDe }) => {
  const torneo = await torneoPublicado(organizador);                         // Arrange, por la API
  const jugador = await jugadorConSaldo(admin, request, 'inscripto', 5000);
  const page = await sesionDe(jugador.username);
  const ficha = new FichaTorneoPage(page);
  const billetera = new BilleteraPage(page);

  await ficha.abrir(torneo.slug);                                            // Act, por la UI
  await ficha.inscribirmePagandoConSaldo();

  await expect(ficha.confirmada).toBeVisible();                              // Assert, con montos exactos
  await billetera.abrir();
  await billetera.esperarSaldo('Disponible', 3900);
  await billetera.esperarSaldo('Retenido (en custodia)', 1100);
});
```

## Antipatrones que revisamos (PICA-440)

La suite se revisó contra estos antipatrones; el detalle de lo que se cambió está en el PR de PICA-440.

| Antipatrón | Qué hacemos en cambio |
|---|---|
| Test sin assert | Siempre un assert o un `verify`; si lo que se prueba es que no falla, `assertThatCode(...).doesNotThrowAnyException()` |
| Assert genérico (`isNotEmpty`, `isPositive`, `toBeTruthy`, `>= 0`) | El valor esperado exacto |
| Calcular el esperado repitiendo la lógica del método | El número escrito a mano, con un comentario de dónde sale |
| Probar el comportamiento de un mock | Mockito solo para lo externo; se prueba el resultado de la unidad |
| `InOrder` cuando importa el resultado | Se verifica el estado final |
| `try/catch` para esperar una excepción | `assertThatThrownBy` / `assertThrows` (el `try/catch` queda solo para juntar resultados de hilos) |
| Nombres como `testCaminoFeliz` | Un nombre que diga la regla: `unTorneoDadoDeBajaNoSeConfirma` |
| Controller llamado como un método | MockMvc, por HTTP |
| SQL nativo contra H2 o un mock | Testcontainers con Postgres |
| El mismo test copiado con otro valor | `@ParameterizedTest` en el back, `test.each` en Vitest |
| `waitForTimeout` fijo en un E2E | Las esperas de Playwright (`expect(...).toBeVisible()`, `toPass`, `expect.poll`) |
