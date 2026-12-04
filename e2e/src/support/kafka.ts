import { randomUUID } from 'node:crypto';
import {
  Kafka,
  logLevel,
  type Consumer,
  type IHeaders,
  type Producer,
} from 'kafkajs';
import { TOPIC_ORDERS_DLT, TOPIC_ORDERS_PROCESSED } from './constants';
import type { OrderEvent } from './orders';

export interface Received {
  topic: string;
  key: string | null;
  value: Buffer;
  headers: Record<string, string>;
  /** Local clock at consumption (ms since epoch). */
  receivedAt: number;
}

export function createKafka(bootstrap: string): Kafka {
  return new Kafka({
    clientId: 'qa-e2e',
    brokers: bootstrap.split(','),
    logLevel: logLevel.NOTHING,
    retry: { retries: 5 },
  });
}

export function parseJson(message: Received): unknown {
  return JSON.parse(message.value.toString('utf8')) as unknown;
}

function headersOf(raw: IHeaders | undefined): Record<string, string> {
  const result: Record<string, string> = {};
  for (const [name, value] of Object.entries(raw ?? {})) {
    if (value !== undefined) result[name] = value.toString();
  }
  return result;
}

export async function publishOrder(
  producer: Producer,
  topic: string,
  event: OrderEvent,
  key: string = event.orderId,
): Promise<void> {
  await producer.send({
    topic,
    acks: -1,
    messages: [{ key, value: JSON.stringify(event) }],
  });
}

/**
 * Reads orders.processed.v1 and orders.processing.dlt from the beginning with a throw-away consumer group, so it
 * never touches the offsets of order-processor and needs no timing guess: whatever the service already produced
 * is replayed. Messages are indexed by topic and key (orderId) for polling.
 */
export class ResultCollector {
  private readonly received = new Map<string, Received[]>();

  private constructor(
    private readonly kafka: Kafka,
    private readonly consumer: Consumer,
    private readonly groupId: string,
    private readonly onMessage?: (message: Received) => void,
  ) {}

  static async start(
    kafka: Kafka,
    onMessage?: (message: Received) => void,
  ): Promise<ResultCollector> {
    const groupId = `qa-e2e-${randomUUID()}`;
    const consumer = kafka.consumer({ groupId });
    const collector = new ResultCollector(kafka, consumer, groupId, onMessage);
    await consumer.connect();
    await consumer.subscribe({
      topics: [TOPIC_ORDERS_PROCESSED, TOPIC_ORDERS_DLT],
      fromBeginning: true,
    });
    await consumer.run({
      eachMessage: ({ topic, message }) => {
        collector.add({
          topic,
          key: message.key?.toString('utf8') ?? null,
          value: message.value ?? Buffer.alloc(0),
          headers: headersOf(message.headers),
          receivedAt: Date.now(),
        });
        return Promise.resolve();
      },
    });
    return collector;
  }

  private add(message: Received): void {
    const index = `${message.topic}|${message.key ?? ''}`;
    const list = this.received.get(index) ?? [];
    list.push(message);
    this.received.set(index, list);
    this.onMessage?.(message);
  }

  find(topic: string, key: string): Received[] {
    return [...(this.received.get(`${topic}|${key}`) ?? [])];
  }

  async stop(): Promise<void> {
    await this.consumer.disconnect();
    const admin = this.kafka.admin();
    try {
      await admin.connect();
      await admin.deleteGroups([this.groupId]);
    } catch {
      // Best effort: an unused group is removed by the broker after its offsets expire anyway.
    } finally {
      await admin.disconnect();
    }
  }
}
