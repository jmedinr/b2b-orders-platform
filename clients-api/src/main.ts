import { NestFactory } from '@nestjs/core';
import { AppModule } from './app.module';
import { loadConfig, SERVICE_NAME } from './config';
import { ServiceJsonLogger } from './logging/service-json-logger';

async function bootstrap(): Promise<void> {
  const config = loadConfig();
  const logger = new ServiceJsonLogger(SERVICE_NAME);

  const app = await NestFactory.create(AppModule, { logger });
  // Closes the HTTP server and runs module shutdown hooks on SIGTERM/SIGINT (graceful shutdown).
  app.enableShutdownHooks();

  await app.listen(config.port);
  logger.log(`server started on port ${config.port}`, 'Bootstrap');
}

bootstrap().catch((error: unknown) => {
  const message = error instanceof Error ? error.message : String(error);
  console.error(
    JSON.stringify({
      level: 'fatal',
      service: SERVICE_NAME,
      message: `startup failed: ${message}`,
    }),
  );
  process.exit(1);
});
