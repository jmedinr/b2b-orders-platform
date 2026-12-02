import { applyDecorators } from '@nestjs/common';
import {
  ApiHeader,
  ApiResponseOptions,
  ApiResponse,
  getSchemaPath,
  ApiExtraModels,
} from '@nestjs/swagger';
import {
  CORRELATION_ID_MAX_LENGTH,
  HEADER_CORRELATION_ID,
  HEADER_ORDER_ID,
  HEADER_RETRY_AFTER,
  HTTP_BAD_REQUEST,
  HTTP_INTERNAL_SERVER_ERROR,
  HTTP_SERVICE_UNAVAILABLE,
  HTTP_TOO_MANY_REQUESTS,
  ORDER_ID_MAX_LENGTH,
  PROBLEM_CONTENT_TYPE,
} from './http';
import { ProblemDto } from './problem.dto';

const RETRY_AFTER_NOTE =
  'Seconds to wait or an HTTP-date (RFC 9110). Consumers cap the wait at 2 s.';

type HeaderObject = NonNullable<ApiResponseOptions['headers']>[string];

const CORRELATION_RESPONSE_HEADER: HeaderObject = {
  description: 'Correlation identifier echoed back (or generated when absent).',
  schema: { type: 'string' },
};

const RETRY_AFTER_RESPONSE_HEADER: HeaderObject = {
  description: RETRY_AFTER_NOTE,
  schema: {
    oneOf: [
      { type: 'integer', minimum: 0 },
      {
        type: 'string',
        description: 'HTTP-date, e.g. "Wed, 21 Oct 2026 07:28:00 GMT"',
      },
    ],
  },
};

/** Response of the shared error standard: application/problem+json with the correlation header. */
export function ApiProblemResponse(
  status: number,
  description: string,
  options: { retryAfter?: boolean; example?: Record<string, unknown> } = {},
): MethodDecorator {
  return ApiResponse({
    status,
    description,
    headers: {
      ...(options.retryAfter
        ? { [HEADER_RETRY_AFTER]: RETRY_AFTER_RESPONSE_HEADER }
        : {}),
      [HEADER_CORRELATION_ID]: CORRELATION_RESPONSE_HEADER,
    },
    content: {
      [PROBLEM_CONTENT_TYPE]: {
        schema: { $ref: getSchemaPath(ProblemDto) },
        ...(options.example ? { example: options.example } : {}),
      },
    },
  });
}

/** Traceability headers: documented, never validated (a bad value is replaced or ignored, not rejected). */
export function ApiTraceabilityHeaders(): MethodDecorator {
  return applyDecorators(
    ApiHeader({
      name: HEADER_CORRELATION_ID,
      required: false,
      description:
        'Propagated correlation identifier. order-processor sends the incoming eventId.',
      schema: { type: 'string', maxLength: CORRELATION_ID_MAX_LENGTH },
    }),
    ApiHeader({
      name: HEADER_ORDER_ID,
      required: false,
      description:
        'Order being processed, for log correlation only. Has no effect on the response.',
      schema: { type: 'string', maxLength: ORDER_ID_MAX_LENGTH },
    }),
  );
}

export const CORRELATION_ID_RESPONSE_HEADERS: Record<string, HeaderObject> = {
  [HEADER_CORRELATION_ID]: CORRELATION_RESPONSE_HEADER,
};

/** Errors every operation can answer, in the shared standard. */
export function ApiCommonProblemResponses(): MethodDecorator {
  return applyDecorators(
    ApiExtraModels(ProblemDto),
    ApiProblemResponse(
      HTTP_BAD_REQUEST,
      'Invalid request parameters (code INVALID_PARAMETER). Definitive, never retried.',
    ),
    ApiProblemResponse(
      HTTP_TOO_MANY_REQUESTS,
      'Temporary rate limit. Retryable; honour Retry-After when present.',
      { retryAfter: true },
    ),
    ApiProblemResponse(
      HTTP_INTERNAL_SERVER_ERROR,
      'Unexpected server error. Treated as transient and retryable.',
    ),
    ApiProblemResponse(
      HTTP_SERVICE_UNAVAILABLE,
      'Temporarily unavailable. Retryable; honour Retry-After when present.',
      { retryAfter: true },
    ),
  );
}
