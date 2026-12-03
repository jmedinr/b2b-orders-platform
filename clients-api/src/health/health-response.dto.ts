import { ApiProperty, ApiSchema } from '@nestjs/swagger';

export const HEALTH_STATUS_UP = 'UP';

@ApiSchema({ name: 'Health' })
export class HealthResponseDto {
  @ApiProperty({ enum: [HEALTH_STATUS_UP] })
  status!: typeof HEALTH_STATUS_UP;
}
