/** The client does not exist (business not-found, code CLIENT_NOT_FOUND). */
export class ClientNotFoundError extends Error {
  constructor(readonly clientId: string) {
    super(`Client ${clientId} does not exist`);
    this.name = 'ClientNotFoundError';
  }
}
