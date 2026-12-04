import { DETAIL_RATE_LIMITED } from './problem';

/** The request parameters are invalid (400 INVALID_PARAMETER). The detail must never contain rejected values. */
export class InvalidParameterError extends Error {
  constructor(readonly detail: string) {
    super(detail);
    this.name = 'InvalidParameterError';
  }
}

/** Temporary rate limit (429 RATE_LIMITED); the client may retry after the given seconds. */
export class RateLimitedError extends Error {
  constructor(readonly retryAfterSeconds: number) {
    super(DETAIL_RATE_LIMITED);
    this.name = 'RateLimitedError';
  }
}
