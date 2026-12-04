import {
  BadGatewayException,
  BadRequestException,
  NotFoundException,
  HttpException,
  HttpStatus,
  ServiceUnavailableException,
} from '@nestjs/common';
import { toProblemDraft } from './problem-mapper';
import { InvalidParameterError, RateLimitedError } from './errors';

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

  it('maps the URIError Express raises for a bad percent-encoding to INVALID_PARAMETER', () => {
    const error = Object.assign(new URIError("Failed to decode param '%E0'"), {
      status: 400,
      statusCode: 400,
    });

    const draft = toProblemDraft(error);

    expect(draft.code).toBe('INVALID_PARAMETER');
    expect(draft.detail).not.toContain('%E0');
  });

  it('keeps the status of an exposed http-error (what body parsers raise)', () => {
    expect(
      toProblemDraft({ status: 413, expose: true, message: 'too large' }),
    ).toMatchObject({ code: 'REQUEST_REJECTED', status: 413 });
    expect(
      toProblemDraft({ status: 400, expose: true, message: 'bad' }),
    ).toMatchObject({ code: 'INVALID_PARAMETER' });
  });

  it.each([
    ['a status without expose', { status: 400 }],
    ['expose false', { status: 404, expose: false }],
    ['a statusCode only', { statusCode: 404, expose: true }],
    ['an out-of-range exposed status', { status: 200, expose: true }],
  ])('treats %s as an unexpected failure (500)', (_name, failure) => {
    expect(toProblemDraft(failure).code).toBe('INTERNAL_ERROR');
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

  it('maps an HTTP 429 to RATE_LIMITED without its message', () => {
    expect(
      toProblemDraft(
        new HttpException('slow down', HttpStatus.TOO_MANY_REQUESTS),
      ),
    ).toEqual({
      code: 'RATE_LIMITED',
      detail: 'Too many requests, retry later',
    });
  });

  it('maps any other 5xx to INTERNAL_ERROR without its message', () => {
    expect(toProblemDraft(new BadGatewayException('upstream x'))).toEqual({
      code: 'INTERNAL_ERROR',
      detail: 'An unexpected error occurred',
    });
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
