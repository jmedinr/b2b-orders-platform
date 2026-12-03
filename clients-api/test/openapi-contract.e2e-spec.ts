import { NestExpressApplication } from '@nestjs/platform-express';
import request from 'supertest';
import { CLIENTS_REPOSITORY } from '../src/clients/clients.repository';
import { buildOpenApiDocument } from '../src/openapi/openapi-spec';
import { Json, schemaErrors, sharedProblemSchema } from './support/contracts';
import { createTestApp } from './support/test-app';

const CLIENT_PATH = '/clients/{clientId}';
const JSON_TYPE = 'application/json';
const PROBLEM_TYPE = 'application/problem+json';

/** Real responses must satisfy the specification generated from the code (ADR-003). */
describe('responses follow the generated OpenAPI (e2e)', () => {
  let app: NestExpressApplication;
  let spec: ReturnType<typeof buildOpenApiDocument>;

  beforeAll(async () => {
    ({ app } = await createTestApp());
    spec = buildOpenApiDocument(app);
  });

  afterAll(async () => {
    await app.close();
  });

  /** Schema (with the components it references) and documented headers of one response of the spec. */
  function documented(path: string, status: number, contentType: string) {
    const operation = spec.paths[path]?.get as unknown as Json;
    const response = (operation['responses'] as Json)[String(status)] as Json;
    const media = (response['content'] as Json)[contentType] as Json;
    return {
      schema: { ...(media['schema'] as Json), components: spec.components },
      headers: Object.keys(response['headers'] ?? {}),
    };
  }

  it.each([
    ['/clients/CLI-99821', 200, JSON_TYPE, CLIENT_PATH],
    ['/clients/CLI-00000', 404, PROBLEM_TYPE, CLIENT_PATH],
    ['/clients/CLI.1', 400, PROBLEM_TYPE, CLIENT_PATH],
    ['/health', 200, JSON_TYPE, '/health'],
  ])('%s answers %i as documented', async (target, status, type, path) => {
    const response = await request(app.getHttpServer()).get(target);
    const { schema, headers } = documented(path, status, type);

    expect(response.status).toBe(status);
    expect(response.headers['content-type']).toContain(type);
    expect(schemaErrors(schema, response.body)).toEqual([]);
    for (const header of headers) {
      expect(response.headers[header.toLowerCase()]).toBeDefined();
    }
  });

  it('documents the status codes consumers classify', () => {
    const operation = spec.paths[CLIENT_PATH]?.get as unknown as Json;

    expect(Object.keys(operation['responses'] as Json).sort()).toEqual([
      '200',
      '400',
      '404',
      '429',
      '500',
      '503',
    ]);
    expect(spec.security).toEqual([]);
  });
});

describe('errors follow the shared problem standard (e2e)', () => {
  let app: NestExpressApplication;
  let failing: NestExpressApplication;

  beforeAll(async () => {
    ({ app } = await createTestApp());
    ({ app: failing } = await createTestApp((builder) =>
      builder
        .overrideProvider(CLIENTS_REPOSITORY)
        .useValue({ findById: () => Promise.reject(new Error('boom')) }),
    ));
  });

  afterAll(async () => {
    await app.close();
    await failing.close();
  });

  it.each([
    ['400 validation', '/clients/CLI.1'],
    ['404 business', '/clients/CLI-00000'],
    ['404 unknown route', '/nope'],
  ])('%s', async (_name, target) => {
    const response = await request(app.getHttpServer()).get(target);

    expect(response.headers['content-type']).toContain(PROBLEM_TYPE);
    expect(schemaErrors(sharedProblemSchema(), response.body)).toEqual([]);
  });

  it('500 unexpected failure', async () => {
    const response = await request(failing.getHttpServer()).get(
      '/clients/CLI-99821',
    );

    expect(response.status).toBe(500);
    expect(schemaErrors(sharedProblemSchema(), response.body)).toEqual([]);
  });
});
