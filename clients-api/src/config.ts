export const SERVICE_NAME = 'clients-api';

const DEFAULT_PORT = 8082;
const MAX_PORT = 65535;

export interface AppConfig {
  readonly port: number;
}

/** Reads and validates configuration from the environment. Fails fast on invalid values. */
export function loadConfig(env: NodeJS.ProcessEnv = process.env): AppConfig {
  return { port: parsePort(env['PORT']) };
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
