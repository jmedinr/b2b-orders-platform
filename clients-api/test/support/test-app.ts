import { LoggerService } from '@nestjs/common';
import { NestExpressApplication } from '@nestjs/platform-express';
import { Test, TestingModuleBuilder } from '@nestjs/testing';
import { AppModule } from '../../src/app.module';
import { APP_OPTIONS } from '../../src/common/app-options';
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

export interface TestAppOptions {
  /** Same switch as FAULT_INJECTION_ENABLED. Off by default, like in production. */
  readonly faultInjectionEnabled?: boolean;
  /** Same switch as RATE_LIMIT_PER_SECOND. Unset: no limiter, so unrelated tests never hit it. */
  readonly rateLimitPerSecond?: number;
}

/** Builds the app with the same wiring as main.ts (AppModule.forRoot + configureApp) and captures what it logs. */
export async function createTestApp(
  customize: (builder: TestingModuleBuilder) => TestingModuleBuilder = (b) => b,
  options: TestAppOptions = {},
): Promise<TestApp> {
  const builder = Test.createTestingModule({
    imports: [
      AppModule.forRoot({
        faultInjectionEnabled: options.faultInjectionEnabled ?? false,
      }),
    ],
  });
  const moduleRef = await customize(builder).compile();
  const app =
    moduleRef.createNestApplication<NestExpressApplication>(APP_OPTIONS);
  const logs: CapturedLogs = { info: [], warn: [], error: [] };
  const logger: LoggerService = {
    log: (message: unknown) => void logs.info.push(message),
    warn: (message: unknown) => void logs.warn.push(message),
    error: (message: unknown) => void logs.error.push(message),
  };
  app.useLogger(logger);
  configureApp(app, options.rateLimitPerSecond);
  await app.init();
  return { app, logs };
}
