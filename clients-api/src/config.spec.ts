import { loadConfig } from './config';

describe('loadConfig', () => {
  it('uses port 8082 and a 10s shutdown timeout by default', () => {
    expect(loadConfig({})).toEqual({ port: 8082, shutdownTimeoutMs: 10_000 });
  });

  it('reads PORT and SHUTDOWN_TIMEOUT from the environment', () => {
    expect(loadConfig({ PORT: '9000', SHUTDOWN_TIMEOUT: '3s' })).toEqual({
      port: 9000,
      shutdownTimeoutMs: 3_000,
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

  it.each(['10', 'ten', '0s', '-5s', '1.5s', '10ms'])(
    'rejects invalid SHUTDOWN_TIMEOUT "%s"',
    (timeout) => {
      expect(() => loadConfig({ SHUTDOWN_TIMEOUT: timeout })).toThrow(
        /SHUTDOWN_TIMEOUT must be/,
      );
    },
  );
});
