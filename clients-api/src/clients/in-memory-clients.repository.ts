import { Client } from './client';
import { ClientsRepository } from './clients.repository';
import { SEED_CLIENTS } from './clients.seed';

/** Read-only after construction; returns frozen copies so callers cannot alter the seed. */
export class InMemoryClientsRepository implements ClientsRepository {
  private readonly clients: ReadonlyMap<string, Client>;

  constructor(seed: readonly Client[] = SEED_CLIENTS) {
    this.clients = new Map(
      seed.map((client) => [client.clientId, Object.freeze({ ...client })]),
    );
  }

  findById(clientId: string): Promise<Client | undefined> {
    const client = this.clients.get(clientId);
    return Promise.resolve(client ? { ...client } : undefined);
  }
}
