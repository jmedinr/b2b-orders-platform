import type { HttpStatus } from '@nestjs/common';
import type { ProblemCode } from './problem';

export interface AppConfig {
  readonly port: number;
  /** Maximum time to drain connections on shutdown before the process is forced to exit. */
  readonly shutdownTimeoutMs: number;
  /** Special client ids simulate failures (RF-27). Off by default; never enabled in production. */
  readonly faultInjectionEnabled: boolean;
  /** Global request rate limit of the instance (burst included). */
  readonly rateLimitPerSecond: number;
}

/** RFC 9457 problem details extended with code, correlationId and timestamp. */
export interface Problem {
  readonly type: string;
  readonly title: string;
  readonly status: number;
  readonly detail?: string;
  readonly instance?: string;
  readonly code: ProblemCode;
  readonly correlationId: string;
  readonly timestamp: string;
}

/** What a failure contributes to its problem; the request completes the rest (instance, correlationId...). */
export interface ProblemDraft {
  readonly code: ProblemCode;
  readonly detail: string;
  /** Only for codes whose status varies per occurrence (REQUEST_REJECTED). */
  readonly status?: HttpStatus;
  readonly title?: string;
  readonly headers?: Readonly<Record<string, string>>;
}

/**
 * Platform log schema shared by the three services:
 * {"timestamp": ISO-8601 UTC, "level": "INFO|WARN|ERROR|DEBUG|TRACE|FATAL", "service", "message", ...context}.
 * A structured message (`{ message, ...fields }`) puts its fields at the top level, so request logs carry
 * `correlationId`, `status`... as first-class keys. Callers must keep PII (e.g. client names) out of the fields.
 */
export interface PlatformLogLine {
  readonly timestamp: string;
  readonly level: string;
  readonly service: string;
  readonly message: unknown;
  readonly context?: string;
  readonly stack?: unknown;
  readonly [field: string]: unknown;
}
