import type { Request, Response } from 'express';

export interface MockResponse {
  readonly res: Response;
  readonly headers: Record<string, string>;
  readonly status: jest.Mock;
  readonly json: jest.Mock;
  readonly end: jest.Mock;
}

/** Minimal Express response: records headers and the status/body sent, and lets tests fire 'close'. */
export function mockResponse(
  options: { headersSent?: boolean; correlationId?: string } = {},
): MockResponse & { emit: (event: string) => void } {
  const headers: Record<string, string> = {};
  const listeners: Record<string, () => void> = {};
  const status = jest.fn().mockReturnThis();
  const json = jest.fn().mockReturnThis();
  const end = jest.fn().mockReturnThis();
  const res = {
    locals: { correlationId: options.correlationId ?? 'corr-1' },
    headersSent: options.headersSent ?? false,
    writableFinished: true,
    statusCode: 200,
    setHeader: (name: string, value: string) => {
      headers[name] = value;
    },
    status,
    type: jest.fn().mockReturnThis(),
    json,
    end,
    once: (event: string, listener: () => void) => {
      listeners[event] = listener;
    },
  } as unknown as Response;
  return {
    res,
    headers,
    status,
    json,
    end,
    emit: (event) => listeners[event]?.(),
  };
}

export function mockRequest(overrides: Partial<Request> = {}): Request {
  return {
    method: 'GET',
    path: '/clients/CLI-1',
    originalUrl: '/clients/CLI-1',
    params: {},
    header: () => undefined,
    ...overrides,
  } as unknown as Request;
}

export function hostFor(req: Request, res: Response) {
  return {
    switchToHttp: () => ({ getRequest: () => req, getResponse: () => res }),
  } as never;
}

/** First argument of the first call of a mock, typed for assertions. */
export function firstCallArg(mock: jest.Mock | jest.SpyInstance): unknown {
  return (mock.mock.calls as unknown[][])[0]?.[0];
}
