import { expect, test } from '@playwright/test';
import { expectNoBanners, expectSecurityHeaders } from '../support/assertions';
import { loadConfig } from '../support/config';
import {
  HEADER_CONTENT_TYPE,
  HEADER_CORRELATION_ID,
  MEDIA_TYPE_JSON,
  MEDIA_TYPE_PROBLEM,
  PROBLEM_CODES,
  REQUEST_HEADER_CORRELATION_ID,
  REQUEST_TIMEOUT_MS,
} from '../support/constants';
import { createContractValidators } from '../support/contracts';

const config = loadConfig();
const { expectProblem, expectClient } = createContractValidators(
  config.contractsDir,
);
const url = (path: string) => new URL(path, config.clientsApiUrl).toString();

const KNOWN_CLIENT_ID = 'CLI-99821';
const UNKNOWN_CLIENT_ID = 'CLI-00000';
const CORRELATION_ID = 'qa-e2e-correlation-0002';
const MAX_ID_LENGTH = 64;

test.describe('clients-api GET /clients/{clientId}', () => {
  test('should_return_the_client_per_contract_when_it_exists', async ({
    request,
  }) => {
    const res = await request.get(url(`/clients/${KNOWN_CLIENT_ID}`), {
      timeout: REQUEST_TIMEOUT_MS,
    });

    expect(res.status()).toBe(200);
    expect(res.headers()[HEADER_CONTENT_TYPE]).toContain(MEDIA_TYPE_JSON);
    const body: unknown = await res.json();
    expectClient(body);
    expect(body).toMatchObject({ clientId: KNOWN_CLIENT_ID });
  });

  test('should_return_client_not_found_problem_and_echo_correlation_id_when_client_is_unknown', async ({
    request,
  }) => {
    const res = await request.get(url(`/clients/${UNKNOWN_CLIENT_ID}`), {
      headers: { [REQUEST_HEADER_CORRELATION_ID]: CORRELATION_ID },
      timeout: REQUEST_TIMEOUT_MS,
    });

    expect(res.status()).toBe(404);
    expect(res.headers()[HEADER_CONTENT_TYPE]).toContain(MEDIA_TYPE_PROBLEM);
    expect(res.headers()[HEADER_CORRELATION_ID]).toBe(CORRELATION_ID);
    const body: unknown = await res.json();
    expectProblem(body);
    expect(body).toMatchObject({
      code: PROBLEM_CODES.clientNotFound,
      correlationId: CORRELATION_ID,
    });
  });

  for (const [reason, path] of [
    ['id_has_characters_outside_the_charset', '/clients/CLI.99821'],
    ['id_is_too_long', `/clients/${'A'.repeat(MAX_ID_LENGTH + 1)}`],
  ] as const) {
    test(`should_return_invalid_parameter_problem_when_${reason}`, async ({
      request,
    }) => {
      const res = await request.get(url(path), {
        timeout: REQUEST_TIMEOUT_MS,
      });

      expect(res.status()).toBe(400);
      expect(res.headers()[HEADER_CONTENT_TYPE]).toContain(MEDIA_TYPE_PROBLEM);
      const body: unknown = await res.json();
      expectProblem(body);
      expect(body).toMatchObject({ code: PROBLEM_CODES.invalidParameter });
    });
  }

  test('should_return_request_rejected_not_a_business_code_when_the_route_does_not_exist', async ({
    request,
  }) => {
    const res = await request.get(url('/nope'), {
      timeout: REQUEST_TIMEOUT_MS,
    });

    expect(res.status()).toBe(404);
    const body: unknown = await res.json();
    expectProblem(body);
    expect(body).toMatchObject({ code: PROBLEM_CODES.requestRejected });
  });

  for (const [outcome, path] of [
    ['success', `/clients/${KNOWN_CLIENT_ID}`],
    ['not_found', `/clients/${UNKNOWN_CLIENT_ID}`],
    ['bad_request', '/clients/CLI.99821'],
  ] as const) {
    test(`should_send_security_headers_and_no_banners_on_${outcome}_responses`, async ({
      request,
    }) => {
      const res = await request.get(url(path), {
        timeout: REQUEST_TIMEOUT_MS,
      });

      expectSecurityHeaders(res.headers());
      expectNoBanners(res.headers());
    });
  }
});
