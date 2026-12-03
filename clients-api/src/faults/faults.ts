import { InvalidParameterError, RateLimitedError } from '../common/problem';

/**
 * Fault injection (RF-27): special client ids that simulate the failures order-processor must classify, so
 * transient and definitive failures can be shown end to end with Docker Compose, not only with WireMock.
 * Enabled only with FAULT_INJECTION_ENABLED=true; off by default and absent from the module otherwise.
 */
export const FAULT_RATE_LIMITED_ID = 'CLI-FAIL-429'; // transient: 429 with Retry-After
export const FAULT_INVALID_PARAMETER_ID = 'CLI-FAIL-400'; // definitive: 400

export const FAULT_RETRY_AFTER_SECONDS = 1;
const FAULT_INVALID_PARAMETER_DETAIL =
  'Simulated invalid parameter (fault injection)';

/** The failure a client id simulates, or undefined for a real client. */
export function faultFor(clientId: unknown): Error | undefined {
  switch (clientId) {
    case FAULT_RATE_LIMITED_ID:
      return new RateLimitedError(FAULT_RETRY_AFTER_SECONDS);
    case FAULT_INVALID_PARAMETER_ID:
      return new InvalidParameterError(FAULT_INVALID_PARAMETER_DETAIL);
    default:
      return undefined;
  }
}
