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

  it('puts the fields of a structured message at the top level', () => {
    const line = captureStdout(() =>
      new ServiceJsonLogger('clients-api').log(
        { message: 'request completed', correlationId: 'c-1', status: 200 },
        'AccessLog',
      ),
    );

    expect(line).toMatchObject({
      message: 'request completed',
      correlationId: 'c-1',
      status: 200,
      context: 'AccessLog',
    });
  });

  it('never lets a field overwrite the platform keys', () => {
    const line = captureStdout(() =>
      new ServiceJsonLogger('clients-api').log({
        message: 'm',
        service: 'evil',
        level: 'FATAL',
      }),
    );

    expect(line).toMatchObject({ service: 'clients-api', level: 'INFO' });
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
