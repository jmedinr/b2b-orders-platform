import { InvalidParameterError, RateLimitedError } from '../common/errors';
import {
  FAULT_INVALID_PARAMETER_DETAIL,
  FAULT_INVALID_PARAMETER_ID,
  FAULT_RATE_LIMITED_ID,
  FAULT_RETRY_AFTER_SECONDS,
} from './faults.constants';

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
