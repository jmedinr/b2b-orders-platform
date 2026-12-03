import { randomUUID } from 'node:crypto';
import type { NextFunction, Request, Response } from 'express';
import { CORRELATION_ID_LOCAL } from './constants';
import { CORRELATION_ID_PATTERN, HEADER_CORRELATION_ID } from './http';

/**
 * Reads X-Correlation-Id (or generates one), keeps it for the rest of the request and echoes it on every
 * response, errors included. An invalid incoming value is replaced, never rejected.
 */
export function correlationMiddleware(
  req: Request,
  res: Response,
  next: NextFunction,
): void {
  const incoming = req.header(HEADER_CORRELATION_ID);
  const id =
    incoming !== undefined && CORRELATION_ID_PATTERN.test(incoming)
      ? incoming
      : randomUUID();
  res.locals[CORRELATION_ID_LOCAL] = id;
  res.setHeader(HEADER_CORRELATION_ID, id);
  next();
}

/** Correlation id of the request in progress (empty if the middleware did not run). */
export function correlationIdOf(res: Response): string {
  const id: unknown = res.locals[CORRELATION_ID_LOCAL];
  return typeof id === 'string' ? id : '';
}
