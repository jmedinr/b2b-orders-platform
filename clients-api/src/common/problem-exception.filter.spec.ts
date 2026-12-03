import { BadRequestException, Logger } from '@nestjs/common';
import {
  firstCallArg,
  hostFor,
  mockRequest,
  mockResponse,
} from '../../test/support/http-mocks';
import { ProblemExceptionFilter } from './problem-exception.filter';

describe('ProblemExceptionFilter', () => {
  const filter = new ProblemExceptionFilter();
  let logged: jest.SpyInstance;

  beforeEach(() => {
    logged = jest.spyOn(Logger.prototype, 'error').mockImplementation();
  });
  afterEach(() => jest.restoreAllMocks());

  it('answers an unexpected error with a generic 500 and logs the cause once', () => {
    const { res, status, json } = mockResponse();

    filter.catch(new Error('db password=secret'), hostFor(mockRequest(), res));

    expect(status).toHaveBeenCalledWith(500);
    expect(JSON.stringify(json.mock.calls)).not.toContain('secret');
    expect(logged).toHaveBeenCalledTimes(1);
    expect(firstCallArg(logged)).toMatchObject({
      correlationId: 'corr-1',
      errorName: 'Error',
    });
  });

  it('does not log client errors', () => {
    const { res, status } = mockResponse();

    filter.catch(new BadRequestException(), hostFor(mockRequest(), res));

    expect(status).toHaveBeenCalledWith(400);
    expect(logged).not.toHaveBeenCalled();
  });

  it('logs the type of a non-Error throwable', () => {
    const { res } = mockResponse();

    filter.catch('boom', hostFor(mockRequest(), res));

    expect(firstCallArg(logged)).toMatchObject({ errorName: 'string' });
  });

  it('only ends the response when it was already started', () => {
    const { res, end, status } = mockResponse({ headersSent: true });

    filter.catch(new Error('late'), hostFor(mockRequest(), res));

    expect(end).toHaveBeenCalled();
    expect(status).not.toHaveBeenCalled();
  });
});
