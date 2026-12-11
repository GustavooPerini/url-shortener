import http from 'k6/http';
import { check, fail, sleep } from 'k6';
import { Counter, Trend } from 'k6/metrics';

const BASE_URL = (__ENV.BASE_URL || 'http://host.docker.internal:8080').replace(/\/+$/, '');
const VUS = parsePositiveInt(__ENV.VUS, 20, 'VUS');
const WARMUP_VUS = parsePositiveInt(__ENV.WARMUP_VUS, Math.min(10, VUS), 'WARMUP_VUS');
const WARMUP_DURATION = (__ENV.WARMUP_DURATION ?? '10s').trim();
const DURATION = (__ENV.DURATION || '30s').trim();
const ACTIVE_LINKS_COUNT = parsePositiveInt(__ENV.ACTIVE_LINKS_COUNT, 100, 'ACTIVE_LINKS_COUNT');
const EXPIRED_LINKS_COUNT = parsePositiveInt(__ENV.EXPIRED_LINKS_COUNT, 20, 'EXPIRED_LINKS_COUNT');
const UNKNOWN_LINKS_COUNT = parsePositiveInt(__ENV.UNKNOWN_LINKS_COUNT, 50, 'UNKNOWN_LINKS_COUNT');

const WARMUP_SECONDS = parseDurationSeconds(WARMUP_DURATION, true);
const LOAD_SECONDS = parseDurationSeconds(DURATION, false);
const EXPIRED_SEED_TTL_MS = Math.max(3000, EXPIRED_LINKS_COUNT * 25 + 1500);

// Traffic mix weights (80% active 302 : 8% create 201 = 10:1 redirects to creations, plus 6% 404 and 6% 410)
const WEIGHT_ACTIVE_REDIRECT = 0.80;
const WEIGHT_CREATE_LINK = 0.08;
const WEIGHT_UNKNOWN_LOOKUP = 0.06;

const expect201 = http.expectedStatuses(201);
const expect302 = http.expectedStatuses(302);
const expect404 = http.expectedStatuses(404);
const expect410 = http.expectedStatuses(410);
const expectRedirectOrExpired = http.expectedStatuses(302, 410);

const loadRequests = new Counter('load_requests');
const writeRequests = new Counter('write_requests');
const readRequests = new Counter('read_requests');
const createLinkRequests = new Counter('create_link_requests');
const redirectActiveRequests = new Counter('redirect_active_requests');
const redirectUnknownRequests = new Counter('redirect_unknown_requests');
const redirectExpiredRequests = new Counter('redirect_expired_requests');

const writeDuration = new Trend('write_duration', true);
const readDuration = new Trend('read_duration', true);
const redirectActiveDuration = new Trend('redirect_active_duration', true);
const redirectUnknownDuration = new Trend('redirect_unknown_duration', true);
const redirectExpiredDuration = new Trend('redirect_expired_duration', true);

const scenarios = {};
if (WARMUP_SECONDS > 0) {
  scenarios.warmup = {
    executor: 'constant-vus',
    vus: WARMUP_VUS,
    duration: WARMUP_DURATION,
    startTime: '0s',
    exec: 'runWarmup',
    tags: { phase: 'warmup' },
  };
}
scenarios.baseline_load = {
  executor: 'constant-vus',
  vus: VUS,
  duration: DURATION,
  startTime: WARMUP_SECONDS > 0 ? WARMUP_DURATION : '0s',
  exec: 'runLoad',
  tags: { phase: 'load' },
};

export const options = {
  summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
  scenarios,
  thresholds: {
    'http_req_failed{phase:load}': ['rate<0.01'],
    'checks{phase:load}': ['rate>0.99'],
    write_duration: ['p(95)<500'],
    redirect_active_duration: ['p(95)<250'],
    redirect_unknown_duration: ['p(95)<250'],
    redirect_expired_duration: ['p(95)<250'],
  },
};

function parsePositiveInt(raw, fallback, name) {
  if (raw === undefined || raw === '') {
    return fallback;
  }
  const value = Number.parseInt(raw, 10);
  if (!Number.isFinite(value) || value <= 0) {
    throw new Error(`${name} must be a positive integer, got: ${raw}`);
  }
  return value;
}

