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
const SAFE_ID_CHARSET = '[A-Za-z0-9._:-]';
const safeIdPattern = (maxLength: number): RegExp =>
  new RegExp(`^${SAFE_ID_CHARSET}{1,${maxLength}}$`);
export const CORRELATION_ID_PATTERN = safeIdPattern(CORRELATION_ID_MAX_LENGTH);
export const ORDER_ID_PATTERN = safeIdPattern(ORDER_ID_MAX_LENGTH);

export const MIN_CLIENT_ERROR_STATUS = 400;
export const MAX_HTTP_STATUS = 599;

export const HEALTH_PATH = '/health';
export const RATE_LIMIT_RETRY_AFTER_SECONDS = 1;
