import { CallHandler, ExecutionContext, Logger } from '@nestjs/common';
import { firstValueFrom, of } from 'rxjs';
import { mockRequest, mockResponse } from '../../test/support/http-mocks';
import { RateLimitedError } from '../common/errors';
import { FAULT_RATE_LIMITED_ID } from './faults.constants';
import { FaultInjectionInterceptor } from './fault-injection.interceptor';

function contextFor(clientId?: string): ExecutionContext {
  const req = mockRequest({ params: clientId ? { clientId } : {} });
  return {
    switchToHttp: () => ({
      getRequest: () => req,
      getResponse: () => mockResponse().res,
    }),
  } as unknown as ExecutionContext;
}

describe('FaultInjectionInterceptor', () => {
  const interceptor = new FaultInjectionInterceptor();
  const next: CallHandler = { handle: () => of('real') };

  let warned: jest.SpyInstance;

  beforeEach(() => {
    warned = jest.spyOn(Logger.prototype, 'warn').mockImplementation();
  });
  afterEach(() => jest.restoreAllMocks());

  it('fails with the simulated error for a fault id and logs it', async () => {
    const result = interceptor.intercept(
      contextFor(FAULT_RATE_LIMITED_ID),
      next,
    );

    await expect(firstValueFrom(result)).rejects.toBeInstanceOf(
      RateLimitedError,
    );
    expect(warned).toHaveBeenCalled();
  });

  it.each(['CLI-99821', undefined])(
    'lets %s through untouched',
    async (clientId) => {
      const result = interceptor.intercept(contextFor(clientId), next);

      await expect(firstValueFrom(result)).resolves.toBe('real');
    },
  );
});
