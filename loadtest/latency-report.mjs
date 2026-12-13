// Where does the time go? Reads the services' own request metrics from Prometheus (inside Docker, so nothing extra
// is published) and prints the mean latency and total time per endpoint, slowest total first.
//
//   cd loadtest
//   node latency-report.mjs [window]        e.g. 15m (default), 1h
//
// Run it right after a load test. "share" is each endpoint's part of all time spent serving requests, which is what
// points at the bottleneck; the mean shows how expensive a single call is.
import { execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const WINDOW = process.argv[2] ?? '15m';
const root = fileURLToPath(new URL('..', import.meta.url));

function query(promql) {
  const url = `http://127.0.0.1:9090/api/v1/query?query=${encodeURIComponent(promql)}`;
  const out = execFileSync('docker', ['compose', 'exec', '-T', 'prometheus', 'wget', '-qO-', url], { cwd: root, encoding: 'utf8', maxBuffer: 20e6 });
  const body = JSON.parse(out);
  if (body.status !== 'success') throw new Error(`Prometheus query failed: ${out.slice(0, 300)}`);
  return body.data.result;
}

const by = 'application, method, uri';
const filter = '{uri!~"/actuator.*"}';
const sums = query(`sum by (${by}) (increase(http_server_requests_seconds_sum${filter}[${WINDOW}]))`);
const counts = query(`sum by (${by}) (increase(http_server_requests_seconds_count${filter}[${WINDOW}]))`);

const key = (m) => `${m.application}|${m.method}|${m.uri}`;
const countOf = new Map(counts.map((r) => [key(r.metric), Number(r.value[1])]));
const rows = sums
  .map((r) => ({ app: r.metric.application, method: r.metric.method, uri: r.metric.uri, seconds: Number(r.value[1]), count: countOf.get(key(r.metric)) ?? 0 }))
  .filter((r) => r.count >= 1);
const total = rows.reduce((a, r) => a + r.seconds, 0) || 1;
rows.sort((a, b) => b.seconds - a.seconds);

const pad = (s, n) => String(s).padEnd(n);
console.log(`Request time per endpoint over the last ${WINDOW} (all services)\n`);
console.log(`${pad('service', 22)}${pad('method', 8)}${pad('endpoint', 46)}${pad('calls', 8)}${pad('mean ms', 10)}share`);
for (const r of rows.slice(0, 18)) {
  console.log(`${pad(r.app, 22)}${pad(r.method, 8)}${pad(r.uri, 46)}${pad(Math.round(r.count), 8)}${pad(Math.round((r.seconds / r.count) * 1000), 10)}${((r.seconds / total) * 100).toFixed(1)}%`);
}
const perApp = new Map();
for (const r of rows) perApp.set(r.app, (perApp.get(r.app) ?? 0) + r.seconds);
console.log('\nTime by service: ' + [...perApp].sort((a, b) => b[1] - a[1]).map(([a, s]) => `${a} ${((s / total) * 100).toFixed(0)}%`).join(', '));
