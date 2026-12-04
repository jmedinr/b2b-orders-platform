import {
  firstCallArg,
  hostFor,
  mockRequest,
  mockResponse,
} from '../../test/support/http-mocks';
import { ClientNotFoundError } from './client.errors';
import { ClientNotFoundFilter } from './client-not-found.filter';

describe('ClientNotFoundFilter', () => {
  it('answers 404 CLIENT_NOT_FOUND naming the client', () => {
    const { res, status, json } = mockResponse();

    new ClientNotFoundFilter().catch(
      new ClientNotFoundError('CLI-0'),
      hostFor(mockRequest({ originalUrl: '/clients/CLI-0' }), res),
    );

    expect(status).toHaveBeenCalledWith(404);
    expect(firstCallArg(json)).toMatchObject({
      code: 'CLIENT_NOT_FOUND',
      detail: 'Client CLI-0 does not exist',
      instance: '/clients/CLI-0',
    });
  });
});
