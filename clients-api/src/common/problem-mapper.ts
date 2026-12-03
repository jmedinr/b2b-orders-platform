import { HttpException, HttpStatus } from '@nestjs/common';
import { STATUS_CODES } from 'node:http';
import {
  HEADER_RETRY_AFTER,
  MAX_HTTP_STATUS,
  MIN_CLIENT_ERROR_STATUS,
} from './http';
import {
  DETAIL_INTERNAL,
  DETAIL_MALFORMED_REQUEST,
  DETAIL_RATE_LIMITED,
  DETAIL_REJECTED,
  DETAIL_UNAVAILABLE,
  ProblemCode,
} from './problem';
import { InvalidParameterError, RateLimitedError } from './errors';
import type { ProblemDraft } from './types';

/** Maps any failure to the shared error standard. Server-side causes are never echoed. */
export function toProblemDraft(exception: unknown): ProblemDraft {
  if (exception instanceof InvalidParameterError) {
    return { code: ProblemCode.InvalidParameter, detail: exception.detail };
  }
  if (exception instanceof RateLimitedError) {
    return {
      code: ProblemCode.RateLimited,
      detail: DETAIL_RATE_LIMITED,
      headers: { [HEADER_RETRY_AFTER]: String(exception.retryAfterSeconds) },
    };
  }
  const status = httpStatusOf(exception);
  if (status === undefined) {
    return { code: ProblemCode.InternalError, detail: DETAIL_INTERNAL };
  }
  return fromStatus(status);
}

function fromStatus(status: HttpStatus): ProblemDraft {
  if (status === HttpStatus.BAD_REQUEST) {
    return {
      code: ProblemCode.InvalidParameter,
      detail: DETAIL_MALFORMED_REQUEST,
    };
  }
  if (status === HttpStatus.TOO_MANY_REQUESTS) {
    return { code: ProblemCode.RateLimited, detail: DETAIL_RATE_LIMITED };
  }
  if (status === HttpStatus.SERVICE_UNAVAILABLE) {
    return {
      code: ProblemCode.ServiceUnavailable,
      detail: DETAIL_UNAVAILABLE,
    };
  }
  if (status >= HttpStatus.INTERNAL_SERVER_ERROR) {
    return { code: ProblemCode.InternalError, detail: DETAIL_INTERNAL };
  }
  return {
    code: ProblemCode.RequestRejected,
    detail: DETAIL_REJECTED,
    status,
    title: STATUS_CODES[status] ?? DETAIL_REJECTED,
  };
}

/**
 * Only failures that are meant to reach the client keep their status: Nest exceptions, Express' bad URI
 * encoding and http-errors flagged `expose` (what Express and body parsers raise for 4xx). Any other error,
 * even one that happens to carry a `status`, is an unexpected failure (500).
 */
function httpStatusOf(exception: unknown): HttpStatus | undefined {
  if (exception instanceof HttpException) {
    return exception.getStatus();
  }
  if (exception instanceof URIError) {
    // Express flags it with status 400 but without `expose`.
    return HttpStatus.BAD_REQUEST;
  }
  return exposedStatusOf(exception);
}

function exposedStatusOf(exception: unknown): HttpStatus | undefined {
  if (typeof exception !== 'object' || exception === null) {
    return undefined;
  }
  const { status, expose } = exception as {
    status?: unknown;
    expose?: unknown;
  };
  const isExposedHttpError =
    expose === true &&
    typeof status === 'number' &&
    Number.isInteger(status) &&
    status >= MIN_CLIENT_ERROR_STATUS &&
    status <= MAX_HTTP_STATUS;
  return isExposedHttpError ? status : undefined;
}
