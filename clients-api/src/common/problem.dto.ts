import { ApiProperty, ApiSchema } from '@nestjs/swagger';
import { ProblemCode } from './problem';

/**
 * Error body of the shared standard (contracts/openapi/common/problem.yaml). Only describes the schema for the
 * generated OpenAPI; the runtime body is built by problem-response.ts.
 */
@ApiSchema({ name: 'Problem' })
export class ProblemDto {
  @ApiProperty({
    description: 'URN identifying the problem type.',
    example: 'urn:b2b-orders:problem:client-not-found',
  })
  type!: string;

  @ApiProperty({
    description: 'Short, human-readable summary. Stable per `type`.',
  })
  title!: string;

  @ApiProperty({
    type: 'integer',
    description: 'HTTP status code, repeated for convenience.',
  })
  status!: number;

  @ApiProperty({
    required: false,
    description:
      'Human-readable explanation for this occurrence. Never contains secrets or PII.',
  })
  detail?: string;

  @ApiProperty({
    required: false,
    description: 'Request path that produced the problem.',
  })
  instance?: string;

  @ApiProperty({
    description:
      'Stable machine-readable error code. Consumers branch on `code`, never on `title` or `detail`. ' +
      `Codes of this API: ${Object.values(ProblemCode).join(', ')}.`,
    example: ProblemCode.ClientNotFound,
  })
  code!: string;

  @ApiProperty({
    description:
      'Value of the incoming X-Correlation-Id header, or a generated one.',
  })
  correlationId!: string;

  @ApiProperty({ format: 'date-time' })
  timestamp!: string;
}
