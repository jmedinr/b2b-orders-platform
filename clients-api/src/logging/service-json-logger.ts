import { ConsoleLogger, LogLevel } from '@nestjs/common';
import { LEVEL_NAMES } from '../common/constants';
import type { PlatformLogLine } from '../common/types';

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
    const { message: text, fields } = splitStructured(message);
    const line: PlatformLogLine = {
      // Fixed keys come last: a field can never overwrite the schema.
      ...fields,
      timestamp: new Date().toISOString(),
      level: LEVEL_NAMES[options.logLevel],
      service: this.serviceName,
      message: text,
      ...(options.context ? { context: options.context } : {}),
      ...(options.errorStack ? { stack: options.errorStack } : {}),
    };
    return line as unknown as ReturnType<ConsoleLogger['getJsonLogObject']>;
  }
}

function isStructured(
  message: unknown,
): message is Record<string, unknown> & { message: unknown } {
  return (
    typeof message === 'object' &&
    message !== null &&
    !Array.isArray(message) &&
    'message' in message
  );
}

function splitStructured(message: unknown): {
  message: unknown;
  fields: Record<string, unknown>;
} {
  if (!isStructured(message)) {
    return { message, fields: {} };
  }
  const { message: text, ...fields } = message;
  return { message: text, fields };
}
