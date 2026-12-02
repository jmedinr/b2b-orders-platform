import { ConsoleLogger, LogLevel } from '@nestjs/common';

type JsonLogObject = ReturnType<ConsoleLogger['getJsonLogObject']>;

/**
 * NestJS JSON logger that adds the `service` field required by the platform logging standard
 * (architecture-proposal §3: timestamp, level, service, correlationId, message).
 * `correlationId` is added when request correlation lands with the first business endpoint.
 */
export class ServiceJsonLogger extends ConsoleLogger {
  constructor(private readonly serviceName: string) {
    super({ json: true });
  }

  protected override getJsonLogObject(
    message: unknown,
    options: {
      context: string;
      logLevel: LogLevel;
      writeStreamType?: 'stdout' | 'stderr';
      errorStack?: unknown;
    },
  ): JsonLogObject & { service: string } {
    return {
      ...super.getJsonLogObject(message, options),
      service: this.serviceName,
    };
  }
}
