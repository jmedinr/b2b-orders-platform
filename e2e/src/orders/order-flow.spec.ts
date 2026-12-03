import { expect } from '@playwright/test';
import { loadConfig } from '../support/config';
import {
  HEADER_CONTENT_TYPE,
  MEDIA_TYPE_JSON,
  ORDER_PROCESSOR_COMPONENT,
  REQUEST_TIMEOUT_MS,
  TOPIC_ORDERS_CREATED,
  TOPIC_ORDERS_DLT,
  TOPIC_ORDERS_PROCESSED,
} from '../support/constants';
import { createContractValidators } from '../support/contracts';
import { test } from '../support/fixtures';
import { parseJson } from '../support/kafka';
import { uniqueId } from '../support/orders';

// Full order flow: orders.created.v1 -> order-processor -> orders.processed.v1 / orders.processing.dlt and GET /orders.
// Needs Kafka and order-processor, so it runs only through ./run.sh e2e (RS-10 exception for this runner).
const config = loadConfig();
const { expectOrder, expectOrderCreated, expectOrderProcessed } =
  createContractValidators(config.contractsDir);
const orderUrl = (orderId: string) =>
  new URL(`/orders/${orderId}`, config.orderProcessorUrl).toString();

// Guide figures (sample order of the challenge): CLI-99821 (MX), PRD-001 x24 @35.50 and PRD-008 x12 @82.00.
const GUIDE_TOTALS = {
  grossSubtotal: 1836.0,
  discount: 25.56,
  netSubtotal: 1810.44,
  tax: 289.67,
  grandTotal: 2100.11,
};
const BLOCKED_CLIENT = {
  clientId: 'CLI-10003',
  market: 'CO',
  currency: 'COP',
} as const;
const PRODUCT_SOLD_ONLY_IN_PE = 'PRD-011';
const DISCONTINUED_PRODUCT = 'PRD-009';

interface ProcessedResult {
  eventId: string;
  sourceEventId: string;
  orderId: string;
  status: string;
  totals: unknown;
  reason: { code: string; productIds?: string[] } | null;
}

