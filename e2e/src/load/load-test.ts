import { loadConfig, parsePositiveInt } from '../support/config';
import {
  MS_PER_SECOND,
  ORDER_PROCESSOR_GROUP,
  TOPIC_ORDERS_CREATED,
  TOPIC_ORDERS_DLT,
  TOPIC_ORDERS_PROCESSED,
} from '../support/constants';
import { createKafka, ResultCollector, type Received } from '../support/kafka';
import {
  loadOrderTemplate,
  newOrder,
  uniqueId,
  type OrderEvent,
} from '../support/orders';
import { percentile } from '../support/stats';

// Small load test (guide section 18, optional): publishes N valid orders at a controlled rate and measures what
// comes back. Run it with ./run.sh load <env>; it is not part of the regression suite or of CI.
const DEFAULT_ORDERS = 1000;
const DEFAULT_RATE_PER_SECOND = 50;
const DEFAULT_TIMEOUT_SECONDS = 120;
const BATCHES_PER_SECOND = 10;

const sleep = (ms: number) =>
  new Promise<void>((resolve) => setTimeout(resolve, ms));

async function waitFor(done: Promise<void>, timeoutMs: number): Promise<void> {
  let timer: NodeJS.Timeout | undefined;
  const timeout = new Promise<void>((resolve) => {
    timer = setTimeout(resolve, timeoutMs);
  });
  await Promise.race([done, timeout]);
  clearTimeout(timer);
}

async function consumerLag(
  admin: ReturnType<ReturnType<typeof createKafka>['admin']>,
): Promise<string> {
  try {
    const [latest, committed] = await Promise.all([
      admin.fetchTopicOffsets(TOPIC_ORDERS_CREATED),
      admin.fetchOffsets({
        groupId: ORDER_PROCESSOR_GROUP,
        topics: [TOPIC_ORDERS_CREATED],
      }),
    ]);
    const done = new Map(
      (committed[0]?.partitions ?? []).map((p) => [
        p.partition,
        Number(p.offset),
      ]),
    );
    const lag = latest.reduce(
      (sum, p) =>
        sum +
        Math.max(0, Number(p.offset) - Math.max(0, done.get(p.partition) ?? 0)),
      0,
    );
    return String(lag);
  } catch (error) {
    return `n/a (${error instanceof Error ? error.message : 'unknown error'})`;
  }
}

async function main(): Promise<number> {
  const config = loadConfig();
  const total = parsePositiveInt(
    'LOAD_ORDERS',
    process.env.LOAD_ORDERS,
    DEFAULT_ORDERS,
  );
  const rate = parsePositiveInt(
    'LOAD_RATE',
    process.env.LOAD_RATE,
    DEFAULT_RATE_PER_SECOND,
  );
  const timeoutMs =
    parsePositiveInt(
      'LOAD_TIMEOUT_S',
      process.env.LOAD_TIMEOUT_S,
      DEFAULT_TIMEOUT_SECONDS,
    ) * MS_PER_SECOND;
  const runId = uniqueId('LOAD');

  const sentAt = new Map<string, number>(); // eventId -> occurredAt (ms)
  const latencies: number[] = [];
  let dlt = 0;
  let lastResultAt = 0;
  let allReceived = (): void => undefined;
  const everythingReceived = new Promise<void>((resolve) => {
    allReceived = resolve;
  });
  const onMessage = (message: Received): void => {
    if (message.topic === TOPIC_ORDERS_DLT) {
      const eventId = message.headers['x-event-id'];
      if (eventId !== undefined && sentAt.has(eventId)) dlt += 1;
    } else if (message.topic === TOPIC_ORDERS_PROCESSED) {
      const source = (
        JSON.parse(message.value.toString('utf8')) as { sourceEventId?: string }
      ).sourceEventId;
      const sent = source === undefined ? undefined : sentAt.get(source);
      if (sent !== undefined) {
        latencies.push(message.receivedAt - sent);
        lastResultAt = message.receivedAt;
      }
    }
    if (latencies.length + dlt >= total) allReceived();
  };

  const kafka = createKafka(config.kafkaBootstrap);
  const producer = kafka.producer({ allowAutoTopicCreation: false });
  const admin = kafka.admin();
  await Promise.all([producer.connect(), admin.connect()]);
  const collector = await ResultCollector.start(kafka, onMessage);
  const template = loadOrderTemplate(config.contractsDir);

  try {
    console.log(
      `Load test ${runId}: ${String(total)} orders at ${String(rate)} orders/s via ${config.kafkaBootstrap}`,
    );
    const batchSize = Math.max(1, Math.round(rate / BATCHES_PER_SECOND));
    const startedAt = Date.now();
    for (let sent = 0; sent < total; sent += batchSize) {
      const wait = startedAt + (sent / rate) * MS_PER_SECOND - Date.now();
      if (wait > 0) await sleep(wait);
      const events: OrderEvent[] = [];
      for (let i = sent; i < Math.min(total, sent + batchSize); i += 1) {
        const event = newOrder(template, { orderId: `${runId}-${String(i)}` });
        sentAt.set(event.eventId, Date.parse(event.occurredAt ?? ''));
        events.push(event);
      }
      await producer.send({
        topic: TOPIC_ORDERS_CREATED,
        acks: -1,
        messages: events.map((e) => ({
          key: e.orderId,
          value: JSON.stringify(e),
        })),
      });
    }
    const publishedAt = Date.now();

    await waitFor(everythingReceived, timeoutMs);

    const processed = latencies.length;
    const missing = total - processed - dlt;
    const sorted = [...latencies].sort((a, b) => a - b);
    const seconds = Math.max(
      ((lastResultAt || Date.now()) - startedAt) / MS_PER_SECOND,
      Number.EPSILON,
    );
    console.log(
      `Published:        ${String(total)} in ${((publishedAt - startedAt) / MS_PER_SECOND).toFixed(1)} s`,
    );
    console.log(
      `Processed:        ${String(processed)} (missing after timeout: ${String(missing)})`,
    );
    console.log(
      `Throughput:       ${(processed / seconds).toFixed(1)} orders/s (first publish to last result)`,
    );
    console.log(
      `Latency (ms):     p50=${String(percentile(sorted, 50))} p95=${String(percentile(sorted, 95))} p99=${String(percentile(sorted, 99))} (occurredAt -> result read)`,
    );
    console.log(`Errors / DLT:     ${String(dlt)}`);
    console.log(
      `Consumer lag:     ${await consumerLag(admin)} (group ${ORDER_PROCESSOR_GROUP}, ${TOPIC_ORDERS_CREATED})`,
    );
    return dlt > 0 || missing > 0 ? 1 : 0;
  } finally {
    await producer.disconnect();
    await collector.stop();
    await admin.disconnect();
  }
}

main().then(
  (code) => {
    process.exitCode = code;
  },
  (error: unknown) => {
    console.error(error);
    process.exitCode = 1;
  },
);
