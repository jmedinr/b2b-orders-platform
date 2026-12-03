/**
 * Distributor as exposed to other services (contracts/openapi/clients-api.yaml, schema Client).
 * Tax identifiers, addresses, contacts and credit data are internal and never part of it.
 */
export const MARKETS = ['MX', 'CO', 'PE'] as const;
export type Market = (typeof MARKETS)[number];

export const CLIENT_STATUSES = ['ACTIVE', 'BLOCKED'] as const;
export type ClientStatus = (typeof CLIENT_STATUSES)[number];

export const SEGMENTS = ['WHOLESALE', 'RETAIL'] as const;
export type Segment = (typeof SEGMENTS)[number];

/** A new value is a breaking change for consumers that compute taxes (see the contract). */
export const TAX_REGIMES = ['GENERAL', 'SIMPLIFIED', 'EXEMPT'] as const;
export type TaxRegime = (typeof TAX_REGIMES)[number];

export interface Client {
  readonly clientId: string;
  readonly name: string;
  readonly status: ClientStatus;
  readonly segment: Segment;
  readonly taxRegime: TaxRegime;
  readonly market: Market;
}

/** The client does not exist (business not-found, code CLIENT_NOT_FOUND). */
export class ClientNotFoundError extends Error {
  constructor(readonly clientId: string) {
    super(`Client ${clientId} does not exist`);
    this.name = 'ClientNotFoundError';
  }
}
