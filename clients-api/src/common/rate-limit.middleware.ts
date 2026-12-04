import type { NextFunction, Request, Response } from 'express';
import { MS_PER_SECOND } from './constants';
import { HEALTH_PATH, RATE_LIMIT_RETRY_AFTER_SECONDS } from './http';
import { RateLimitedError } from './errors';
import { toProblemDraft } from './problem-mapper';
import { sendProblem } from './problem-response';

/**
 * Global per-instance token bucket: `perSecond` tokens refill continuously, up to a burst of `perSecond`.
 * The liveness endpoint is exempt so an overloaded service is not also reported dead by its healthcheck.
 */
export function createRateLimitMiddleware(
  perSecond: number,
  now: () => number = () => performance.now(),
) {
  let tokens = perSecond;
  let last = now();
  const allow = (): boolean => {
    const current = now();
    tokens = Math.min(
      perSecond,
      tokens + ((current - last) / MS_PER_SECOND) * perSecond,
    );
    last = current;
    if (tokens < 1) {
      return false;
    }
    tokens -= 1;
    return true;
  };
  return (req: Request, res: Response, next: NextFunction): void => {
    if (req.path === HEALTH_PATH || allow()) {
      next();
      return;
    }
    sendProblem(
      toProblemDraft(new RateLimitedError(RATE_LIMIT_RETRY_AFTER_SECONDS)),
      req,
      res,
    );
  };
}
