import { Client, ClientStatus, Market, Segment, TaxRegime } from '../client';

/** Explicit allowlist of what leaves the service: a new internal field of Client is never exposed by accident. */
export class ClientResponseDto {
  clientId!: string;
  name!: string;
  status!: ClientStatus;
  segment!: Segment;
  taxRegime!: TaxRegime;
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
