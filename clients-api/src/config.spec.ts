import { loadConfig } from './config';

describe('loadConfig', () => {
  it('uses port 8082 and a 10s shutdown timeout by default', () => {
    expect(loadConfig({})).toEqual({
      port: 8082,
      shutdownTimeoutMs: 10_000,
      faultInjectionEnabled: false,
      rateLimitPerSecond: 200,
    });
  });

  it('reads PORT and SHUTDOWN_TIMEOUT from the environment', () => {
    expect(loadConfig({ PORT: '9000', SHUTDOWN_TIMEOUT: '3s' })).toEqual({
      port: 9000,
      shutdownTimeoutMs: 3_000,
      faultInjectionEnabled: false,
      rateLimitPerSecond: 200,
    });
  });

  it.each(['abc', '0', '-1', '70000', '80.5'])(
    'rejects invalid PORT "%s"',
    (port) => {
      expect(() => loadConfig({ PORT: port })).toThrow(
        /PORT must be an integer/,
      );
    },
  );

  it('reads RATE_LIMIT_PER_SECOND from the environment', () => {
    expect(loadConfig({ RATE_LIMIT_PER_SECOND: '50' }).rateLimitPerSecond).toBe(
      50,
    );
  });

  it.each(['0', '-1', 'fast', '1.5'])(
    'rejects invalid RATE_LIMIT_PER_SECOND "%s"',
    (value) => {
      expect(() => loadConfig({ RATE_LIMIT_PER_SECOND: value })).toThrow(
        /RATE_LIMIT_PER_SECOND must be a positive integer/,
      );
    },
  );

  it.each(['10', 'ten', '0s', '-5s', '1.5s', '10ms'])(
    'rejects invalid SHUTDOWN_TIMEOUT "%s"',
    (timeout) => {
      expect(() => loadConfig({ SHUTDOWN_TIMEOUT: timeout })).toThrow(
        /SHUTDOWN_TIMEOUT must be/,
      );
    },
  );

  it('keeps fault injection off unless explicitly enabled', () => {
    expect(
      loadConfig({ FAULT_INJECTION_ENABLED: '' }).faultInjectionEnabled,
    ).toBe(false);
    expect(
      loadConfig({ FAULT_INJECTION_ENABLED: 'false' }).faultInjectionEnabled,
    ).toBe(false);
    expect(
      loadConfig({ FAULT_INJECTION_ENABLED: 'true' }).faultInjectionEnabled,
    ).toBe(true);
  });

  it.each(['TRUE', 'True', '1', 'yes', 'ture', ' true'])(
    'rejects FAULT_INJECTION_ENABLED "%s": a typo must stop the service, not flip the feature',
    (value) => {
      expect(() => loadConfig({ FAULT_INJECTION_ENABLED: value })).toThrow(
        /FAULT_INJECTION_ENABLED must be true or false/,
      );
    },
  );
});
