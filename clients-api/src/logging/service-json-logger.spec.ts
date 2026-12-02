import { ServiceJsonLogger } from './service-json-logger';

function captureStdout(action: () => void): Record<string, unknown> {
  const write = jest
    .spyOn(process.stdout, 'write')
    .mockImplementation(() => true);
  try {
    action();
    return JSON.parse(String(write.mock.calls[0]?.[0])) as Record<
      string,
      unknown
    >;
  } finally {
    write.mockRestore();
  }
}

describe('ServiceJsonLogger', () => {
  it('writes the platform log schema', () => {
    const line = captureStdout(() =>
      new ServiceJsonLogger('clients-api').log('hello', 'Test'),
    );

    expect(line).toMatchObject({
      level: 'INFO',
      service: 'clients-api',
      context: 'Test',
      message: 'hello',
    });
    expect(new Date(String(line['timestamp'])).toISOString()).toBe(
      line['timestamp'],
    );
    expect(line).not.toHaveProperty('pid');
  });

  it('maps Nest levels to platform levels', () => {
    const line = captureStdout(() =>
      new ServiceJsonLogger('clients-api').warn('careful', 'Test'),
    );

    expect(line['level']).toBe('WARN');
  });

  it('builds standalone lines for failures before Nest starts', () => {
    expect(
      ServiceJsonLogger.line('clients-api', 'fatal', 'startup failed'),
    ).toMatchObject({
      level: 'FATAL',
      service: 'clients-api',
      message: 'startup failed',
    });
  });
});
