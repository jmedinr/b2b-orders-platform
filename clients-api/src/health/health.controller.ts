import { Controller, Get } from '@nestjs/common';

export const HEALTH_STATUS_UP = 'UP';

export interface HealthResponse {
  readonly status: typeof HEALTH_STATUS_UP;
}

/** Liveness endpoint shared by every service of the platform (contract: GET /health). */
@Controller('health')
export class HealthController {
  @Get()
  check(): HealthResponse {
    return { status: HEALTH_STATUS_UP };
  }
}
