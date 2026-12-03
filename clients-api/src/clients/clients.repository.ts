import { Client } from './client';

/** Injection token: swapping the in-memory seed for a database only changes the module's provider. */
export const CLIENTS_REPOSITORY = Symbol('CLIENTS_REPOSITORY');

export interface ClientsRepository {
  /** Exact, case-sensitive lookup (CLI-99821 and cli-99821 are different ids). Undefined when absent. */
  findById(clientId: string): Promise<Client | undefined>;
}
