import { NestExpressApplication } from '@nestjs/platform-express';
import helmet from 'helmet';

/**
 * HTTP hardening shared by the real bootstrap and the e2e tests, so tests exercise the same configuration.
 * - no X-Powered-By: do not advertise the framework;
 * - helmet: nosniff, frame-ancestors, referrer policy and other safe defaults.
 */
export function applyHttpHardening(app: NestExpressApplication): void {
  app.disable('x-powered-by');
  app.use(helmet());
}
