import {
  BadRequestException,
  NotFoundException,
  ServiceUnavailableException,
} from '@nestjs/common';
import { toProblemDraft } from './problem-mapper';
import { InvalidParameterError, RateLimitedError } from './problem';

describe('toProblemDraft', () => {
  it('maps InvalidParameterError to INVALID_PARAMETER keeping its detail', () => {
    expect(
      toProblemDraft(new InvalidParameterError('clientId is bad')),
    ).toEqual({ code: 'INVALID_PARAMETER', detail: 'clientId is bad' });
  });

  it('maps RateLimitedError to RATE_LIMITED with Retry-After', () => {
    expect(toProblemDraft(new RateLimitedError(1))).toMatchObject({
      code: 'RATE_LIMITED',
      headers: { 'Retry-After': '1' },
    });
  });

  it('maps an HTTP 400 raised elsewhere to INVALID_PARAMETER without its message', () => {
    const draft = toProblemDraft(new BadRequestException('secret input'));

    expect(draft.code).toBe('INVALID_PARAMETER');
    expect(draft.detail).not.toContain('secret');
  });

  it('maps an Express-style error with a status property', () => {
    expect(
      toProblemDraft({ status: 400, message: 'Failed to decode' }),
    ).toMatchObject({ code: 'INVALID_PARAMETER' });
  });

  it('maps a 404 to REQUEST_REJECTED keeping the status, never a business code', () => {
    const draft = toProblemDraft(new NotFoundException('Cannot GET /x'));

    expect(draft).toMatchObject({
      code: 'REQUEST_REJECTED',
      status: 404,
      title: 'Not Found',
    });
    expect(draft.detail).not.toContain('/x');
  });

  it('maps 503 to SERVICE_UNAVAILABLE with a generic detail', () => {
    expect(toProblemDraft(new ServiceUnavailableException('db down'))).toEqual({
      code: 'SERVICE_UNAVAILABLE',
      detail: 'The service is temporarily unavailable',
    });
  });

  it.each([
    ['an Error', new Error('boom')],
    ['a string', 'boom'],
    ['undefined', undefined],
    ['an object with a non-HTTP status', { status: 12 }],
  ])('maps %s to INTERNAL_ERROR with a generic detail', (_name, failure) => {
    expect(toProblemDraft(failure)).toEqual({
      code: 'INTERNAL_ERROR',
      detail: 'An unexpected error occurred',
    });
  });
});
