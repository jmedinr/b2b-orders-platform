import { randomUUID } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { ORDER_CREATED_EXAMPLE_PATH } from './constants';

export interface OrderItem {
  productId: string;
  quantity: number;
  unitPrice: number;
}

/** Shape of orders.created.v1 (contracts/events/orders.created.v1.schema.json). */
export interface OrderEvent {
  eventId: string;
  eventVersion: number;
  occurredAt?: string;
  orderId: string;
  market: 'MX' | 'CO' | 'PE';
  currency: 'MXN' | 'COP' | 'PEN';
  clientId: string;
  channel?: string;
  items: OrderItem[];
}

/** Identifier that matches the contract pattern (^[A-Za-z0-9_-]{1,64}$) and is unique per call. */
export function uniqueId(prefix: string): string {
  return `${prefix}-${randomUUID().replaceAll('-', '').slice(0, 24).toUpperCase()}`;
}

/** The contract's own example, so the suite follows the contract when it changes. */
export function loadOrderTemplate(contractsDir: string): OrderEvent {
  return JSON.parse(
    readFileSync(join(contractsDir, ORDER_CREATED_EXAMPLE_PATH), 'utf8'),
  ) as OrderEvent;
}

/** A fresh order event: unique orderId and eventId, occurredAt now. Overrides win over all of it. */
export function newOrder(
  template: OrderEvent,
  overrides: Partial<OrderEvent> = {},
): OrderEvent {
  return {
    ...template,
    orderId: uniqueId('QA'),
    eventId: uniqueId('EVT'),
    occurredAt: new Date().toISOString(),
    ...overrides,
  };
}
