import { request as httpRequest } from 'node:http';
import { AddressInfo } from 'node:net';
import { NestExpressApplication } from '@nestjs/platform-express';
import request from 'supertest';
import { createTestApp } from './support/test-app';

interface RawResponse {
  readonly status: number;
  readonly headers: Record<string, string | string[] | undefined>;
  readonly body: string;
}

describe('HTTP hardening (e2e)', () => {
  let app: NestExpressApplication;
  let port: number;

  beforeAll(async () => {
    ({ app } = await createTestApp());
    await app.listen(0, '127.0.0.1');
    port = (app.getHttpServer().address() as AddressInfo).port;
  });

  afterAll(async () => {
    await app.close();
  });

  /** Sends the path exactly as given, without the client library encoding it. */
  function raw(
    method: string,
    path: string,
    body?: Buffer,
  ): Promise<RawResponse> {
    return new Promise((resolve, reject) => {
      const req = httpRequest(
        { host: '127.0.0.1', port, method, path },
        (res) => {
          const chunks: Buffer[] = [];
          res.on('data', (chunk: Buffer) => chunks.push(chunk));
          res.on('end', () =>
            resolve({
              status: res.statusCode ?? 0,
              headers: res.headers,
              body: Buffer.concat(chunks).toString('utf8'),
            }),
          );
        },
      );
      req.on('error', reject);
      req.end(body);
    });
  }

  describe('problem instance', () => {
    it.each([
      ['raw markup', '/clients/<b>"x"{y}', '/clients/%3Cb%3E%22x%22%7By%7D'],
      ['already encoded input', '/clients/%3Cb%3E', '/clients/%3Cb%3E'],
    ])('never echoes raw characters (%s)', async (_name, path, expected) => {
      const response = await raw('GET', path);
      const problem = JSON.parse(response.body) as Record<string, string>;

      expect(response.status).toBe(400);
      expect(problem['instance']).toBe(expected);
      expect(problem['instance']).toMatch(/^[A-Za-z0-9\-._~!$&'()*+,;=:@/%]*$/);
    });

    it('leaves the query string out', async () => {
      const response = await raw('GET', '/clients/CLI-00000?token=<secret>');

      expect(JSON.parse(response.body)).toMatchObject({
        instance: '/clients/CLI-00000',
      });
    });
  });

  describe('no documentation UI at runtime', () => {
    it.each(['/docs', '/api', '/api-json', '/swagger', '/openapi.json'])(
      '%s answers 404 REQUEST_REJECTED',
      async (path) => {
        const response = await request(app.getHttpServer()).get(path);

        expect(response.status).toBe(404);
        expect(response.body).toMatchObject({ code: 'REQUEST_REJECTED' });
      },
    );
  });

  describe('methods and bodies (GET-only service, body parser off)', () => {
    it('answers HEAD like GET without a body', async () => {
      const found = await raw('HEAD', '/clients/CLI-99821');
      const missing = await raw('HEAD', '/clients/CLI-00000');

      expect(found.status).toBe(200);
      expect(found.body).toBe('');
      expect(found.headers['x-correlation-id']).toBeDefined();
      expect(missing.status).toBe(404);
    });

    it.each(['POST', 'PUT', 'PATCH', 'DELETE'])(
      'answers %s with 404 REQUEST_REJECTED, not a business code',
      async (method) => {
        const response = await raw(method, '/clients/CLI-99821');

        expect(response.status).toBe(404);
        expect(JSON.parse(response.body)).toMatchObject({
          code: 'REQUEST_REJECTED',
        });
      },
    );

    it('ignores a malformed body: it is never parsed', async () => {
      const response = await raw(
        'POST',
        '/clients/CLI-99821',
        Buffer.from('{"broken": '),
      );

      expect(response.status).toBe(404);
      expect(JSON.parse(response.body)).toMatchObject({
        code: 'REQUEST_REJECTED',
      });
    });

    it('survives an oversized body and keeps serving', async () => {
      const response = await raw(
        'POST',
        '/clients/CLI-99821',
        Buffer.alloc(5 * 1024 * 1024, 'a'),
      );

      expect(response.status).toBe(404);
      await request(app.getHttpServer()).get('/clients/CLI-99821').expect(200);
    });
  });

  describe('security headers (same as products-api)', () => {
    it.each([
      '/clients/CLI-99821',
      '/clients/CLI-00000',
      '/clients/CLI.1',
      '/nope',
      '/health',
    ])('are sent on %s', async (path) => {
      const response = await request(app.getHttpServer()).get(path);

      expect(response.headers['x-content-type-options']).toBe('nosniff');
      expect(response.headers['cache-control']).toBe('no-store');
      expect(response.headers['content-security-policy']).toBe(
        "default-src 'none';frame-ancestors 'none'",
      );
      expect(response.headers['referrer-policy']).toBe('no-referrer');
      expect(response.headers['x-powered-by']).toBeUndefined();
      expect(response.headers['strict-transport-security']).toBeUndefined();
    });
  });
});