function parseDurationSeconds(raw, allowZero) {
  if (raw === '' || raw === '0' || raw === '0s' || raw === '0ms') {
    if (allowZero) {
      return 0;
    }
    throw new Error(`Duration must be greater than zero, got: ${raw}`);
  }
  const tokenPattern = /(\d+(?:\.\d+)?)(ms|s|m|h)/g;
  let totalSeconds = 0;
  let matchedLength = 0;
  let match;
  while ((match = tokenPattern.exec(raw)) !== null) {
    const amount = Number.parseFloat(match[1]);
    const unit = match[2];
    matchedLength += match[0].length;
    if (unit === 'ms') {
      totalSeconds += amount / 1000;
    } else if (unit === 's') {
      totalSeconds += amount;
    } else if (unit === 'm') {
      totalSeconds += amount * 60;
    } else if (unit === 'h') {
      totalSeconds += amount * 3600;
    }
  }
  if (matchedLength !== raw.length || totalSeconds <= 0) {
    throw new Error(`Invalid k6 duration "${raw}" (expected e.g. "10s", "30s", "1m")`);
  }
  return totalSeconds;
}

function getHeader(res, targetName) {
  const lowerTarget = targetName.toLowerCase();
  for (const [name, value] of Object.entries(res.headers || {})) {
    if (name.toLowerCase() === lowerTarget) {
      return Array.isArray(value) ? value.join(', ') : String(value);
    }
  }
  return '';
}

function createLink(destinationUrl, expiresAt, params) {
  const payload = expiresAt ? { destinationUrl, expiresAt } : { destinationUrl };
  return http.post(`${BASE_URL}/api/v1/links`, JSON.stringify(payload), {
    ...params,
    headers: {
      'Content-Type': 'application/json',
      ...(params && params.headers ? params.headers : {}),
    },
  });
}

function parseJsonSafe(res) {
  try {
    return res.json();
  } catch {
    return null;
  }
}

