import { loadConfig } from './config';

describe('loadConfig', () => {
  it('uses port 8082 when PORT is not set', () => {
    expect(loadConfig({}).port).toBe(8082);
  });

  it('reads PORT from the environment', () => {
    expect(loadConfig({ PORT: '9000' }).port).toBe(9000);
  });

  it.each(['abc', '0', '-1', '70000', '80.5'])(
    'rejects invalid PORT "%s"',
    (port) => {
      expect(() => loadConfig({ PORT: port })).toThrow(
        /PORT must be an integer/,
      );
    },
  );
});
