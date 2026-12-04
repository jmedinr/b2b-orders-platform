import { expect, test as base } from '@playwright/test';
import { loadConfig, type QaConfig } from './config';
import { TOPIC_ORDERS_CREATED } from './constants';
import {
  createKafka,
  publishOrder,
  ResultCollector,
  type Received,
} from './kafka';
import { loadOrderTemplate, newOrder, type OrderEvent } from './orders';

export interface OrderFlow {
  config: QaConfig;
  /** A fresh order (unique ids) built from the contract example. */
  order: (overrides?: Partial<OrderEvent>) => OrderEvent;
  publish: (event: OrderEvent) => Promise<void>;
  /** Polls until `count` messages with that key are on the topic; fails after the configured timeout. */
  waitFor: (topic: string, key: string, count?: number) => Promise<Received[]>;
}

/** One Kafka producer and one result consumer per worker; created only by tests that ask for `flow`. */
export const test = base.extend<object, { flow: OrderFlow }>({
  flow: [
    // Playwright requires the destructuring pattern even when no fixture is used.
    // eslint-disable-next-line no-empty-pattern
    async ({}, use) => {
      const config = loadConfig();
      const kafka = createKafka(config.kafkaBootstrap);
      const producer = kafka.producer({ allowAutoTopicCreation: false });
      await producer.connect();
      const collector = await ResultCollector.start(kafka);
      const template = loadOrderTemplate(config.contractsDir);
      try {
        await use({
          config,
          order: (overrides) => newOrder(template, overrides),
          publish: (event) =>
            publishOrder(producer, TOPIC_ORDERS_CREATED, event),
          waitFor: async (topic, key, count = 1) => {
            await expect
              .poll(() => collector.find(topic, key).length, {
                timeout: config.resultTimeoutMs,
                message: `waiting for ${String(count)} message(s) on ${topic} with key ${key}`,
              })
              .toBeGreaterThanOrEqual(count);
            return collector.find(topic, key);
          },
        });
      } finally {
        await producer.disconnect();
        await collector.stop();
      }
    },
    { scope: 'worker' },
  ],
});

export { expect };
