import { ClientNotFoundError } from './client';
import { ClientsController } from './clients.controller';
import { ClientsService } from './clients.service';
import { SEED_CLIENTS } from './in-memory-clients.repository';

describe('ClientsController', () => {
  const known = SEED_CLIENTS[0]!;

  it('delegates to the service and returns only the contract fields', async () => {
    const withInternalField = { ...known, taxId: 'SECRET-1' };
    const service = {
      getById: jest.fn().mockResolvedValue(withInternalField),
    } as unknown as ClientsService;

    const result = await new ClientsController(service).getClient({
      clientId: known.clientId,
    });

    expect(result).toEqual(known);
    expect(result).not.toHaveProperty('taxId');
  });

  it('lets the domain error through for the filter to translate', async () => {
    const service = {
      getById: jest.fn().mockRejectedValue(new ClientNotFoundError('CLI-0')),
    } as unknown as ClientsService;

    await expect(
      new ClientsController(service).getClient({ clientId: 'CLI-0' }),
    ).rejects.toBeInstanceOf(ClientNotFoundError);
  });
});
