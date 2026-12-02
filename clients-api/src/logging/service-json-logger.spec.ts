import { ServiceJsonLogger } from './service-json-logger';

describe('ServiceJsonLogger', () => {
  it('writes one JSON line per message including the service name', () => {
    const write = jest
      .spyOn(process.stdout, 'write')
      .mockImplementation(() => true);
    try {
      new ServiceJsonLogger('clients-api').log('hello', 'Test');

      const line = String(write.mock.calls[0]?.[0]);
      expect(JSON.parse(line)).toMatchObject({
        level: 'log',
        service: 'clients-api',
        context: 'Test',
        message: 'hello',
      });
    } finally {
      write.mockRestore();
    }
  });
});