test.describe('order flow over Kafka', () => {
  test('should_approve_the_guide_order_with_the_guide_totals_and_expose_it_over_http', async ({
    flow,
    request,
  }) => {
    const event = flow.order();
    expectOrderCreated(event);

    await flow.publish(event);

    const [message] = await flow.waitFor(TOPIC_ORDERS_PROCESSED, event.orderId);
    const result = parseJson(message!) as ProcessedResult;
    expectOrderProcessed(result);
    expect(result).toMatchObject({
      status: 'APPROVED',
      orderId: event.orderId,
      sourceEventId: event.eventId,
      clientId: event.clientId,
      reason: null,
    });
    expect(result.totals).toEqual(GUIDE_TOTALS);

    const res = await request.get(orderUrl(event.orderId), {
      timeout: REQUEST_TIMEOUT_MS,
    });
    expect(res.status()).toBe(200);
    expect(res.headers()[HEADER_CONTENT_TYPE]).toContain(MEDIA_TYPE_JSON);
    const stored: unknown = await res.json();
    expectOrder(stored);
    expect(stored).toMatchObject({
      orderId: event.orderId,
      eventId: event.eventId,
      status: 'APPROVED',
      totals: GUIDE_TOTALS,
    });
  });

  const rejections = [
    {
      name: 'client_is_blocked',
      overrides: () => BLOCKED_CLIENT,
      code: 'CLIENT_BLOCKED',
      productIds: undefined,
    },
    {
      name: 'product_is_not_sold_in_the_market',
      overrides: () => ({
        items: [
          { productId: PRODUCT_SOLD_ONLY_IN_PE, quantity: 1, unitPrice: 10 },
        ],
      }),
      code: 'PRODUCT_NOT_AVAILABLE_IN_MARKET',
      productIds: [PRODUCT_SOLD_ONLY_IN_PE],
    },
    {
      name: 'product_is_discontinued',
      overrides: () => ({
        items: [
          { productId: DISCONTINUED_PRODUCT, quantity: 1, unitPrice: 10 },
        ],
      }),
      code: 'PRODUCT_DISCONTINUED',
      productIds: [DISCONTINUED_PRODUCT],
    },
  ];
  for (const rejection of rejections) {
    test(`should_reject_the_order_with_${rejection.code}_when_${rejection.name}`, async ({
      flow,
      request,
    }) => {
      const event = flow.order(rejection.overrides());

      await flow.publish(event);

      const [message] = await flow.waitFor(
        TOPIC_ORDERS_PROCESSED,
        event.orderId,
      );
      const result = parseJson(message!) as ProcessedResult;
      expectOrderProcessed(result);
      expect(result).toMatchObject({
        status: 'REJECTED',
        sourceEventId: event.eventId,
        totals: null,
        reason: { code: rejection.code },
      });
      if (rejection.productIds) {
        expect(result.reason?.productIds).toEqual(rejection.productIds);
      }

      const res = await request.get(orderUrl(event.orderId), {
        timeout: REQUEST_TIMEOUT_MS,
      });
      expect(res.status()).toBe(200);
      const stored: unknown = await res.json();
      expectOrder(stored);
      expect(stored).toMatchObject({
        status: 'REJECTED',
        reason: { code: rejection.code },
      });
    });
  }

  test('should_not_publish_a_second_result_when_the_same_event_is_delivered_twice', async ({
    flow,
  }) => {
    const event = flow.order();
    // A newer revision of the same order shares the partition (key = orderId), so its result is produced after
    // whatever the duplicate would have produced: seeing it proves the duplicate was already handled.
    const revision = flow.order({
      orderId: event.orderId,
      eventVersion: event.eventVersion + 1,
    });

    await flow.publish(event);
    await flow.publish(event);
    await flow.publish(revision);

    const results = (
      await flow.waitFor(TOPIC_ORDERS_PROCESSED, event.orderId, 2)
    ).map((message) => parseJson(message) as ProcessedResult);
    const sources = results.map((result) => result.sourceEventId).sort();
    expect(sources).toEqual([event.eventId, revision.eventId].sort());
    expect(results.every((result) => result.status === 'APPROVED')).toBe(true);
  });

  test('should_send_an_invalid_event_to_the_dlt_with_the_contract_headers', async ({
    flow,
  }) => {
    const event = flow.order({
      items: [{ productId: 'PRD-001', quantity: 0, unitPrice: 35.5 }],
    });

    await flow.publish(event);

    const [message] = await flow.waitFor(TOPIC_ORDERS_DLT, event.orderId);
    expect(message!.key).toBe(event.orderId);
    expect(JSON.parse(message!.value.toString('utf8'))).toEqual(event);
    const headers = message!.headers;
    expect(headers).toMatchObject({
      'x-original-topic': TOPIC_ORDERS_CREATED,
      'x-order-id': event.orderId,
      'x-event-id': event.eventId,
      'x-error-category': 'VALIDATION_ERROR',
      'x-component': ORDER_PROCESSOR_COMPONENT,
    });
    for (const name of [
      'x-original-partition',
      'x-original-offset',
      'x-error-reason',
      'x-attempts',
      'x-failed-at',
      'x-correlation-id',
    ]) {
      expect(headers[name], `header ${name}`).toBeTruthy();
    }
    expect(Number.isNaN(Date.parse(headers['x-failed-at'] ?? ''))).toBe(false);
  });

  test('should_return_order_not_found_when_the_order_was_never_processed', async ({
    request,
  }) => {
    const res = await request.get(orderUrl(uniqueId('QA')), {
      timeout: REQUEST_TIMEOUT_MS,
    });

    expect(res.status()).toBe(404);
    expect(await res.json()).toMatchObject({ code: 'ORDER_NOT_FOUND' });
  });
});
