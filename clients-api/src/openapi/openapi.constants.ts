import { SERVICE_NAME } from '../common/constants';

/** Marks the exported file as generated, so nobody edits it by hand (ADR-003). */
export const SPEC_HEADER =
  `# GENERATED from the ${SERVICE_NAME} code (NestJS decorators) by \`./run.sh openapi\`. Do not edit by hand:\n` +
  '# change the code and export again. CI fails if this file differs from the code (ADR-003).\n';

export const SPEC_VERSION = '1.0.0';
export const OPENAPI_VERSION = '3.1.0';
export const LOCAL_SERVER_URL = 'http://localhost:8082';
export const SPEC_DESCRIPTION = [
  'Distributor identity and commercial/fiscal profile. Owner: clients-api team.',
  'Tax identifiers, addresses, contacts and credit data are internal and are never part of this contract.',
  '',
  'Compatibility: additive, optional fields keep v1. Incompatible changes ship as /v2 in parallel',
  '(expand and contract). Consumers must ignore unknown fields.',
  '',
  'No authentication between internal services in the local environment (assumption S14).',
  'Production: mTLS / service mesh identity. Declared explicitly (`security: []`) so it is a decision, not an omission.',
  '',
].join('\n');

/** Consumers must ignore unknown fields: NestJS has no class-level option for it, so it is set here. */
export const OPEN_SCHEMAS = ['Client', 'Problem'] as const;
