export const SERVICE_NAME = 'clients-api';

const DEFAULT_PORT = 8082;
const MAX_PORT = 65535;
const DEFAULT_SHUTDOWN_TIMEOUT_MS = 10_000;
const MS_PER_SECOND = 1000;
const DEFAULT_RATE_LIMIT_PER_SECOND = 200;

export interface AppConfig {
  readonly port: number;
  /** Maximum time to drain connections on shutdown before the process is forced to exit. */
  readonly shutdownTimeoutMs: number;
  /** Special client ids simulate failures (RF-27). Off by default; never enabled in production. */
  readonly faultInjectionEnabled: boolean;
  /** Global request rate limit of the instance (burst included). */
  readonly rateLimitPerSecond: number;
}

/** Reads and validates configuration from the environment. Fails fast on invalid values. */
export function loadConfig(env: NodeJS.ProcessEnv = process.env): AppConfig {
  return {
    port: parsePort(env['PORT']),
    shutdownTimeoutMs: parseSeconds(env['SHUTDOWN_TIMEOUT']),
    faultInjectionEnabled: parseStrictBoolean(
      'FAULT_INJECTION_ENABLED',
      env['FAULT_INJECTION_ENABLED'],
    ),
    rateLimitPerSecond: parsePositiveInt(
      'RATE_LIMIT_PER_SECOND',
      env['RATE_LIMIT_PER_SECOND'],
    ),
  };
}

function parsePort(raw: string | undefined): number {
  if (raw === undefined || raw === '') {
    return DEFAULT_PORT;
  }
  const port = Number(raw);
  if (!Number.isInteger(port) || port <= 0 || port > MAX_PORT) {
    throw new Error(
      `PORT must be an integer between 1 and ${MAX_PORT}, got "${raw}"`,
    );
  }
  return port;
}

/** Accepts the same format as the other services for this variable: whole seconds with an "s" suffix (e.g. "10s"). */
function parseSeconds(raw: string | undefined): number {
  if (raw === undefined || raw === '') {
    return DEFAULT_SHUTDOWN_TIMEOUT_MS;
  }
  const match = /^(\d+)s$/.exec(raw);
  const seconds = match ? Number(match[1]) : Number.NaN;
  if (!Number.isInteger(seconds) || seconds <= 0) {
    throw new Error(
      `SHUTDOWN_TIMEOUT must be a positive number of seconds like "10s", got "${raw}"`,
    );
  }
  return seconds * MS_PER_SECOND;
}

/** Only "true" or "false": a typo such as "ture" must stop the service, not silently flip a feature. */
function parseStrictBoolean(name: string, raw: string | undefined): boolean {
  if (raw === undefined || raw === '') {
    return false;
  }
  if (raw === 'true' || raw === 'false') {
    return raw === 'true';
  }
  throw new Error(`${name} must be true or false, got "${raw}"`);
}

function parsePositiveInt(name: string, raw: string | undefined): number {
  if (raw === undefined || raw === '') {
    return DEFAULT_RATE_LIMIT_PER_SECOND;
  }
  const value = Number(raw);
  if (!Number.isInteger(value) || value <= 0) {
    throw new Error(`${name} must be a positive integer, got "${raw}"`);
  }
  return value;
}
