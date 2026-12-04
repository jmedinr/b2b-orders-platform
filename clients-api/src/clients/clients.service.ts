import { Inject, Injectable } from '@nestjs/common';
import { Client } from './client';
import { ClientNotFoundError } from './client.errors';
import { CLIENTS_REPOSITORY } from './clients.repository';
// Type-only: an interface has no runtime value for decorator metadata (isolatedModules).
import type { ClientsRepository } from './clients.repository';

/** Application layer: query rules and domain errors. Knows nothing about HTTP. */
@Injectable()
export class ClientsService {
  constructor(
    @Inject(CLIENTS_REPOSITORY) private readonly repository: ClientsRepository,
  ) {}

  /** @throws ClientNotFoundError when the id does not exist. */
  async getById(clientId: string): Promise<Client> {
    const client = await this.repository.findById(clientId);
    if (!client) {
      throw new ClientNotFoundError(clientId);
    }
    return client;
  }
}
