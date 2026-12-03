import { Controller, Get } from '@nestjs/common';
import { ApiOperation, ApiResponse } from '@nestjs/swagger';
import { HTTP_OK } from '../common/http';
import { HEALTH_STATUS_UP, HealthResponseDto } from './health-response.dto';

/** Liveness endpoint shared by every service of the platform (contract: GET /health). */
@Controller('health')
export class HealthController {
  @Get()
  @ApiOperation({ operationId: 'health', summary: 'Liveness check' })
  @ApiResponse({
    status: HTTP_OK,
    description: 'Service is up.',
    type: HealthResponseDto,
  })
  check(): HealthResponseDto {
    return { status: HEALTH_STATUS_UP };
  }
}