export function setup() {
  const runId = `${Date.now().toString(36)}-${Math.floor(Math.random() * 1e6).toString(36)}`;
  const activeLinks = [];
  const expiredCodes = [];

  // Probe the service and read its authoritative Clock via createdAt
  const probeUrl = `https://example.com/loadtest/${runId}/active/0`;
  const probeRes = createLink(probeUrl, null, {
    responseCallback: expect201,
    tags: { phase: 'setup', operation: 'write', endpoint: 'setup_seed' },
  });
  if (probeRes.status !== 201) {
    fail(
      `Setup failed: POST ${BASE_URL}/api/v1/links returned status ${probeRes.status} (${probeRes.error || probeRes.body})`
    );
  }
  const probeBody = parseJsonSafe(probeRes);
  if (!probeBody || !probeBody.shortCode || !probeBody.createdAt) {
    fail(`Setup failed: unexpected probe response body: ${probeRes.body}`);
  }
  activeLinks.push({ shortCode: probeBody.shortCode, destinationUrl: probeUrl });

  const serverNowMs = Date.parse(probeBody.createdAt);
  if (!Number.isFinite(serverNowMs)) {
    fail(`Setup failed: could not parse server createdAt "${probeBody.createdAt}"`);
  }

  // Seed short-lived links first so their expiration clock runs while active links are seeded
  const expiryTargetMs = serverNowMs + EXPIRED_SEED_TTL_MS;
  const expiresAtIso = new Date(expiryTargetMs).toISOString();
  const seedStartLocalMs = Date.now();

  for (let i = 0; i < EXPIRED_LINKS_COUNT; i++) {
    const destUrl = `https://example.com/loadtest/${runId}/expired/${i}`;
    const res = createLink(destUrl, expiresAtIso, {
      responseCallback: expect201,
      tags: { phase: 'setup', operation: 'write', endpoint: 'setup_seed' },
    });
    if (res.status !== 201) {
      fail(`Setup failed while seeding expired link #${i}: status=${res.status}, body=${res.body}`);
    }
    const body = parseJsonSafe(res);
    if (!body || !body.shortCode) {
      fail(`Setup failed: missing shortCode when seeding expired link #${i}`);
    }
    expiredCodes.push(body.shortCode);
  }

  for (let i = 1; i < ACTIVE_LINKS_COUNT; i++) {
    const destUrl = `https://example.com/loadtest/${runId}/active/${i}`;
    const res = createLink(destUrl, null, {
      responseCallback: expect201,
      tags: { phase: 'setup', operation: 'write', endpoint: 'setup_seed' },
    });
    if (res.status !== 201) {
      fail(`Setup failed while seeding active link #${i}: status=${res.status}, body=${res.body}`);
    }
    const body = parseJsonSafe(res);
    if (!body || !body.shortCode) {
      fail(`Setup failed: missing shortCode when seeding active link #${i}`);
    }
    activeLinks.push({ shortCode: body.shortCode, destinationUrl: destUrl });
  }

  // Wait until the short-lived Short Links are observed as 410 Gone by the service
  const elapsedLocalMs = Date.now() - seedStartLocalMs;
  const remainingWaitMs = EXPIRED_SEED_TTL_MS - elapsedLocalMs + 250;
  if (remainingWaitMs > 0) {
    sleep(remainingWaitMs / 1000);
  }

  const probeExpiredCode = expiredCodes[expiredCodes.length - 1];
  const pollDeadlineMs = Date.now() + 15000;
  let expiredConfirmed = false;
  while (Date.now() < pollDeadlineMs) {
    const checkRes = http.get(`${BASE_URL}/${probeExpiredCode}`, {
      redirects: 0,
      responseCallback: expectRedirectOrExpired,
      tags: { phase: 'setup', operation: 'read', endpoint: 'setup_verify_expired' },
    });
    if (checkRes.status === 410) {
      expiredConfirmed = true;
      break;
    }
    sleep(0.2);
  }
  if (!expiredConfirmed) {
    fail(
      `Setup failed: seeded Short Link "${probeExpiredCode}" did not transition to 410 Gone within timeout.`
    );
  }

  const unknownCodes = [];
  for (let i = 0; i < UNKNOWN_LINKS_COUNT; i++) {
    unknownCodes.push(`unknown-${runId}-${i}`);
  }

  return { runId, activeLinks, expiredCodes, unknownCodes };
}

function pickRandom(items) {
  return items[Math.floor(Math.random() * items.length)];
}

