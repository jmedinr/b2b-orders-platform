import {
  DEFAULT_CLIENTS_API_URL,
  DEFAULT_CONTRACTS_DIR,
  DEFAULT_PRODUCTS_API_URL,
} from './constants';

export interface QaConfig {
  productsApiUrl: string;
  clientsApiUrl: string;
  contractsDir: string;
  faultInjectionExpected: boolean;
}

function parseBoolean(name: string, raw: string | undefined): boolean {
  if (raw === undefined || raw === '' || raw === 'false') return false;
  if (raw === 'true') return true;
  throw new Error(`${name} must be "true" or "false" (got "${raw}")`);
}

export function loadConfig(env: NodeJS.ProcessEnv = process.env): QaConfig {
  return {
    productsApiUrl: env.PRODUCTS_API_URL ?? DEFAULT_PRODUCTS_API_URL,
    clientsApiUrl: env.CLIENTS_API_URL ?? DEFAULT_CLIENTS_API_URL,
    contractsDir: env.CONTRACTS_DIR ?? DEFAULT_CONTRACTS_DIR,
    faultInjectionExpected: parseBoolean(
      'FAULT_INJECTION_EXPECTED',
      env.FAULT_INJECTION_EXPECTED,
    ),
  };
}
