import {
  HTTP_BAD_REQUEST,
  HTTP_INTERNAL_SERVER_ERROR,
  HTTP_NOT_FOUND,
  HTTP_SERVICE_UNAVAILABLE,
  HTTP_TOO_MANY_REQUESTS,
} from './http';

/**
 * Stable, machine-readable error codes of the shared error standard (contracts/openapi/common/problem.yaml).
 * Consumers branch on the code, never on title or detail.
 */
export const ProblemCode = {
  InvalidParameter: 'INVALID_PARAMETER',
  ClientNotFound: 'CLIENT_NOT_FOUND',
  RateLimited: 'RATE_LIMITED',
  InternalError: 'INTERNAL_ERROR',
  ServiceUnavailable: 'SERVICE_UNAVAILABLE',
  /** Any other 4xx (unknown route, wrong method): keeps its status, so it is never mistaken for a business 404. */
  RequestRejected: 'REQUEST_REJECTED',
} as const;
export type ProblemCode = (typeof ProblemCode)[keyof typeof ProblemCode];

export const PROBLEM_TYPE_PREFIX = 'urn:b2b-orders:problem:';

/** What never changes between occurrences of a code: its status and title. */
export const PROBLEM_KINDS: Readonly<
  Record<ProblemCode, { readonly status: number; readonly title: string }>
> = {
  [ProblemCode.InvalidParameter]: {
    status: HTTP_BAD_REQUEST,
    title: 'Invalid parameter',
  },
  [ProblemCode.ClientNotFound]: {
    status: HTTP_NOT_FOUND,
    title: 'Client not found',
  },
  [ProblemCode.RateLimited]: {
    status: HTTP_TOO_MANY_REQUESTS,
    title: 'Too many requests',
  },
  [ProblemCode.InternalError]: {
    status: HTTP_INTERNAL_SERVER_ERROR,
    title: 'Internal error',
  },
  [ProblemCode.ServiceUnavailable]: {
    status: HTTP_SERVICE_UNAVAILABLE,
    title: 'Service unavailable',
  },
  // The status is replaced per occurrence.
  [ProblemCode.RequestRejected]: {
    status: HTTP_BAD_REQUEST,
    title: 'Request rejected',
  },
};

/** Generic details: the real cause is logged, never sent to the client. */
export const DETAIL_INTERNAL = 'An unexpected error occurred';
export const DETAIL_UNAVAILABLE = 'The service is temporarily unavailable';
export const DETAIL_MALFORMED_REQUEST = 'The request is malformed';
export const DETAIL_REJECTED = 'The request was rejected';
export const DETAIL_RATE_LIMITED = 'Too many requests, retry later';

/** RFC 9457 problem details extended with code, correlationId and timestamp. */
export interface Problem {
  readonly type: string;
  readonly title: string;
  readonly status: number;
  readonly detail?: string;
  readonly instance?: string;
  readonly code: ProblemCode;
  readonly correlationId: string;
  readonly timestamp: string;
}

/** What a failure contributes to its problem; the request completes the rest (instance, correlationId...). */
export interface ProblemDraft {
  readonly code: ProblemCode;
  readonly detail: string;
  /** Only for codes whose status varies per occurrence (REQUEST_REJECTED). */
  readonly status?: number;
  readonly title?: string;
  readonly headers?: Readonly<Record<string, string>>;
}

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
