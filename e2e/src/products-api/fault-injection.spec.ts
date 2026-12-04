import { expect, test } from '@playwright/test';
import { loadConfig } from '../support/config';
import {
  FAULT_PRODUCT_UNAVAILABLE,
  HEADER_RETRY_AFTER,
  PROBLEM_CODES,
  REQUEST_TIMEOUT_MS,
} from '../support/constants';
import { createContractValidators } from '../support/contracts';

const config = loadConfig();
const { expectProblem } = createContractValidators(config.contractsDir);
const faultUrl = new URL(
  `/products/${FAULT_PRODUCT_UNAVAILABLE}?market=MX`,
  config.productsApiUrl,
).toString();

// RF-27 / T-35: the expected state is declared by the caller (./run.sh e2e reads it from the running container).
test.describe(`products-api fault injection (expected: ${String(config.faultInjectionExpected)})`, () => {
  if (config.faultInjectionExpected) {
    test('should_return_503_with_retry_after_when_fault_injection_is_enabled', async ({
      request,
    }) => {
      const res = await request.get(faultUrl, { timeout: REQUEST_TIMEOUT_MS });

      expect(res.status()).toBe(503);
      expect(res.headers()[HEADER_RETRY_AFTER]).toBeDefined();
      const body: unknown = await res.json();
      expectProblem(body);
      expect(body).toMatchObject({ code: PROBLEM_CODES.serviceUnavailable });
    });
  } else {
    test('should_return_product_not_found_when_fault_injection_is_disabled', async ({
      request,
    }) => {
      const res = await request.get(faultUrl, { timeout: REQUEST_TIMEOUT_MS });

      expect(res.status()).toBe(404);
      const body: unknown = await res.json();
      expectProblem(body);
      expect(body).toMatchObject({ code: PROBLEM_CODES.productNotFound });
    });
  }
});
