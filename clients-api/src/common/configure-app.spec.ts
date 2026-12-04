import { Controller, Get, Param } from '@nestjs/common';
import { NestExpressApplication } from '@nestjs/platform-express';
import { Test } from '@nestjs/testing';
import request from 'supertest';
import { GetClientParamsDto } from '../clients/dto/get-client-params.dto';
import { APP_OPTIONS } from './app-options';
import { configureApp } from './configure-app';

@Controller('probe')
class ProbeController {
  @Get(':clientId')
  get(@Param() params: GetClientParamsDto): string {
    return params.clientId;
  }
}

async function build(rateLimit?: number): Promise<NestExpressApplication> {
  const moduleRef = await Test.createTestingModule({
    controllers: [ProbeController],
  }).compile();
  const app =
    moduleRef.createNestApplication<NestExpressApplication>(APP_OPTIONS);
  configureApp(app, rateLimit);
  await app.init();
  return app;
}

describe('configureApp', () => {
  it('turns a validation failure into 400 INVALID_PARAMETER naming only the parameter', async () => {
    const app = await build();

    const response = await request(app.getHttpServer()).get('/probe/a.b');

    expect(response.status).toBe(400);
    expect(response.body).toMatchObject({
      code: 'INVALID_PARAMETER',
      detail: 'path.clientId is invalid',
    });
    await app.close();
  });

  it('limits the request rate only when a limit is given', async () => {
    const limited = await build(1);
    await request(limited.getHttpServer()).get('/probe/ok').expect(200);
    await request(limited.getHttpServer()).get('/probe/ok').expect(429);
    await limited.close();

    const open = await build();
    await request(open.getHttpServer()).get('/probe/ok').expect(200);
    await request(open.getHttpServer()).get('/probe/ok').expect(200);
    await open.close();
  });
});
