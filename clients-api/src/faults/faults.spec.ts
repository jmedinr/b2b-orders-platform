import { InvalidParameterError, RateLimitedError } from '../common/problem';
import { faultFor } from './faults';

describe('faultFor', () => {
  it('simulates a transient rate limit for CLI-FAIL-429', () => {
    const fault = faultFor('CLI-FAIL-429');

    expect(fault).toBeInstanceOf(RateLimitedError);
    expect((fault as RateLimitedError).retryAfterSeconds).toBe(1);
  });

  it('simulates a definitive invalid parameter for CLI-FAIL-400', () => {
    expect(faultFor('CLI-FAIL-400')).toBeInstanceOf(InvalidParameterError);
  });

  it.each(['CLI-99821', 'cli-fail-429', 'CLI-FAIL-429 ', '', undefined, 42])(
    'does not touch %j',
    (id) => {
      expect(faultFor(id)).toBeUndefined();
    },
  );
});
