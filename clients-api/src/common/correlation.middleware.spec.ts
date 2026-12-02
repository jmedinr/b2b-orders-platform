import type { Request, Response } from 'express';
import {
  correlationIdOf,
  correlationMiddleware,
} from './correlation.middleware';

function run(incoming: string | undefined): {
  res: Response;
  next: jest.Mock;
} {
  const req = { header: () => incoming } as unknown as Request;
  const headers: Record<string, string> = {};
  const res = {
    locals: {},
    setHeader: (name: string, value: string) => {
      headers[name] = value;
    },
    headers,
  } as unknown as Response;
  const next = jest.fn();
  correlationMiddleware(req, res, next);
  return { res, next };
}

describe('correlationMiddleware', () => {
  it('keeps a valid incoming id and calls next', () => {
    const { res, next } = run('evt-1:a.b_C');

    expect(correlationIdOf(res)).toBe('evt-1:a.b_C');
    expect(next).toHaveBeenCalledTimes(1);
  });

  it.each([undefined, '', 'has space', 'semi;colon', 'x'.repeat(129)])(
    'generates an id for %j',
    (incoming) => {
      const { res, next } = run(incoming);

      expect(correlationIdOf(res)).toMatch(/^[0-9a-f-]{36}$/);
      expect(next).toHaveBeenCalledTimes(1);
    },
  );

  it('returns an empty id outside a request', () => {
    expect(correlationIdOf({ locals: {} } as unknown as Response)).toBe('');
  });
});
