import {
  ClientNotFoundError,
  CLIENT_STATUSES,
  MARKETS,
  SEGMENTS,
  TAX_REGIMES,
} from './client';
import { ClientsRepository } from './clients.repository';
import { ClientsService } from './clients.service';
import {
  InMemoryClientsRepository,
  SEED_CLIENTS,
} from './in-memory-clients.repository';

const MIN_SEED_CLIENTS = 6;

describe('ClientsService', () => {
  const service = new ClientsService(new InMemoryClientsRepository());

  it('returns the seeded client', async () => {
    await expect(service.getById('CLI-99821')).resolves.toEqual({
      clientId: 'CLI-99821',
      name: 'Distribuidora Central',
      status: 'ACTIVE',
      segment: 'WHOLESALE',
      taxRegime: 'GENERAL',
      market: 'MX',
    });
  });

  it('throws ClientNotFoundError for an unknown id', async () => {
    await expect(service.getById('CLI-00000')).rejects.toBeInstanceOf(
      ClientNotFoundError,
    );
  });

  it('treats ids as case-sensitive', async () => {
    await expect(service.getById('cli-99821')).rejects.toBeInstanceOf(
      ClientNotFoundError,
    );
  });

  it('propagates repository failures', async () => {
    const failing: ClientsRepository = {
      findById: () => Promise.reject(new Error('storage down')),
    };
    await expect(
      new ClientsService(failing).getById('CLI-99821'),
    ).rejects.toThrow('storage down');
  });
});

describe('InMemoryClientsRepository', () => {
  it('cannot be mutated through a returned client', async () => {
    const repository = new InMemoryClientsRepository();
    const client = await repository.findById('CLI-99821');
    (client as { name: string }).name = 'changed';

    await expect(repository.findById('CLI-99821')).resolves.toMatchObject({
      name: 'Distribuidora Central',
    });
  });

  it('cannot be mutated through its seed input', async () => {
    const seed = [{ ...SEED_CLIENTS[0]! }];
    const repository = new InMemoryClientsRepository(seed);
    (seed[0] as { name: string }).name = 'changed';

    await expect(repository.findById('CLI-99821')).resolves.toMatchObject({
      name: 'Distribuidora Central',
    });
  });
});

// The seed is shared with the event examples and the golden test of order-processor (S16).
describe('seed', () => {
  it('meets the agreed data', () => {
    expect(SEED_CLIENTS.length).toBeGreaterThanOrEqual(MIN_SEED_CLIENTS);
    expect(new Set(SEED_CLIENTS.map((c) => c.clientId)).size).toBe(
      SEED_CLIENTS.length,
    );
    expect(new Set(SEED_CLIENTS.map((c) => c.market))).toEqual(
      new Set(MARKETS),
    );
    expect(new Set(SEED_CLIENTS.map((c) => c.segment))).toEqual(
      new Set(SEGMENTS),
    );
    expect(new Set(SEED_CLIENTS.map((c) => c.taxRegime))).toEqual(
      new Set(TAX_REGIMES),
    );
    expect(new Set(SEED_CLIENTS.map((c) => c.status))).toEqual(
      new Set(CLIENT_STATUSES),
    );
  });

  it('has CLI-99821 as an active wholesale client with the general regime in MX (S16)', () => {
    expect(SEED_CLIENTS.find((c) => c.clientId === 'CLI-99821')).toMatchObject({
      status: 'ACTIVE',
      segment: 'WHOLESALE',
      taxRegime: 'GENERAL',
      market: 'MX',
    });
  });
});
