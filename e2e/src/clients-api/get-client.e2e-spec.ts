import { loadConfig } from '../support/config';
import {
  HEADER_CACHE_CONTROL,
  HEADER_CONTENT_TYPE,
  HEADER_CONTENT_TYPE_OPTIONS,
  HEADER_CORRELATION_ID,
  HEADER_CSP,
  HEADER_REFERRER_POLICY,
  MEDIA_TYPE_JSON,
  MEDIA_TYPE_PROBLEM,
  PROBLEM_CODES,
  REQUEST_HEADER_CORRELATION_ID,
  SECURITY_HEADERS,
} from '../support/constants';
import { createContractValidators } from '../support/contracts';
import { get } from '../support/http-client';

const config = loadConfig();
const { expectProblem, expectClient } = createContractValidators(
  config.contractsDir,
);
const getClient = (path: string, headers: Record<string, string> = {}) =>
  get(config.clientsApiUrl, path, { headers });

const KNOWN_CLIENT_ID = 'CLI-99821';
const UNKNOWN_CLIENT_ID = 'CLI-00000';
const CORRELATION_ID = 'qa-e2e-correlation-0002';
const MAX_ID_LENGTH = 64;

describe('clients-api GET /clients/{clientId}', () => {
  it('should_return_the_client_per_contract_when_it_exists', async () => {
    const res = await getClient(`/clients/${KNOWN_CLIENT_ID}`);

    expect(res.status).toBe(200);
    expect(res.headers.get(HEADER_CONTENT_TYPE)).toContain(MEDIA_TYPE_JSON);
    expectClient(res.body);
    expect(res.body).toMatchObject({ clientId: KNOWN_CLIENT_ID });
  });

  it('should_return_client_not_found_problem_and_echo_correlation_id_when_client_is_unknown', async () => {
    const res = await getClient(`/clients/${UNKNOWN_CLIENT_ID}`, {
      [REQUEST_HEADER_CORRELATION_ID]: CORRELATION_ID,
    });

    expect(res.status).toBe(404);
    expect(res.headers.get(HEADER_CONTENT_TYPE)).toContain(MEDIA_TYPE_PROBLEM);
    expect(res.headers.get(HEADER_CORRELATION_ID)).toBe(CORRELATION_ID);
    expectProblem(res.body);
    expect(res.body).toMatchObject({
      code: PROBLEM_CODES.clientNotFound,
      correlationId: CORRELATION_ID,
    });
  });

  it.each([
    ['id has characters outside the charset', '/clients/CLI.99821'],
    ['id is too long', `/clients/${'A'.repeat(MAX_ID_LENGTH + 1)}`],
  ])('should_return_invalid_parameter_problem_when_%s', async (_case, path) => {
    const res = await getClient(path);

    expect(res.status).toBe(400);
    expect(res.headers.get(HEADER_CONTENT_TYPE)).toContain(MEDIA_TYPE_PROBLEM);
    expectProblem(res.body);
    expect(res.body).toMatchObject({ code: PROBLEM_CODES.invalidParameter });
  });

  it('should_return_request_rejected_not_a_business_code_when_the_route_does_not_exist', async () => {
    const res = await getClient('/nope');

    expect(res.status).toBe(404);
    expectProblem(res.body);
    expect(res.body).toMatchObject({ code: PROBLEM_CODES.requestRejected });
    expect(res.body).not.toMatchObject({
      code: PROBLEM_CODES.clientNotFound,
    });
  });

  it.each([
    ['success', `/clients/${KNOWN_CLIENT_ID}`],
    ['not found', `/clients/${UNKNOWN_CLIENT_ID}`],
    ['bad request', '/clients/CLI.99821'],
  ])('should_send_security_headers_on_%s_responses', async (_case, path) => {
    const res = await getClient(path);

    expect(res.headers.get(HEADER_CONTENT_TYPE_OPTIONS)).toBe(
      SECURITY_HEADERS.nosniff,
    );
    expect(res.headers.get(HEADER_CACHE_CONTROL)).toBe(
      SECURITY_HEADERS.noStore,
    );
    expect(res.headers.get(HEADER_CSP)).toContain(
      SECURITY_HEADERS.frameAncestorsNone,
    );
    expect(res.headers.get(HEADER_REFERRER_POLICY)).toBe(
      SECURITY_HEADERS.noReferrer,
    );
  });
});
