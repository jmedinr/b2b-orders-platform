import { NestFactory } from '@nestjs/core';
import { NestExpressApplication } from '@nestjs/platform-express';
import { Server } from 'node:http';
import { AppModule } from './app.module';
import { APP_OPTIONS } from './common/app-options';
import { configureApp } from './common/configure-app';
import { warnIfFaultInjectionEnabled } from './faults/fault-injection-warning';
import {
  BOOTSTRAP_CONTEXT,
  HEADERS_TIMEOUT_MS,
  KEEP_ALIVE_TIMEOUT_MS,
  REQUEST_TIMEOUT_MS,
  SERVICE_NAME,
  SHUTDOWN_CONTEXT,
} from './common/constants';
import type { AppConfig } from './common/types';
import { loadConfig } from './config';
import { ServiceJsonLogger } from './logging/service-json-logger';

async function bootstrap(): Promise<void> {
  const config = loadConfig();
  const logger = new ServiceJsonLogger(SERVICE_NAME);

  const app = await NestFactory.create<NestExpressApplication>(
    AppModule.forRoot(config),
    { ...APP_OPTIONS, logger },
  );
  configureApp(app, config.rateLimitPerSecond);
  warnIfFaultInjectionEnabled(config, logger);

  // useProcessExit: Node runs as PID 1 in the container, where a re-raised signal without a handler is ignored.
  app.enableShutdownHooks(undefined, { useProcessExit: true });
  forceExitAfterShutdownTimeout(config, logger);

  await app.listen(config.port);
  applyServerTimeouts(app.getHttpServer());
  logger.log(`server started on port ${config.port}`, BOOTSTRAP_CONTEXT);
}

function applyServerTimeouts(server: Server): void {
  server.headersTimeout = HEADERS_TIMEOUT_MS;
  server.requestTimeout = REQUEST_TIMEOUT_MS;
  server.keepAliveTimeout = KEEP_ALIVE_TIMEOUT_MS;
}

/** Bounded drain: if graceful shutdown hangs (e.g. a stuck request), exit before the orchestrator SIGKILLs. */
function forceExitAfterShutdownTimeout(
  config: AppConfig,
  logger: ServiceJsonLogger,
): void {
  const arm = (signal: NodeJS.Signals): void => {
    logger.log(
      `${signal} received, draining connections (timeout ${config.shutdownTimeoutMs} ms)`,
      SHUTDOWN_CONTEXT,
    );
    setTimeout(() => {
      logger.error(
        'shutdown timeout exceeded, forcing exit',
        '',
        SHUTDOWN_CONTEXT,
      );
      process.exit(1);
    }, config.shutdownTimeoutMs).unref();
  };
  process.once('SIGTERM', arm);
  process.once('SIGINT', arm);
}

bootstrap().catch((error: unknown) => {
  const message = error instanceof Error ? error.message : String(error);
  console.error(
    JSON.stringify(
      ServiceJsonLogger.line(
        SERVICE_NAME,
        'fatal',
        `startup failed: ${message}`,
      ),
    ),
  );
  process.exit(1);
});
