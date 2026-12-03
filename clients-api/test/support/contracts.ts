import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import Ajv2020 from 'ajv/dist/2020';
import addFormats from 'ajv-formats';
import { load } from 'js-yaml';

/** contracts/ sits next to clients-api in the repository (and next to /src in the test container). */
const CONTRACTS_DIR = resolve(
  __dirname,
  '..',
  '..',
  '..',
  'contracts',
  'openapi',
);

export type Json = Record<string, unknown>;

/** Problem schema of the shared error standard (contracts/openapi/common/problem.yaml). */
export function sharedProblemSchema(): Json {
  const raw = readFileSync(
    resolve(CONTRACTS_DIR, 'common', 'problem.yaml'),
    'utf8',
  );
  const doc = load(raw) as { components: { schemas: { Problem: Json } } };
  return doc.components.schemas.Problem;
}

/** Returns the errors (empty when the body is valid) of validating `body` against a JSON Schema. */
export function schemaErrors(schema: Json, body: unknown): string[] {
  // strict off: OpenAPI keywords such as `example` are annotations, not part of JSON Schema.
  const ajv = new Ajv2020({ strict: false, allErrors: true });
  addFormats(ajv);
  const validate = ajv.compile(schema);
  return validate(body)
    ? []
    : (validate.errors ?? []).map((e) => `${e.instancePath} ${e.message}`);
}
