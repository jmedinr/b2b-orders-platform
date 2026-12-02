export const SERVICE_NAME = 'clients-api';

const DEFAULT_PORT = 8082;
const MAX_PORT = 65535;
const DEFAULT_SHUTDOWN_TIMEOUT_MS = 10_000;
const MS_PER_SECOND = 1000;

export interface AppConfig {
  readonly port: number;
  /** Maximum time to drain connections on shutdown before the process is forced to exit. */
  readonly shutdownTimeoutMs: number;
}

/** Reads and validates configuration from the environment. Fails fast on invalid values. */
export function loadConfig(env: NodeJS.ProcessEnv = process.env): AppConfig {
  return {
    port: parsePort(env['PORT']),
    shutdownTimeoutMs: parseSeconds(env['SHUTDOWN_TIMEOUT']),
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
