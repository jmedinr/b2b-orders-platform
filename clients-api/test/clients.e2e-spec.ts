import { NestExpressApplication } from '@nestjs/platform-express';
import request from 'supertest';
import { CLIENTS_REPOSITORY } from '../src/clients/clients.repository';
import { CapturedLogs, createTestApp } from './support/test-app';

const KNOWN_CLIENT = {
  clientId: 'CLI-99821',
  name: 'Distribuidora Central',
  status: 'ACTIVE',
  segment: 'WHOLESALE',
  taxRegime: 'GENERAL',
  market: 'MX',
};
const PROBLEM_JSON = /application\/problem\+json/;
const MAX_CORRELATION_ID = 'a'.repeat(128);

describe('GET /clients/:clientId (e2e)', () => {
  let app: NestExpressApplication;
  let logs: CapturedLogs;

  beforeAll(async () => {
    ({ app, logs } = await createTestApp());
  });

  afterAll(async () => {
    await app.close();
  });

  const http = () => request(app.getHttpServer());

  describe('success', () => {
    it('returns the client with exactly the contract fields', async () => {
      const response = await http().get('/clients/CLI-99821').expect(200);

      expect(response.headers['content-type']).toMatch(/application\/json/);
      expect(response.body).toEqual(KNOWN_CLIENT);
    });

    it('is case-sensitive: a different case is another, unknown id', async () => {
      await http().get('/clients/cli-99821').expect(404);
    });
  });

  describe('validation (400 INVALID_PARAMETER)', () => {
    it.each([
      ['too long', `/clients/${'A'.repeat(65)}`],
      ['forbidden character', '/clients/CLI.99821'],
      ['encoded slash', '/clients/CLI%2F99821'],
      ['encoded markup', '/clients/%3Cscript%3E'],
      ['malformed percent encoding', '/clients/%E0%A4%A'],
    ])('rejects an id that is %s', async (_name, path) => {
      const response = await http().get(path).expect(400);

      expect(response.headers['content-type']).toMatch(PROBLEM_JSON);
      expect(response.body).toMatchObject({
        type: 'urn:b2b-orders:problem:invalid-parameter',
        status: 400,
        code: 'INVALID_PARAMETER',
      });
    });

    it('accepts an id of exactly 64 characters (it only does not exist)', async () => {
      await http()
        .get(`/clients/${'A'.repeat(64)}`)
        .expect(404);
    });

    it('never answers 422 and never echoes the rejected value', async () => {
      const response = await http().get('/clients/%3Cscript%3E').expect(400);

      expect(bodyOf(response).detail).toBe('path.clientId is invalid');
      expect(bodyOf(response).instance).toBe('/clients/%3Cscript%3E');
    });

    it('ignores unknown query parameters', async () => {
      await http().get('/clients/CLI-99821?foo=bar&market=ZZ').expect(200);
    });
  });

  describe('not found', () => {
    it('answers 404 with the business code for an unknown client', async () => {
      const response = await http().get('/clients/CLI-00000').expect(404);

      expect(response.headers['content-type']).toMatch(PROBLEM_JSON);
      expect(response.body).toMatchObject({
        type: 'urn:b2b-orders:problem:client-not-found',
        title: 'Client not found',
        status: 404,
        detail: 'Client CLI-00000 does not exist',
        instance: '/clients/CLI-00000',
        code: 'CLIENT_NOT_FOUND',
      });
      expect(new Date(String(bodyOf(response).timestamp)).toISOString()).toBe(
        bodyOf(response).timestamp,
      );
    });

    it('answers a wrong route with a 404 that is NOT a business answer', async () => {
      const response = await http().get('/clientz/CLI-99821').expect(404);

      expect(response.headers['content-type']).toMatch(PROBLEM_JSON);
      expect(bodyOf(response).code).toBe('REQUEST_REJECTED');
      expect(bodyOf(response).code).not.toBe('CLIENT_NOT_FOUND');
      expect(bodyOf(response).detail).not.toContain('clientz');
    });

    it('answers a missing id with a 404 that is not a business answer', async () => {
      const response = await http().get('/clients/').expect(404);

      expect(bodyOf(response).code).toBe('REQUEST_REJECTED');
    });

    it('answers an unsupported method with a problem, not a business code', async () => {
      const response = await http().post('/clients/CLI-99821').expect(404);

      expect(bodyOf(response).code).toBe('REQUEST_REJECTED');
    });
  });

  describe('correlation', () => {
    it('echoes a valid X-Correlation-Id on success and on errors', async () => {
      const ok = await http()
        .get('/clients/CLI-99821')
        .set('X-Correlation-Id', 'evt-123:abc.DEF_9')
        .expect(200);
      const notFound = await http()
        .get('/clients/CLI-00000')
        .set('X-Correlation-Id', 'evt-123:abc.DEF_9')
        .expect(404);

      expect(ok.headers['x-correlation-id']).toBe('evt-123:abc.DEF_9');
      expect(notFound.headers['x-correlation-id']).toBe('evt-123:abc.DEF_9');
      expect(bodyOf(notFound).correlationId).toBe('evt-123:abc.DEF_9');
    });

    it('generates one when absent, different per request', async () => {
      const first = await http().get('/clients/CLI-99821').expect(200);
      const second = await http().get('/clients/CLI-99821').expect(200);

      expect(first.headers['x-correlation-id']).toMatch(/^[A-Za-z0-9._:-]+$/);
      expect(first.headers['x-correlation-id']).not.toBe(
        second.headers['x-correlation-id'],
      );
    });

    it('replaces an unsafe value instead of echoing or rejecting it', async () => {
      const response = await http()
        .get('/clients/CLI-00000')
        .set('X-Correlation-Id', 'bad value;<x>')
        .expect(404);

      expect(response.headers['x-correlation-id']).not.toBe('bad value;<x>');
      expect(bodyOf(response).correlationId).toBe(
        response.headers['x-correlation-id'],
      );
    });

    it('accepts 128 characters and replaces 129, never answering 400', async () => {
      const accepted = await http()
        .get('/clients/CLI-99821')
        .set('X-Correlation-Id', MAX_CORRELATION_ID)
        .expect(200);
      const replaced = await http()
        .get('/clients/CLI-99821')
        .set('X-Correlation-Id', `${MAX_CORRELATION_ID}a`)
        .expect(200);

      expect(accepted.headers['x-correlation-id']).toBe(MAX_CORRELATION_ID);
      expect(replaced.headers['x-correlation-id']).not.toContain(
        MAX_CORRELATION_ID,
      );
    });

    it('never fails because of a long or odd X-Order-Id', async () => {
      await http()
        .get('/clients/CLI-99821')
        .set('X-Order-Id', 'x'.repeat(5000))
        .expect(200);
      await http()
        .get('/clients/CLI-99821')
        .set('X-Order-Id', 'ord 1;<>')
        .expect(200);
    });
  });

  describe('access log', () => {
    it('logs method, path, status and ids, but no query values and no client names', async () => {
      logs.info.length = 0;

      await http()
        .get('/clients/CLI-99821?secret=hunter2')
        .set('X-Correlation-Id', 'trace-1')
        .set('X-Order-Id', 'ORD-7')
        .expect(200);
      await waitForLog(logs, 'trace-1');

      const line = logs.info.find(isAccessLogOf('trace-1'));
      expect(line).toMatchObject({
        event: 'http_request',
        method: 'GET',
        path: '/clients/CLI-99821',
        status: 200,
        correlationId: 'trace-1',
        orderId: 'ORD-7',
      });
      const everything = JSON.stringify(logs);
      expect(everything).not.toContain('hunter2');
      expect(everything).not.toContain('Distribuidora Central');
    });

    it('drops an invalid X-Order-Id from the log', async () => {
      logs.info.length = 0;

      await http()
        .get('/clients/CLI-99821')
        .set('X-Correlation-Id', 'trace-2')
        .set('X-Order-Id', 'ord 1;<>')
        .expect(200);
      await waitForLog(logs, 'trace-2');

      expect(logs.info.find(isAccessLogOf('trace-2'))).not.toHaveProperty(
        'orderId',
      );
    });
  });

  describe('security headers', () => {
    it.each(['/clients/CLI-99821', '/clients/CLI-00000', '/nope'])(
      'sends them and hides the framework on %s',
      async (path) => {
        const response = await http().get(path);

        expect(response.headers['x-powered-by']).toBeUndefined();
        expect(response.headers['x-content-type-options']).toBe('nosniff');
        expect(response.headers['content-security-policy']).toBeDefined();
      },
    );
  });
});

