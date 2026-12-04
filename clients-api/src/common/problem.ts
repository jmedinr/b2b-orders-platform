import { HttpStatus } from '@nestjs/common';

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
  Record<ProblemCode, { readonly status: HttpStatus; readonly title: string }>
> = {
  [ProblemCode.InvalidParameter]: {
    status: HttpStatus.BAD_REQUEST,
    title: 'Invalid parameter',
  },
  [ProblemCode.ClientNotFound]: {
    status: HttpStatus.NOT_FOUND,
    title: 'Client not found',
  },
  [ProblemCode.RateLimited]: {
    status: HttpStatus.TOO_MANY_REQUESTS,
    title: 'Too many requests',
  },
  [ProblemCode.InternalError]: {
    status: HttpStatus.INTERNAL_SERVER_ERROR,
    title: 'Internal error',
  },
  [ProblemCode.ServiceUnavailable]: {
    status: HttpStatus.SERVICE_UNAVAILABLE,
    title: 'Service unavailable',
  },
  // The status is replaced per occurrence.
  [ProblemCode.RequestRejected]: {
    status: HttpStatus.BAD_REQUEST,
    title: 'Request rejected',
  },
};

/** Generic details: the real cause is logged, never sent to the client. */
export const DETAIL_INTERNAL = 'An unexpected error occurred';
export const DETAIL_UNAVAILABLE = 'The service is temporarily unavailable';
export const DETAIL_MALFORMED_REQUEST = 'The request is malformed';
export const DETAIL_REJECTED = 'The request was rejected';
export const DETAIL_RATE_LIMITED = 'Too many requests, retry later';
