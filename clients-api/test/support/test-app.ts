import { LoggerService } from '@nestjs/common';
import { NestExpressApplication } from '@nestjs/platform-express';
import { Test, TestingModuleBuilder } from '@nestjs/testing';
import { AppModule } from '../../src/app.module';
import { configureApp } from '../../src/common/configure-app';

export interface CapturedLogs {
  readonly info: unknown[];
  readonly warn: unknown[];
  readonly error: unknown[];
}

export interface TestApp {
  readonly app: NestExpressApplication;
  readonly logs: CapturedLogs;
}

/** Builds the app with the same wiring as main.ts (configureApp) and captures what it logs. */
export async function createTestApp(
  customize: (builder: TestingModuleBuilder) => TestingModuleBuilder = (b) => b,
): Promise<TestApp> {
  const builder = Test.createTestingModule({ imports: [AppModule] });
  const moduleRef = await customize(builder).compile();
  const app = moduleRef.createNestApplication<NestExpressApplication>();
  const logs: CapturedLogs = { info: [], warn: [], error: [] };
  const logger: LoggerService = {
    log: (message: unknown) => void logs.info.push(message),
    warn: (message: unknown) => void logs.warn.push(message),
    error: (message: unknown) => void logs.error.push(message),
  };
  app.useLogger(logger);
  configureApp(app);
  await app.init();
  return { app, logs };
}