describe('unexpected failures (e2e)', () => {
  let app: NestExpressApplication;
  let logs: CapturedLogs;

  beforeAll(async () => {
    ({ app, logs } = await createTestApp((builder) =>
      builder.overrideProvider(CLIENTS_REPOSITORY).useValue({
        findById: () =>
          Promise.reject(new Error('db password=s3cr3t at 10.0.0.5')),
      }),
    ));
  });

  afterAll(async () => {
    await app.close();
  });

  it('answers 500 with a generic detail and logs the cause only', async () => {
    const response = await request(app.getHttpServer())
      .get('/clients/CLI-99821')
      .set('X-Correlation-Id', 'trace-500')
      .expect(500);

    expect(response.headers['content-type']).toMatch(PROBLEM_JSON);
    expect(response.body).toMatchObject({
      type: 'urn:b2b-orders:problem:internal-error',
      status: 500,
      code: 'INTERNAL_ERROR',
      detail: 'An unexpected error occurred',
      correlationId: 'trace-500',
    });
    const body = JSON.stringify(response.body);
    expect(body).not.toContain('s3cr3t');
    expect(body).not.toContain('10.0.0.5');
    expect(body).not.toContain('at ');
    expect(logs.error[0]).toMatchObject({
      event: 'request_failed',
      correlationId: 'trace-500',
    });
  });
});

function bodyOf(response: request.Response): Record<string, string> {
  return response.body as Record<string, string>;
}

function isAccessLogOf(correlationId: string) {
  return (entry: unknown): boolean =>
    typeof entry === 'object' &&
    entry !== null &&
    (entry as Record<string, unknown>)['event'] === 'http_request' &&
    (entry as Record<string, unknown>)['correlationId'] === correlationId;
}

/** The access log is written when the response closes, which can be just after the client got it. */
async function waitForLog(logs: CapturedLogs, correlationId: string) {
  const deadline = Date.now() + 1_000;
  while (!logs.info.some(isAccessLogOf(correlationId))) {
    if (Date.now() > deadline) {
      throw new Error(`no access log for ${correlationId}`);
    }
    await new Promise((resolve) => setTimeout(resolve, 5));
  }
}
