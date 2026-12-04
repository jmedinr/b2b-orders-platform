import type { LogLevel } from '@nestjs/common';

export const SERVICE_NAME = 'clients-api';

export const DEFAULT_PORT = 8082;
export const MAX_PORT = 65535;
export const DEFAULT_SHUTDOWN_TIMEOUT_MS = 10_000;
export const MS_PER_SECOND = 1000;
export const DEFAULT_RATE_LIMIT_PER_SECOND = 200;

export const LEVEL_NAMES: Readonly<Record<LogLevel, string>> = {
  log: 'INFO',
  error: 'ERROR',
  warn: 'WARN',
  debug: 'DEBUG',
  verbose: 'TRACE',
  fatal: 'FATAL',
};

/** Node defaults (60s headers, 300s request) are too lax for an internal API that answers in milliseconds. */
export const HEADERS_TIMEOUT_MS = 5_000;
export const REQUEST_TIMEOUT_MS = 10_000;
export const KEEP_ALIVE_TIMEOUT_MS = 5_000;

/** The API serves JSON only: nothing may be loaded or framed, and nothing is cacheable. */
export const CONTENT_SECURITY_POLICY = {
  useDefaults: false,
  directives: { defaultSrc: ["'none'"], frameAncestors: ["'none'"] },
};

export const CORRELATION_ID_LOCAL = 'correlationId';

/** Characters that are safe in a path as they are; everything else (raw `<`, quotes, non-ASCII...) is encoded. */
export const UNSAFE_PATH_CHARACTER = /[^A-Za-z0-9\-._~!$&'()*+,;=:@/%]/g;

/** Logger contexts. */
export const ACCESS_LOG_CONTEXT = 'AccessLog';
export const BOOTSTRAP_CONTEXT = 'Bootstrap';
export const SHUTDOWN_CONTEXT = 'Shutdown';
