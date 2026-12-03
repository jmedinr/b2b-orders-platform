import { Client } from './client';

/**
 * Seed distributors (assumption S15): every market, segment, tax regime and a blocked client. CLI-99821 is
 * WHOLESALE / GENERAL in MX on purpose (assumption S16): with it, the sample order of the challenge produces
 * exactly its sample totals. The same ids are used by the event examples and the end-to-end tests.
 */
export const SEED_CLIENTS: readonly Client[] = [
  {
    clientId: 'CLI-99821',
    name: 'Distribuidora Central',
    status: 'ACTIVE',
    segment: 'WHOLESALE',
    taxRegime: 'GENERAL',
    market: 'MX',
  },
  {
    clientId: 'CLI-10001',
    name: 'Abarrotes del Norte',
    status: 'ACTIVE',
    segment: 'RETAIL',
    taxRegime: 'SIMPLIFIED',
    market: 'MX',
  },
  {
    clientId: 'CLI-10002',
    name: 'Comercializadora Andina',
    status: 'ACTIVE',
    segment: 'WHOLESALE',
    taxRegime: 'GENERAL',
    market: 'CO',
  },
  {
    clientId: 'CLI-10003',
    name: 'Tienda La Esquina',
    status: 'BLOCKED',
    segment: 'RETAIL',
    taxRegime: 'SIMPLIFIED',
    market: 'CO',
  },
  {
    clientId: 'CLI-10004',
    name: 'Mayorista del Pacífico',
    status: 'ACTIVE',
    segment: 'WHOLESALE',
    taxRegime: 'GENERAL',
    market: 'PE',
  },
  {
    clientId: 'CLI-10005',
    name: 'Cooperativa Escolar Lima',
    status: 'ACTIVE',
    segment: 'RETAIL',
    taxRegime: 'EXEMPT',
    market: 'PE',
  },
  {
    clientId: 'CLI-10006',
    name: 'Fundación Alimentaria',
    status: 'ACTIVE',
    segment: 'WHOLESALE',
    taxRegime: 'EXEMPT',
    market: 'MX',
  },
];
