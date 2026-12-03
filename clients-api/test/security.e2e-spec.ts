import { NestExpressApplication } from '@nestjs/platform-express';
import request from 'supertest';
import { createTestApp } from './support/test-app';

const BURST = 3;

describe('Security (e2e)', () => {
  let app: NestExpressApplication;

  beforeAll(async () => {
    ({ app } = await createTestApp(undefined, { rateLimitPerSecond: BURST }));
  });

  afterAll(async () => {
    await app.close();
  });

  it('answers 429 RATE_LIMITED with Retry-After once the burst is spent, sparing /health', async () => {
    for (let i = 0; i < BURST; i++) {
      await request(app.getHttpServer()).get('/clients/CLI-99821').expect(200);
    }
    const limited = await request(app.getHttpServer()).get(
      '/clients/CLI-99821',
    );

    expect(limited.status).toBe(429);
    expect(limited.headers['retry-after']).toBe('1');
    expect(limited.body).toMatchObject({
      code: 'RATE_LIMITED',
      detail: 'Too many requests, retry later',
    });
    await request(app.getHttpServer()).get('/health').expect(200);
  });

  it('sends no server banner', async () => {
    const response = await request(app.getHttpServer()).get('/health');

    expect(response.headers['x-powered-by']).toBeUndefined();
    expect(response.headers['server']).toBeUndefined();
  });
});
