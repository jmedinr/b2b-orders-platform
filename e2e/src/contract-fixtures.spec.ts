import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { expect, test } from '@playwright/test';
import { loadConfig } from './support/config';
import { createContractValidators } from './support/contracts';
import { loadOrderTemplate, newOrder, uniqueId } from './support/orders';
import { percentile } from './support/stats';

// Offline checks of the suite's own building blocks (no environment needed): they fail fast if the contracts
// and the helpers drift apart, before any Kafka message is published.
const config = loadConfig();
const { expectOrderCreated, expectOrderProcessed } = createContractValidators(
  config.contractsDir,
);

test.describe('suite fixtures', () => {
  test('should_build_valid_unique_orders_from_the_contract_example', () => {
    const template = loadOrderTemplate(config.contractsDir);

    const first = newOrder(template);
    const second = newOrder(template);

    expectOrderCreated(first);
    expect(first.orderId).not.toBe(second.orderId);
    expect(first.eventId).not.toBe(second.eventId);
  });

  for (const example of ['approved', 'rejected']) {
    test(`should_accept_the_contract_${example}_example`, () => {
      const body: unknown = JSON.parse(
        readFileSync(
          join(
            config.contractsDir,
            `examples/orders.processed.v1.${example}.json`,
          ),
          'utf8',
        ),
      );

      expect(() => expectOrderProcessed(body)).not.toThrow();
    });
  }

  test('should_reject_an_approved_result_without_totals', () => {
    const approvedWithoutTotals = {
      eventId: uniqueId('E'),
      eventVersion: 1,
      occurredAt: new Date().toISOString(),
      sourceEventId: uniqueId('S'),
      orderId: uniqueId('O'),
      clientId: 'CLI-99821',
      status: 'APPROVED',
      market: 'MX',
      currency: 'MXN',
      totals: null,
      reason: null,
    };

    expect(() => expectOrderProcessed(approvedWithoutTotals)).toThrow(
      /contract violation/,
    );
  });

  test('should_compute_nearest_rank_percentiles', () => {
    const sample = Array.from({ length: 100 }, (_, i) => i + 1);

    expect(percentile(sample, 50)).toBe(50);
    expect(percentile(sample, 95)).toBe(95);
    expect(percentile(sample, 99)).toBe(99);
    expect(percentile([7], 99)).toBe(7);
    expect(percentile([], 50)).toBeNaN();
  });
});
