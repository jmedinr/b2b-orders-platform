import { warnIfFaultInjectionEnabled } from './fault-injection-warning';

describe('warnIfFaultInjectionEnabled', () => {
  const logger = () => ({ log: jest.fn(), error: jest.fn(), warn: jest.fn() });

  it('warns loudly at startup, naming the fault ids, when enabled', () => {
    const spy = logger();

    warnIfFaultInjectionEnabled({ faultInjectionEnabled: true }, spy);

    expect(spy.warn).toHaveBeenCalledTimes(1);
    const [message, context] = spy.warn.mock.calls[0] as [string, string];
    expect(message).toContain('FAULT INJECTION ENABLED');
    expect(message).toContain('CLI-FAIL-429');
    expect(message).toContain('CLI-FAIL-400');
    expect(context).toBe('Bootstrap');
  });

  it('stays silent when disabled', () => {
    const spy = logger();

    warnIfFaultInjectionEnabled({ faultInjectionEnabled: false }, spy);

    expect(spy.warn).not.toHaveBeenCalled();
  });
});