function executeIteration(data, phase) {
  const isLoad = phase === 'load';
  const r = Math.random();

  if (r < WEIGHT_ACTIVE_REDIRECT) {
    const link = pickRandom(data.activeLinks);
    const res = http.get(`${BASE_URL}/${link.shortCode}`, {
      redirects: 0,
      responseCallback: expect302,
      tags: { phase, operation: 'read', endpoint: 'redirect_active' },
    });
    check(
      res,
      {
        'active redirect status is 302': (resp) => resp.status === 302,
        'active redirect Location matches Destination URL': (resp) =>
          getHeader(resp, 'location') === link.destinationUrl,
        'active redirect Cache-Control is no-store': (resp) =>
          getHeader(resp, 'cache-control').toLowerCase().includes('no-store'),
      },
      { phase, endpoint: 'redirect_active' }
    );
    if (isLoad) {
      loadRequests.add(1);
      readRequests.add(1);
      redirectActiveRequests.add(1);
      readDuration.add(res.timings.duration);
      redirectActiveDuration.add(res.timings.duration);
    }
    return;
  }

  if (r < WEIGHT_ACTIVE_REDIRECT + WEIGHT_CREATE_LINK) {
    const destinationUrl = `https://example.com/loadtest/${data.runId}/created/${__VU}/${__ITER}`;
    const res = createLink(destinationUrl, null, {
      responseCallback: expect201,
      tags: { phase, operation: 'write', endpoint: 'create_link' },
    });
    const body = parseJsonSafe(res);
    check(
      res,
      {
        'create link status is 201': (resp) => resp.status === 201,
        'create link returns 7-char shortCode': () =>
          Boolean(body && typeof body.shortCode === 'string' && body.shortCode.length === 7),
        'create link echoes destinationUrl': () => Boolean(body && body.destinationUrl === destinationUrl),
      },
      { phase, endpoint: 'create_link' }
    );
    if (isLoad) {
      loadRequests.add(1);
      writeRequests.add(1);
      createLinkRequests.add(1);
      writeDuration.add(res.timings.duration);
    }
    return;
  }

  if (r < WEIGHT_ACTIVE_REDIRECT + WEIGHT_CREATE_LINK + WEIGHT_UNKNOWN_LOOKUP) {
    const unknownCode = pickRandom(data.unknownCodes);
    const res = http.get(`${BASE_URL}/${unknownCode}`, {
      redirects: 0,
      responseCallback: expect404,
      tags: { phase, operation: 'read', endpoint: 'redirect_unknown' },
    });
    check(
      res,
      {
        'unknown lookup status is 404': (resp) => resp.status === 404,
        'unknown lookup returns ProblemDetail': (resp) =>
          getHeader(resp, 'content-type').toLowerCase().includes('application/problem+json'),
      },
      { phase, endpoint: 'redirect_unknown' }
    );
    if (isLoad) {
      loadRequests.add(1);
      readRequests.add(1);
      redirectUnknownRequests.add(1);
      readDuration.add(res.timings.duration);
      redirectUnknownDuration.add(res.timings.duration);
    }
    return;
  }

  const expiredCode = pickRandom(data.expiredCodes);
  const res = http.get(`${BASE_URL}/${expiredCode}`, {
    redirects: 0,
    responseCallback: expect410,
    tags: { phase, operation: 'read', endpoint: 'redirect_expired' },
  });
  check(
    res,
    {
      'expired lookup status is 410': (resp) => resp.status === 410,
      'expired lookup returns ProblemDetail': (resp) =>
        getHeader(resp, 'content-type').toLowerCase().includes('application/problem+json'),
    },
    { phase, endpoint: 'redirect_expired' }
  );
  if (isLoad) {
    loadRequests.add(1);
    readRequests.add(1);
    redirectExpiredRequests.add(1);
    readDuration.add(res.timings.duration);
    redirectExpiredDuration.add(res.timings.duration);
  }
}

export function runWarmup(data) {
  executeIteration(data, 'warmup');
}

export function runLoad(data) {
  executeIteration(data, 'load');
}

function metricCount(metrics, name) {
  return metrics[name] && metrics[name].values ? metrics[name].values.count || 0 : 0;
}

function metricRate(metrics, name) {
  return metrics[name] && metrics[name].values ? metrics[name].values.rate || 0 : 0;
}

function formatMs(value) {
  if (value === undefined || value === null || Number.isNaN(value)) {
    return 'n/a';
  }
  return `${value.toFixed(2)}ms`;
}

function formatRow(label, count, rps, trendValues) {
  const cols = [
    label.padEnd(28),
    String(count).padStart(9),
    `${rps.toFixed(1)}/s`.padStart(11),
    formatMs(trendValues ? trendValues.med : undefined).padStart(10),
    formatMs(trendValues ? trendValues['p(95)'] : undefined).padStart(10),
    formatMs(trendValues ? trendValues['p(99)'] : undefined).padStart(10),
    formatMs(trendValues ? trendValues.avg : undefined).padStart(10),
    formatMs(trendValues ? trendValues.max : undefined).padStart(10),
  ];
  return cols.join('  ');
}

