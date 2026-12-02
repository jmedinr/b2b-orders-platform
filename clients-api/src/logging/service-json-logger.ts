import { ConsoleLogger, LogLevel } from '@nestjs/common';

/**
 * Platform log schema shared by the three services:
 * {"timestamp": ISO-8601 UTC, "level": "INFO|WARN|ERROR|DEBUG|TRACE|FATAL", "service", "message", ...context}.
 * `correlationId` is added when request correlation lands with the first business endpoint.
 */
export interface PlatformLogLine {
  readonly timestamp: string;
  readonly level: string;
  readonly service: string;
  readonly message: unknown;
  readonly context?: string;
  readonly stack?: unknown;
}

const LEVEL_NAMES: Readonly<Record<LogLevel, string>> = {
  log: 'INFO',
  error: 'ERROR',
  warn: 'WARN',
  debug: 'DEBUG',
  verbose: 'TRACE',
  fatal: 'FATAL',
};

/** NestJS JSON logger that emits the platform log schema instead of Nest's default field names. */
export class ServiceJsonLogger extends ConsoleLogger {
  constructor(private readonly serviceName: string) {
    super({ json: true });
  }

  /** Builds a log line outside Nest (e.g. a startup failure before the logger is wired). */
  static line(
    serviceName: string,
    level: LogLevel,
    message: string,
  ): PlatformLogLine {
    return {
      timestamp: new Date().toISOString(),
      level: LEVEL_NAMES[level],
      service: serviceName,
      message,
    };
  }

  // The base signature returns Nest's own shape; the override returns the platform schema, which
  // Nest serializes as-is with JSON.stringify.
  protected override getJsonLogObject(
    message: unknown,
    options: {
      context: string;
      logLevel: LogLevel;
      writeStreamType?: 'stdout' | 'stderr';
      errorStack?: unknown;
    },
  ): ReturnType<ConsoleLogger['getJsonLogObject']> {
    const line: PlatformLogLine = {
      timestamp: new Date().toISOString(),
      level: LEVEL_NAMES[options.logLevel],
      service: this.serviceName,
      message,
      ...(options.context ? { context: options.context } : {}),
      ...(options.errorStack ? { stack: options.errorStack } : {}),
    };
    return line as unknown as ReturnType<ConsoleLogger['getJsonLogObject']>;
  }
}
