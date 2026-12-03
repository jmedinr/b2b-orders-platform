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
const { expectProblem, expectProduct } = createContractValidators(
  config.contractsDir,
);
const url = (path: string) => new URL(path, config.productsApiUrl).toString();

const KNOWN_PRODUCT_ID = 'PRD-001';
const UNKNOWN_PRODUCT_ID = 'PRD-999';
const PRODUCT_NOT_SOLD_IN_MX = 'PRD-011';
const CORRELATION_ID = 'qa-e2e-correlation-0001';

test.describe('products-api GET /products/{productId}', () => {
  test('should_return_the_product_per_contract_when_it_exists_in_the_market', async ({
    request,
  }) => {
    const res = await request.get(
      url(`/products/${KNOWN_PRODUCT_ID}?market=MX`),
      { timeout: REQUEST_TIMEOUT_MS },
    );

    expect(res.status()).toBe(200);
    expect(res.headers()[HEADER_CONTENT_TYPE]).toContain(MEDIA_TYPE_JSON);
    const body: unknown = await res.json();
    expectProduct(body);
    expect(body).toMatchObject({ productId: KNOWN_PRODUCT_ID });
  });

  test('should_return_product_not_found_problem_and_echo_correlation_id_when_product_is_unknown', async ({
    request,
  }) => {
    const res = await request.get(
      url(`/products/${UNKNOWN_PRODUCT_ID}?market=MX`),
      {
        headers: { [REQUEST_HEADER_CORRELATION_ID]: CORRELATION_ID },
        timeout: REQUEST_TIMEOUT_MS,
      },
    );

    expect(res.status()).toBe(404);
    expect(res.headers()[HEADER_CONTENT_TYPE]).toContain(MEDIA_TYPE_PROBLEM);
    expect(res.headers()[HEADER_CORRELATION_ID]).toBe(CORRELATION_ID);
    const body: unknown = await res.json();
    expectProblem(body);
    expect(body).toMatchObject({
      code: PROBLEM_CODES.productNotFound,
      status: 404,
      correlationId: CORRELATION_ID,
    });
  });

  test('should_return_not_available_in_market_problem_when_product_is_not_sold_there', async ({
    request,
  }) => {
    const res = await request.get(
      url(`/products/${PRODUCT_NOT_SOLD_IN_MX}?market=MX`),
      {
        headers: { [REQUEST_HEADER_CORRELATION_ID]: CORRELATION_ID },
        timeout: REQUEST_TIMEOUT_MS,
      },
    );

    expect(res.status()).toBe(404);
    expect(res.headers()[HEADER_CONTENT_TYPE]).toContain(MEDIA_TYPE_PROBLEM);
    const body: unknown = await res.json();
    expectProblem(body);
    expect(body).toMatchObject({
      code: PROBLEM_CODES.productNotAvailableInMarket,
      correlationId: CORRELATION_ID,
    });
  });

  for (const [reason, path] of [
    ['market is unsupported', `/products/${KNOWN_PRODUCT_ID}?market=US`],
    ['market is missing', `/products/${KNOWN_PRODUCT_ID}`],
    ['market is lower case', `/products/${KNOWN_PRODUCT_ID}?market=mx`],
  ] as const) {
    test(`should_return_invalid_parameter_problem_when_${reason.replaceAll(' ', '_')}`, async ({
      request,
    }) => {
      const res = await request.get(url(path), {
        timeout: REQUEST_TIMEOUT_MS,
      });

      expect(res.status()).toBe(400);
      expect(res.headers()[HEADER_CONTENT_TYPE]).toContain(MEDIA_TYPE_PROBLEM);
      const body: unknown = await res.json();
      expectProblem(body);
      expect(body).toMatchObject({
        code: PROBLEM_CODES.invalidParameter,
        status: 400,
      });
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
    ['success', `/products/${KNOWN_PRODUCT_ID}?market=MX`],
    ['not found', `/products/${UNKNOWN_PRODUCT_ID}?market=MX`],
    ['bad request', `/products/${KNOWN_PRODUCT_ID}?market=US`],
  ] as const) {
    test(`should_send_security_headers_and_no_banners_on_${outcome.replaceAll(' ', '_')}_responses`, async ({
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