export function handleSummary(data) {
  const m = data.metrics || {};
  const totalLoad = metricCount(m, 'load_requests');
  const writeCount = metricCount(m, 'write_requests');
  const readCount = metricCount(m, 'read_requests');
  const activeCount = metricCount(m, 'redirect_active_requests');
  const unknownCount = metricCount(m, 'redirect_unknown_requests');
  const expiredCount = metricCount(m, 'redirect_expired_requests');

  const totalRps = totalLoad / LOAD_SECONDS;
  const writeRps = writeCount / LOAD_SECONDS;
  const readRps = readCount / LOAD_SECONDS;
  const activeRps = activeCount / LOAD_SECONDS;
  const unknownRps = unknownCount / LOAD_SECONDS;
  const expiredRps = expiredCount / LOAD_SECONDS;

  const redirectToCreateRatio = writeCount > 0 ? (activeCount / writeCount).toFixed(2) : 'n/a';
  const failedRate = metricRate(m, 'http_req_failed{phase:load}') * 100;
  const checksRate = metricRate(m, 'checks{phase:load}') * 100;

  const lines = [
    '',
    '==============================================================================================================',
    '  URL Shortener — k6 Read-Heavy Baseline Summary (Sustained Load Window Only)',
    '==============================================================================================================',
    `  Target: ${BASE_URL} | VUs: ${VUS} | Warmup: ${WARMUP_DURATION} (${WARMUP_VUS} VUs) | Load: ${DURATION}`,
    `  Seeded: ${ACTIVE_LINKS_COUNT} active, ${EXPIRED_LINKS_COUNT} expired, ${UNKNOWN_LINKS_COUNT} unknown Short Codes`,
    `  Sustained Throughput: ${totalRps.toFixed(1)} req/s (${totalLoad} requests in ${LOAD_SECONDS}s)`,
    `  Active Redirect : Create Ratio: ${redirectToCreateRatio}:1 | HTTP Error Rate: ${failedRate.toFixed(3)}% | Checks Passed: ${checksRate.toFixed(2)}%`,
    '--------------------------------------------------------------------------------------------------------------',
    [
      'Operation'.padEnd(28),
      'Requests'.padStart(9),
      'Throughput'.padStart(11),
      'p50'.padStart(10),
      'p95'.padStart(10),
      'p99'.padStart(10),
      'avg'.padStart(10),
      'max'.padStart(10),
    ].join('  '),
    '--------------------------------------------------------------------------------------------------------------',
    formatRow(
      'Writes (POST /api/v1/links)',
      writeCount,
      writeRps,
      m.write_duration && m.write_duration.values
    ),
    formatRow(
      'Reads (all GET /{code})',
      readCount,
      readRps,
      m.read_duration && m.read_duration.values
    ),
    formatRow(
      '  Active Redirect (302)',
      activeCount,
      activeRps,
      m.redirect_active_duration && m.redirect_active_duration.values
    ),
    formatRow(
      '  Unknown Lookup (404)',
      unknownCount,
      unknownRps,
      m.redirect_unknown_duration && m.redirect_unknown_duration.values
    ),
    formatRow(
      '  Expired Lookup (410)',
      expiredCount,
      expiredRps,
      m.redirect_expired_duration && m.redirect_expired_duration.values
    ),
    '--------------------------------------------------------------------------------------------------------------',
    '  Thresholds:',
  ];

  for (const metricName of Object.keys(m).sort()) {
    const metricData = m[metricName];
    if (!metricData.thresholds) {
      continue;
    }
    for (const [expr, result] of Object.entries(metricData.thresholds)) {
      const status = result.ok ? 'PASS' : 'FAIL';
      lines.push(`    [${status}] ${metricName}: ${expr}`);
    }
  }

  lines.push('  Checks (warmup + load):');
  const rootChecks = ((data.root_group && data.root_group.checks) || [])
    .slice()
    .sort((a, b) => a.name.localeCompare(b.name));
  for (const chk of rootChecks) {
    const mark = chk.fails === 0 ? 'PASS' : 'FAIL';
    lines.push(`    [${mark}] ${chk.name} (passes=${chk.passes}, fails=${chk.fails})`);
  }
  lines.push(
    '==============================================================================================================',
    ''
  );

  const outputs = {
    stdout: `${lines.join('\n')}\n`,
  };
  if (__ENV.SUMMARY_JSON_PATH) {
    outputs[__ENV.SUMMARY_JSON_PATH] = JSON.stringify(data, null, 2);
  }
  return outputs;
}
