import { loadConfig } from '../support/config';
import {
  HEADER_CORRELATION_ID,
  MEDIA_TYPE_JSON,
  MEDIA_TYPE_PROBLEM,
} from '../support/constants';
import { createContractValidators } from '../support/contracts';
import { get } from '../support/http-client';

const config = loadConfig();
const { expectProblem, expectProduct } = createContractValidators(
  config.contractsDir,
);
const getProduct = (path: string, headers: Record<string, string> = {}) =>
  get(config.productsApiUrl, path, { headers });

const KNOWN_PRODUCT_ID = 'PRD-001';
const UNKNOWN_PRODUCT_ID = 'PRD-999';
const PRODUCT_NOT_SOLD_IN_MX = 'PRD-011';
const CORRELATION_ID = 'qa-e2e-correlation-0001';

describe('products-api GET /products/{productId}', () => {
  it('should_return_the_product_per_contract_when_it_exists_in_the_market', async () => {
    const res = await getProduct(`/products/${KNOWN_PRODUCT_ID}?market=MX`);

    expect(res.status).toBe(200);
    expect(res.headers.get('content-type')).toContain(MEDIA_TYPE_JSON);
    expectProduct(res.body);
    expect(res.body).toMatchObject({ productId: KNOWN_PRODUCT_ID });
  });

  it('should_return_product_not_found_problem_and_echo_correlation_id_when_product_is_unknown', async () => {
    const res = await getProduct(`/products/${UNKNOWN_PRODUCT_ID}?market=MX`, {
      'X-Correlation-Id': CORRELATION_ID,
    });

    expect(res.status).toBe(404);
    expect(res.headers.get('content-type')).toContain(MEDIA_TYPE_PROBLEM);
    expect(res.headers.get(HEADER_CORRELATION_ID)).toBe(CORRELATION_ID);
    expectProblem(res.body);
    expect(res.body).toMatchObject({
      code: 'PRODUCT_NOT_FOUND',
      status: 404,
      correlationId: CORRELATION_ID,
    });
  });

  it('should_return_not_available_in_market_problem_when_product_is_not_sold_there', async () => {
    const res = await getProduct(
      `/products/${PRODUCT_NOT_SOLD_IN_MX}?market=MX`,
      { 'X-Correlation-Id': CORRELATION_ID },
    );

    expect(res.status).toBe(404);
    expect(res.headers.get('content-type')).toContain(MEDIA_TYPE_PROBLEM);
    expectProblem(res.body);
    expect(res.body).toMatchObject({
      code: 'PRODUCT_NOT_AVAILABLE_IN_MARKET',
      correlationId: CORRELATION_ID,
    });
  });

  it.each([
    ['market is unsupported', `/products/${KNOWN_PRODUCT_ID}?market=US`],
    ['market is missing', `/products/${KNOWN_PRODUCT_ID}`],
    ['market is lower case', `/products/${KNOWN_PRODUCT_ID}?market=mx`],
  ])('should_return_invalid_parameter_problem_when_%s', async (_case, path) => {
    const res = await getProduct(path);

    expect(res.status).toBe(400);
    expect(res.headers.get('content-type')).toContain(MEDIA_TYPE_PROBLEM);
    expectProblem(res.body);
    expect(res.body).toMatchObject({ code: 'INVALID_PARAMETER', status: 400 });
  });

  it.each([
    ['success', `/products/${KNOWN_PRODUCT_ID}?market=MX`],
    ['not found', `/products/${UNKNOWN_PRODUCT_ID}?market=MX`],
    ['bad request', `/products/${KNOWN_PRODUCT_ID}?market=US`],
  ])('should_send_security_headers_on_%s_responses', async (_case, path) => {
    const res = await getProduct(path);

    expect(res.headers.get('x-content-type-options')).toBe('nosniff');
    expect(res.headers.get('cache-control')).toBe('no-store');
    expect(res.headers.get('content-security-policy')).toContain(
      "frame-ancestors 'none'",
    );
    expect(res.headers.get('referrer-policy')).toBe('no-referrer');
  });
});
