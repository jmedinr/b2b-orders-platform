import type { NextFunction, Request, Response } from 'express';
import { createRateLimitMiddleware } from './rate-limit.middleware';

function run(
  middleware: ReturnType<typeof createRateLimitMiddleware>,
  path = '/clients/CLI-1',
) {
  const next = jest.fn() as unknown as NextFunction & jest.Mock;
  const headers: Record<string, string> = {};
  const status = jest.fn().mockReturnThis();
  const res = {
    locals: {},
    getHeader: () => undefined,
    setHeader: (name: string, value: string) => {
      headers[name] = value;
    },
    status,
    type: jest.fn().mockReturnThis(),
    json: jest.fn().mockReturnThis(),
  } as unknown as Response;
  const req = { path, originalUrl: path } as Request;
  middleware(req, res, next);
  return { next, status, headers };
}

describe('createRateLimitMiddleware', () => {
  it('answers 429 with Retry-After once the burst is spent, and refills over time', () => {
    let clock = 0;
    const middleware = createRateLimitMiddleware(2, () => clock);
    expect(run(middleware).next).toHaveBeenCalled();
    expect(run(middleware).next).toHaveBeenCalled();

    const limited = run(middleware);
    expect(limited.next).not.toHaveBeenCalled();
    expect(limited.status).toHaveBeenCalledWith(429);
    expect(limited.headers['Retry-After']).toBe('1');

    clock += 500;
    expect(run(middleware).next).toHaveBeenCalled();
  });

  it('never limits the health endpoint', () => {
    const middleware = createRateLimitMiddleware(1, () => 0);
    run(middleware);
    expect(run(middleware, '/health').next).toHaveBeenCalled();
  });
});
