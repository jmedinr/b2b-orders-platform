import { HttpStatus, applyDecorators } from '@nestjs/common';
import { ApiOperation, ApiResponse } from '@nestjs/swagger';
import { ProblemCode } from '../common/problem';
import {
  ApiCommonProblemResponses,
  ApiProblemResponse,
  ApiTraceabilityHeaders,
  CORRELATION_ID_RESPONSE_HEADERS,
} from '../common/problem-api-docs';
import { CLIENT_EXAMPLE } from './clients.constants';
import { ClientResponseDto } from './dto/client-response.dto';

/** OpenAPI of GET /clients/{clientId}: the agreed contract (contracts/openapi/clients-api.yaml). */
export function ApiGetClient(): MethodDecorator {
  return applyDecorators(
    ApiOperation({
      operationId: 'getClient',
      summary: 'Get a distributor by id',
    }),
    ApiTraceabilityHeaders(),
    ApiResponse({
      status: HttpStatus.OK,
      description: 'Client found.',
      headers: CORRELATION_ID_RESPONSE_HEADERS,
      type: ClientResponseDto,
      example: CLIENT_EXAMPLE,
    }),
    ApiProblemResponse(
      HttpStatus.NOT_FOUND,
      `Business not-found, \`code\` = ${ProblemCode.ClientNotFound}. A 404 without this code is NOT a business answer.`,
      {
        example: {
          type: 'urn:b2b-orders:problem:client-not-found',
          title: 'Client not found',
          status: 404,
          detail: 'Client CLI-00000 does not exist',
          instance: '/clients/CLI-00000',
          code: ProblemCode.ClientNotFound,
          correlationId: '01J8ZP6M5E4RH0K7Y2N9A3TQWX',
          timestamp: '2026-09-18T15:42:10Z',
        },
      },
    ),
    ApiCommonProblemResponses(),
  );
}
