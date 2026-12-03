import { ApiProperty, ApiSchema } from '@nestjs/swagger';
import { CLIENT_STATUSES, MARKETS, SEGMENTS, TAX_REGIMES } from '../client';
import type {
  Client,
  ClientStatus,
  Market,
  Segment,
  TaxRegime,
} from '../client';

/** Explicit allowlist of what leaves the service: a new internal field of Client is never exposed by accident. */
@ApiSchema({ name: 'Client' })
export class ClientResponseDto {
  @ApiProperty({ example: 'CLI-99821' })
  clientId!: string;

  @ApiProperty({ example: 'Distribuidora Central' })
  name!: string;

  @ApiProperty({ enum: [...CLIENT_STATUSES], example: 'ACTIVE' })
  status!: ClientStatus;

  @ApiProperty({ enum: [...SEGMENTS], example: 'WHOLESALE' })
  segment!: Segment;

  @ApiProperty({
    enum: [...TAX_REGIMES],
    example: 'GENERAL',
    description:
      'A new value is a breaking change for consumers that compute taxes.',
  })
  taxRegime!: TaxRegime;

  @ApiProperty({ enum: [...MARKETS], example: 'MX' })
  market!: Market;

  static from(client: Client): ClientResponseDto {
    return {
      clientId: client.clientId,
      name: client.name,
      status: client.status,
      segment: client.segment,
      taxRegime: client.taxRegime,
      market: client.market,
    };
  }
}
