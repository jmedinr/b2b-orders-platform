import { Logger } from '@nestjs/common';
import {
  firstCallArg,
  mockRequest,
  mockResponse,
} from '../../test/support/http-mocks';
import { accessLogMiddleware } from './access-log.middleware';

describe('accessLogMiddleware', () => {
  let logged: jest.SpyInstance;

  beforeEach(() => {
    logged = jest.spyOn(Logger.prototype, 'log').mockImplementation();
  });
  afterEach(() => jest.restoreAllMocks());

  function run(orderId?: string, finished = true) {
    const { res, emit } = mockResponse();
    (res as { writableFinished: boolean }).writableFinished = finished;
    const next = jest.fn();
    accessLogMiddleware(
      mockRequest({
        originalUrl: '/clients/CLI-1?name=Secret',
        header: () => orderId,
      } as never),
      res,
      next,
    );
    emit('close');
    return { next, line: firstCallArg(logged) as Record<string, unknown> };
  }

  it('logs one line with the tracking keys and no query values', () => {
    const { next, line } = run('ORD-1');

    expect(next).toHaveBeenCalled();
    expect(line).toMatchObject({
      event: 'http_request',
      method: 'GET',
      path: '/clients/CLI-1',
      status: 200,
      correlationId: 'corr-1',
      orderId: 'ORD-1',
    });
    expect(line['durationMs']).toEqual(expect.any(Number));
    expect(JSON.stringify(line)).not.toContain('Secret');
  });

  it('drops an unsafe order id', () => {
    expect(run('<script>').line).not.toHaveProperty('orderId');
  });

  it('reports no status when the response never finished', () => {
    expect(run(undefined, false).line).not.toHaveProperty('status');
  });
});
