import {
  DEFAULT_CLIENTS_API_URL,
  DEFAULT_CONTRACTS_DIR,
  DEFAULT_KAFKA_BOOTSTRAP,
  DEFAULT_ORDER_PROCESSOR_URL,
  DEFAULT_PRODUCTS_API_URL,
  DEFAULT_RESULT_TIMEOUT_MS,
} from './constants';

export interface QaConfig {
  productsApiUrl: string;
  clientsApiUrl: string;
  orderProcessorUrl: string;
  kafkaBootstrap: string;
  contractsDir: string;
  resultTimeoutMs: number;
  faultInjectionExpected: boolean;
}

function parseBoolean(name: string, raw: string | undefined): boolean {
  if (raw === undefined || raw === '' || raw === 'false') return false;
  if (raw === 'true') return true;
  throw new Error(`${name} must be "true" or "false" (got "${raw}")`);
}

export function parsePositiveInt(
  name: string,
  raw: string | undefined,
  fallback: number,
): number {
  if (raw === undefined || raw === '') return fallback;
  const value = Number(raw);
  if (!Number.isInteger(value) || value <= 0) {
    throw new Error(`${name} must be a positive integer (got "${raw}")`);
  }
  return value;
}

export function loadConfig(env: NodeJS.ProcessEnv = process.env): QaConfig {
  return {
    productsApiUrl: env.PRODUCTS_API_URL ?? DEFAULT_PRODUCTS_API_URL,
    clientsApiUrl: env.CLIENTS_API_URL ?? DEFAULT_CLIENTS_API_URL,
    orderProcessorUrl: env.ORDER_PROCESSOR_URL ?? DEFAULT_ORDER_PROCESSOR_URL,
    kafkaBootstrap: env.KAFKA_BOOTSTRAP ?? DEFAULT_KAFKA_BOOTSTRAP,
    contractsDir: env.CONTRACTS_DIR ?? DEFAULT_CONTRACTS_DIR,
    resultTimeoutMs: parsePositiveInt(
      'RESULT_TIMEOUT_MS',
      env.RESULT_TIMEOUT_MS,
      DEFAULT_RESULT_TIMEOUT_MS,
    ),
    faultInjectionExpected: parseBoolean(
      'FAULT_INJECTION_EXPECTED',
      env.FAULT_INJECTION_EXPECTED,
    ),
  };
}
