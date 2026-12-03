import { NestExpressApplication } from '@nestjs/platform-express';
import type { NextFunction, Request, Response } from 'express';
import helmet from 'helmet';

/** The API serves JSON only: nothing may be loaded or framed, and nothing is cacheable. */
const CONTENT_SECURITY_POLICY = {
  useDefaults: false,
  directives: { defaultSrc: ["'none'"], frameAncestors: ["'none'"] },
};

function noStore(_req: Request, res: Response, next: NextFunction): void {
  res.setHeader('Cache-Control', 'no-store');
  next();
}

/**
 * HTTP hardening shared by the real bootstrap and the e2e tests, so tests exercise the same configuration.
 * Same headers as products-api (RS-08):
 * - no X-Powered-By: do not advertise the framework;
 * - nosniff, Referrer-Policy: no-referrer and a CSP that denies everything (helmet);
 * - Cache-Control: no-store on every response;
 * - no HSTS: the service speaks plain HTTP inside the platform network.
 */
export function applyHttpHardening(app: NestExpressApplication): void {
  app.disable('x-powered-by');
  app.use(
    helmet({
      contentSecurityPolicy: CONTENT_SECURITY_POLICY,
      strictTransportSecurity: false,
    }),
  );
  app.use(noStore);
}
