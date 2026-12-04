import { NestExpressApplication } from '@nestjs/platform-express';
import express from 'express';
import request from 'supertest';
import { applyHttpHardening } from './http-hardening';

describe('applyHttpHardening', () => {
  const app = express();
  applyHttpHardening(app as unknown as NestExpressApplication);
  app.get('/ok', (_req, res) => void res.json({}));

  it('sends the defensive headers, never caches and hides the framework', async () => {
    const { headers } = await request(app).get('/ok');

    expect(headers['x-powered-by']).toBeUndefined();
    expect(headers['cache-control']).toBe('no-store');
    expect(headers['x-content-type-options']).toBe('nosniff');
    expect(headers['content-security-policy']).toContain("default-src 'none'");
    expect(headers['strict-transport-security']).toBeUndefined();
  });
});
