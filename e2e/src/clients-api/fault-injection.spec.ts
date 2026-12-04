import { expect, test } from '@playwright/test';
import { loadConfig } from '../support/config';
import {
  FAULT_CLIENT_RATE_LIMITED,
  HEADER_RETRY_AFTER,
  PROBLEM_CODES,
  REQUEST_TIMEOUT_MS,
} from '../support/constants';
import { createContractValidators } from '../support/contracts';

const config = loadConfig();
const { expectProblem } = createContractValidators(config.contractsDir);
const faultUrl = new URL(
  `/clients/${FAULT_CLIENT_RATE_LIMITED}`,
  config.clientsApiUrl,
).toString();

// RF-27 / T-35: the expected state is declared by the caller (./run.sh e2e reads it from the running containers).
// A 429 under real burst load is not tested: there is no documented, deterministic limit to hit.
test.describe(`clients-api fault injection (expected: ${String(config.faultInjectionExpected)})`, () => {
  if (config.faultInjectionExpected) {
    test('should_return_429_with_retry_after_when_fault_injection_is_enabled', async ({
      request,
    }) => {
      const res = await request.get(faultUrl, { timeout: REQUEST_TIMEOUT_MS });

      expect(res.status()).toBe(429);
      expect(res.headers()[HEADER_RETRY_AFTER]).toBeDefined();
      const body: unknown = await res.json();
      expectProblem(body);
      expect(body).toMatchObject({ code: PROBLEM_CODES.rateLimited });
    });
  } else {
    test('should_return_client_not_found_when_fault_injection_is_disabled', async ({
      request,
    }) => {
      const res = await request.get(faultUrl, { timeout: REQUEST_TIMEOUT_MS });

      expect(res.status()).toBe(404);
      const body: unknown = await res.json();
      expectProblem(body);
      expect(body).toMatchObject({ code: PROBLEM_CODES.clientNotFound });
    });
  }
});
