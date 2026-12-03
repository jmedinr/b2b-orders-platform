export const DEFAULT_PRODUCTS_API_URL = 'http://products-api:8081';
export const DEFAULT_CLIENTS_API_URL = 'http://clients-api:8082';
export const DEFAULT_CONTRACTS_DIR = '/contracts';

export const REQUEST_TIMEOUT_MS = 5_000;

export const HEADER_CONTENT_TYPE = 'content-type';
export const HEADER_CORRELATION_ID = 'x-correlation-id';
export const HEADER_RETRY_AFTER = 'retry-after';
export const HEADER_CONTENT_TYPE_OPTIONS = 'x-content-type-options';
export const HEADER_CACHE_CONTROL = 'cache-control';
export const HEADER_CSP = 'content-security-policy';
export const HEADER_REFERRER_POLICY = 'referrer-policy';
export const REQUEST_HEADER_CORRELATION_ID = 'X-Correlation-Id';

export const MEDIA_TYPE_JSON = 'application/json';
export const MEDIA_TYPE_PROBLEM = 'application/problem+json';

export const SECURITY_HEADERS = {
  nosniff: 'nosniff',
  noStore: 'no-store',
  frameAncestorsNone: "frame-ancestors 'none'",
  noReferrer: 'no-referrer',
} as const;

export const PROBLEM_CODES = {
  productNotFound: 'PRODUCT_NOT_FOUND',
  productNotAvailableInMarket: 'PRODUCT_NOT_AVAILABLE_IN_MARKET',
  invalidParameter: 'INVALID_PARAMETER',
  serviceUnavailable: 'SERVICE_UNAVAILABLE',
  clientNotFound: 'CLIENT_NOT_FOUND',
  rateLimited: 'RATE_LIMITED',
  requestRejected: 'REQUEST_REJECTED',
} as const;

export const PROBLEM_SCHEMA_PATH = 'openapi/common/problem.yaml';
export const PRODUCTS_API_SPEC_PATH = 'openapi/products-api.yaml';
export const CLIENTS_API_SPEC_PATH = 'openapi/clients-api.yaml';

export const FAULT_PRODUCT_UNAVAILABLE = 'PRD-FAIL-503';
export const FAULT_CLIENT_RATE_LIMITED = 'CLI-FAIL-429';
