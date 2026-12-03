import { applyDecorators } from '@nestjs/common';
import { ApiOperation, ApiResponse } from '@nestjs/swagger';
import { HTTP_NOT_FOUND, HTTP_OK } from '../common/http';
import { ProblemCode } from '../common/problem';
import {
  ApiCommonProblemResponses,
  ApiProblemResponse,
  ApiTraceabilityHeaders,
  CORRELATION_ID_RESPONSE_HEADERS,
} from '../common/problem-api-docs';
import { ClientResponseDto } from './dto/client-response.dto';

// A literal on purpose: the example is documentation, and deriving it from the seed would make the controller
// depend (transitively) on the data it must not know about (RNF-08).
const CLIENT_EXAMPLE = {
  clientId: 'CLI-99821',
  name: 'Distribuidora Central',
  status: 'ACTIVE',
  segment: 'WHOLESALE',
  taxRegime: 'GENERAL',
  market: 'MX',
};

/** OpenAPI of GET /clients/{clientId}: the agreed contract (contracts/openapi/clients-api.yaml). */
export function ApiGetClient(): MethodDecorator {
  return applyDecorators(
    ApiOperation({
      operationId: 'getClient',
      summary: 'Get a distributor by id',
    }),
    ApiTraceabilityHeaders(),
    ApiResponse({
      status: HTTP_OK,
      description: 'Client found.',
      headers: CORRELATION_ID_RESPONSE_HEADERS,
      type: ClientResponseDto,
      example: CLIENT_EXAMPLE,
    }),
    ApiProblemResponse(
      HTTP_NOT_FOUND,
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
