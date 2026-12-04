import { Logger } from '@nestjs/common';
import type { NextFunction, Request, Response } from 'express';
import { ACCESS_LOG_CONTEXT } from './constants';
import { correlationIdOf } from './correlation.middleware';
import { HEADER_ORDER_ID, ORDER_ID_PATTERN } from './http';

const logger = new Logger(ACCESS_LOG_CONTEXT);

/** One structured line per request. It never logs bodies or query values. */
export function accessLogMiddleware(
  req: Request,
  res: Response,
  next: NextFunction,
): void {
  const start = performance.now();
  res.once('close', () => {
    const orderId = req.header(HEADER_ORDER_ID);
    logger.log({
      message: 'request completed',
      event: 'http_request',
      method: req.method,
      path: req.path,
      // A request that ended without a response (client gave up) has no status to report.
      ...(res.writableFinished ? { status: res.statusCode } : {}),
      durationMs: Math.round(performance.now() - start),
      correlationId: correlationIdOf(res),
      ...(orderId !== undefined && ORDER_ID_PATTERN.test(orderId)
        ? { orderId }
        : {}),
    });
  });
  next();
}
