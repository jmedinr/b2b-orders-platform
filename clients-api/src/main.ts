import { NestFactory } from '@nestjs/core';
import { NestExpressApplication } from '@nestjs/platform-express';
import { Server } from 'node:http';
import { AppModule } from './app.module';
import { configureApp } from './common/configure-app';
import {
  FAULT_INVALID_PARAMETER_ID,
  FAULT_RATE_LIMITED_ID,
} from './faults/faults';
import { AppConfig, loadConfig, SERVICE_NAME } from './config';
import { ServiceJsonLogger } from './logging/service-json-logger';

/** Node defaults (60s headers, 300s request) are too lax for an internal API that answers in milliseconds. */
const HEADERS_TIMEOUT_MS = 5_000;
const REQUEST_TIMEOUT_MS = 10_000;
const KEEP_ALIVE_TIMEOUT_MS = 5_000;

async function bootstrap(): Promise<void> {
  const config = loadConfig();
  const logger = new ServiceJsonLogger(SERVICE_NAME);

  const app = await NestFactory.create<NestExpressApplication>(
    AppModule.forRoot(config),
    {
      logger,
    },
  );
  configureApp(app);
  warnIfFaultInjectionEnabled(config, logger);

  // useProcessExit: Node runs as PID 1 in the container, where a re-raised signal without a handler is ignored.
  app.enableShutdownHooks(undefined, { useProcessExit: true });
  forceExitAfterShutdownTimeout(config, logger);

  await app.listen(config.port);
  applyServerTimeouts(app.getHttpServer());
  logger.log(`server started on port ${config.port}`, 'Bootstrap');
}

/** The fault ids make the API fail on purpose: it must be impossible to enable them unnoticed. */
function warnIfFaultInjectionEnabled(
  config: AppConfig,
  logger: ServiceJsonLogger,
): void {
  if (config.faultInjectionEnabled) {
    logger.warn(
      `FAULT INJECTION ENABLED: client ids ${FAULT_RATE_LIMITED_ID} and ${FAULT_INVALID_PARAMETER_ID} simulate failures. Never enable it in production`,
      'Bootstrap',
    );
  }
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
      'Shutdown',
    );
    setTimeout(() => {
      logger.error('shutdown timeout exceeded, forcing exit', '', 'Shutdown');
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
