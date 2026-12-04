// Carga para ver escalar la API en GKE (PICA-519): solo el catálogo público, sin login ni datos nuevos, así que
// sirve contra cualquier ambiente con la API pública (no hace falta el seed de dev como en pica.js).
// Sube a 120 pedidos por segundo, los sostiene y baja. KEDA suma una réplica cada 15 pedidos por segundo
// (infra/gke/gke/escalado.yaml): de 2 llega a 6.
//
//   docker run --rm -u "$(id -u)" -v "$PWD/carga:/carga" -e PICA_API=https://pica.<ip>.sslip.io/api/v1 \
//     grafana/k6:1.8.1 run /carga/escalado.js
//
// PICO cambia los pedidos por segundo del pico y SOSTENER cuánto dura (por ejemplo 5m).
import http from 'k6/http';
import { check } from 'k6';

const API = __ENV.PICA_API || 'http://localhost:8090/api/v1';
const PICO = Number(__ENV.PICO || 120);
const SOSTENER = __ENV.SOSTENER || '4m';

export const options = {
  scenarios: {
    catalogo: {
      executor: 'ramping-arrival-rate',
      startRate: 5,
      timeUnit: '1s',
      preAllocatedVUs: 50,
      maxVUs: 300,
      stages: [
        { target: PICO, duration: '1m' },
        { target: PICO, duration: SOSTENER },
        { target: 0, duration: '30s' },
      ],
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
  },
};

const PAGINAS = ['page=0&size=12', 'page=1&size=12', 'page=0&size=24'];

export default function () {
  const pagina = PAGINAS[Math.floor(Math.random() * PAGINAS.length)];
  const res = http.get(`${API}/torneos/resumen?${pagina}`);
  check(res, { 'catálogo 200': (r) => r.status === 200 });
}
