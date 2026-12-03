import { NestExpressApplication } from '@nestjs/platform-express';
import request from 'supertest';
import { buildOpenApiDocument } from '../src/openapi/openapi-spec';
import { Json, schemaErrors, sharedProblemSchema } from './support/contracts';
import { CapturedLogs, createTestApp } from './support/test-app';

const PROBLEM_TYPE = 'application/problem+json';

describe('fault injection disabled (default)', () => {
  let app: NestExpressApplication;

  beforeAll(async () => {
    ({ app } = await createTestApp());
  });

  afterAll(async () => {
    await app.close();
  });

  it.each(['CLI-FAIL-429', 'CLI-FAIL-400'])(
    'treats %s as any other unknown client',
    async (clientId) => {
      const response = await request(app.getHttpServer()).get(
        `/clients/${clientId}`,
      );

      expect(response.status).toBe(404);
      expect(response.body).toMatchObject({ code: 'CLIENT_NOT_FOUND' });
      expect(response.headers['retry-after']).toBeUndefined();
    },
  );
});

describe('fault injection enabled', () => {
  let app: NestExpressApplication;
  let logs: CapturedLogs;

  beforeAll(async () => {
    ({ app, logs } = await createTestApp(undefined, {
      faultInjectionEnabled: true,
    }));
  });

  afterAll(async () => {
    await app.close();
  });

  const http = () => request(app.getHttpServer());

  it('CLI-FAIL-429 answers a transient 429 RATE_LIMITED with Retry-After: 1', async () => {
    const response = await http()
      .get('/clients/CLI-FAIL-429')
      .set('X-Correlation-Id', 'trace-fault-429');

    expect(response.status).toBe(429);
    expect(response.headers['content-type']).toContain(PROBLEM_TYPE);
    expect(response.headers['retry-after']).toBe('1');
    expect(response.headers['x-correlation-id']).toBe('trace-fault-429');
    expect(response.body).toMatchObject({
      type: 'urn:b2b-orders:problem:rate-limited',
      status: 429,
      code: 'RATE_LIMITED',
      correlationId: 'trace-fault-429',
    });
  });

  it('CLI-FAIL-400 answers a definitive 400 INVALID_PARAMETER', async () => {
    const response = await http().get('/clients/CLI-FAIL-400');

    expect(response.status).toBe(400);
    expect(response.headers['content-type']).toContain(PROBLEM_TYPE);
    expect(response.headers['retry-after']).toBeUndefined();
    expect(response.body).toMatchObject({
      type: 'urn:b2b-orders:problem:invalid-parameter',
      code: 'INVALID_PARAMETER',
    });
  });

  it('both faults follow the shared problem standard and the documented 429', async () => {
    const spec = buildOpenApiDocument(app);
    const operation = spec.paths['/clients/{clientId}']?.get as unknown as Json;
    const documented429 = (operation['responses'] as Json)['429'] as Json;
    const response = await http().get('/clients/CLI-FAIL-429');

    expect(Object.keys(documented429['headers'] as Json)).toContain(
      'Retry-After',
    );
    expect(schemaErrors(sharedProblemSchema(), response.body)).toEqual([]);
    const other = await http().get('/clients/CLI-FAIL-400');
    expect(schemaErrors(sharedProblemSchema(), other.body)).toEqual([]);
  });

  it('logs a WARN for every injected fault', async () => {
    logs.warn.length = 0;

    await http().get('/clients/CLI-FAIL-429').set('X-Correlation-Id', 'w-1');

    expect(logs.warn).toContainEqual(
      expect.objectContaining({
        event: 'fault_injected',
        clientId: 'CLI-FAIL-429',
        correlationId: 'w-1',
      }),
    );
  });

  it('leaves real clients and unknown ids unaffected', async () => {
    const real = await http().get('/clients/CLI-99821');
    const unknown = await http().get('/clients/CLI-FAIL-500');
    const lowerCase = await http().get('/clients/cli-fail-429');

    expect(real.status).toBe(200);
    expect(real.body).toMatchObject({ clientId: 'CLI-99821' });
    expect(unknown.status).toBe(404);
    expect(lowerCase.status).toBe(404);
  });

  it('does not touch /health', async () => {
    await http().get('/health').expect(200);
  });
});
