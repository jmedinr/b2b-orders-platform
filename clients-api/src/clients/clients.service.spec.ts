import { ClientNotFoundError } from './client.errors';
import { SEED_CLIENTS } from './clients.seed';
import { ClientsRepository } from './clients.repository';
import { ClientsService } from './clients.service';
import { InMemoryClientsRepository } from './in-memory-clients.repository';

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
