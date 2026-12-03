export const HEADER_CORRELATION_ID = 'X-Correlation-Id';
export const HEADER_ORDER_ID = 'X-Order-Id';
export const HEADER_RETRY_AFTER = 'Retry-After';

export const PROBLEM_CONTENT_TYPE = 'application/problem+json';

/** Lengths come from contracts/openapi/common/problem.yaml. */
export const CORRELATION_ID_MAX_LENGTH = 128;
export const ORDER_ID_MAX_LENGTH = 64;

/**
 * Accepted traceability ids: a safe charset and the contract lengths. Anything else is not trusted (it would end
 * up in logs): the correlation id is replaced by a generated one and the order id is dropped. These headers never
 * cause an error response: the operation documents them but does not validate them.
 */
export const CORRELATION_ID_PATTERN = /^[A-Za-z0-9._:-]{1,128}$/;
export const ORDER_ID_PATTERN = /^[A-Za-z0-9._:-]{1,64}$/;

export const HTTP_OK = 200;
export const HTTP_BAD_REQUEST = 400;
export const HTTP_NOT_FOUND = 404;
export const HTTP_TOO_MANY_REQUESTS = 429;
export const HTTP_INTERNAL_SERVER_ERROR = 500;
export const HTTP_SERVICE_UNAVAILABLE = 503;
export const HTTP_MIN_CLIENT_ERROR = 400;
export const HTTP_MAX_STATUS = 599;
