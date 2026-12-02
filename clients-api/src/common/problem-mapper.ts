import { HttpException } from '@nestjs/common';
import { STATUS_CODES } from 'node:http';
import {
  HEADER_RETRY_AFTER,
  HTTP_BAD_REQUEST,
  HTTP_INTERNAL_SERVER_ERROR,
  HTTP_MAX_STATUS,
  HTTP_MIN_CLIENT_ERROR,
  HTTP_SERVICE_UNAVAILABLE,
  HTTP_TOO_MANY_REQUESTS,
} from './http';
import {
  DETAIL_INTERNAL,
  DETAIL_MALFORMED_REQUEST,
  DETAIL_RATE_LIMITED,
  DETAIL_REJECTED,
  DETAIL_UNAVAILABLE,
  InvalidParameterError,
  ProblemCode,
  ProblemDraft,
  RateLimitedError,
} from './problem';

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

function fromStatus(status: number): ProblemDraft {
  if (status === HTTP_BAD_REQUEST) {
    return {
      code: ProblemCode.InvalidParameter,
      detail: DETAIL_MALFORMED_REQUEST,
    };
  }
  if (status === HTTP_TOO_MANY_REQUESTS) {
    return { code: ProblemCode.RateLimited, detail: DETAIL_RATE_LIMITED };
  }
  if (status === HTTP_SERVICE_UNAVAILABLE) {
    return {
      code: ProblemCode.ServiceUnavailable,
      detail: DETAIL_UNAVAILABLE,
    };
  }
  if (status >= HTTP_INTERNAL_SERVER_ERROR) {
    return { code: ProblemCode.InternalError, detail: DETAIL_INTERNAL };
  }
  return {
    code: ProblemCode.RequestRejected,
    detail: DETAIL_REJECTED,
    status,
    title: STATUS_CODES[status] ?? DETAIL_REJECTED,
  };
}

/** Nest exceptions and the HTTP errors raised by Express (bad URI encoding, body parsing) carry a status. */
function httpStatusOf(exception: unknown): number | undefined {
  if (exception instanceof HttpException) {
    return exception.getStatus();
  }
  if (typeof exception !== 'object' || exception === null) {
    return undefined;
  }
  const { status, statusCode } = exception as {
    status?: unknown;
    statusCode?: unknown;
  };
  const candidate = typeof status === 'number' ? status : statusCode;
  const isHttpError =
    typeof candidate === 'number' &&
    Number.isInteger(candidate) &&
    candidate >= HTTP_MIN_CLIENT_ERROR &&
    candidate <= HTTP_MAX_STATUS;
  return isHttpError ? candidate : undefined;
}
