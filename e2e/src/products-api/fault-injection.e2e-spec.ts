import { loadConfig } from '../support/config';
import {
  FAULT_PRODUCT_UNAVAILABLE,
  HEADER_RETRY_AFTER,
  PROBLEM_CODES,
} from '../support/constants';
import { createContractValidators } from '../support/contracts';
import { get } from '../support/http-client';

const config = loadConfig();
const { expectProblem } = createContractValidators(config.contractsDir);
const faultPath = `/products/${FAULT_PRODUCT_UNAVAILABLE}?market=MX`;

// RF-27 / T-35: the expected state is declared by the caller (./run.sh e2e reads it from the running container).
describe(`products-api fault injection (expected: ${String(config.faultInjectionExpected)})`, () => {
  if (config.faultInjectionExpected) {
    it('should_return_503_with_retry_after_when_fault_injection_is_enabled', async () => {
      const res = await get(config.productsApiUrl, faultPath);

      expect(res.status).toBe(503);
      expect(res.headers.get(HEADER_RETRY_AFTER)).not.toBeNull();
      expectProblem(res.body);
      expect(res.body).toMatchObject({
        code: PROBLEM_CODES.serviceUnavailable,
      });
    });
  } else {
    it('should_return_product_not_found_when_fault_injection_is_disabled', async () => {
      const res = await get(config.productsApiUrl, faultPath);

      expect(res.status).toBe(404);
      expectProblem(res.body);
      expect(res.body).toMatchObject({ code: PROBLEM_CODES.productNotFound });
    });
  }
});
