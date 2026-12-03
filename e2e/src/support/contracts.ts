import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import Ajv2020 from 'ajv/dist/2020';
import addFormats from 'ajv-formats';
import { parse } from 'yaml';
import {
  CLIENTS_API_SPEC_PATH,
  ORDER_CREATED_SCHEMA_PATH,
  ORDER_PROCESSED_SCHEMA_PATH,
  ORDER_PROCESSOR_SPEC_PATH,
  PROBLEM_SCHEMA_PATH,
  PRODUCTS_API_SPEC_PATH,
} from './constants';

export type SchemaValidator = (data: unknown) => void;

interface SchemaObject {
  properties?: Record<string, unknown>;
}

interface OpenApiDocument {
  components: { schemas: Record<string, SchemaObject> };
}

const OPENAPI_REF_PREFIX = '#/components/schemas/';
const DEFS_REF_PREFIX = '#/$defs/';

function loadDocument(contractsDir: string, file: string): OpenApiDocument {
  const raw = readFileSync(join(contractsDir, file), 'utf8');
  // Local references point at components/schemas; the schemas are registered under $defs (see below).
  return parse(
    raw.replaceAll(OPENAPI_REF_PREFIX, DEFS_REF_PREFIX),
  ) as OpenApiDocument;
}

function loadJson(contractsDir: string, file: string): { $id: string } {
  return JSON.parse(readFileSync(join(contractsDir, file), 'utf8')) as {
    $id: string;
  };
}

/**
 * Builds validators straight from the committed OpenAPI contracts, so the suite checks the real services
 * against the agreed contract and not against a copy of it. Throws with every violation on mismatch.
 * Ajv runs in strict mode: a contract that uses a keyword Ajv does not know fails loudly instead of being ignored.
 */
export function createContractValidators(contractsDir: string) {
  // `example` is the OpenAPI 3.0 spelling that still appears in specs; it carries no validation.
  const ajv = new Ajv2020({
    allErrors: true,
    strict: true,
    keywords: ['example'],
  });
  addFormats(ajv);

  const documents = new Map<string, OpenApiDocument>();
  for (const file of [
    PROBLEM_SCHEMA_PATH,
    PRODUCTS_API_SPEC_PATH,
    CLIENTS_API_SPEC_PATH,
    ORDER_PROCESSOR_SPEC_PATH,
  ]) {
    const document = loadDocument(contractsDir, file);
    documents.set(file, document);
    // OpenAPI keeps schemas under components/schemas; strict Ajv only knows the JSON Schema container $defs.
    ajv.addSchema({
      $id: file,
      $defs: document.components.schemas,
    });
  }

  // Event contracts are plain JSON Schema (2020-12) with their own $id.
  const eventValidator = (file: string, name: string): SchemaValidator => {
    const schema = loadJson(contractsDir, file);
    ajv.addSchema(schema);
    const validate = ajv.getSchema(schema.$id);
    if (!validate) throw new Error(`event schema ${name} not found in ${file}`);
    return (data) => {
      if (!validate(data)) {
        throw new Error(
          `${name} contract violation: ${ajv.errorsText(validate.errors)}`,
        );
      }
    };
  };

  const validatorFor = (
    file: string,
    schema: string,
    options: { closed: boolean } = { closed: false },
  ): SchemaValidator => {
    const validate = ajv.getSchema(`${file}#/$defs/${schema}`);
    const declared =
      documents.get(file)?.components.schemas[schema]?.properties;
    if (!validate || !declared) {
      throw new Error(`schema ${schema} not found in ${file}`);
    }
    return (data) => {
      if (!validate(data)) {
        throw new Error(
          `${schema} contract violation: ${ajv.errorsText(validate.errors)}`,
        );
      }
      if (options.closed) {
        // The contract allows additional properties; for what a consumer sees, an extra field is a leak.
        const extra = Object.keys(data as object).filter(
          (key) => !(key in declared),
        );
        if (extra.length > 0) {
          throw new Error(
            `${schema} exposes fields outside the contract: ${extra.join(', ')}`,
          );
        }
      }
    };
  };

  return {
    expectProblem: validatorFor(PROBLEM_SCHEMA_PATH, 'Problem'),
    expectClient: validatorFor(CLIENTS_API_SPEC_PATH, 'Client', {
      closed: true,
    }),
    expectProduct: validatorFor(PRODUCTS_API_SPEC_PATH, 'Product', {
      closed: true,
    }),
    expectOrder: validatorFor(ORDER_PROCESSOR_SPEC_PATH, 'Order'),
    expectOrderCreated: eventValidator(
      ORDER_CREATED_SCHEMA_PATH,
      'orders.created.v1',
    ),
    expectOrderProcessed: eventValidator(
      ORDER_PROCESSED_SCHEMA_PATH,
      'orders.processed.v1',
    ),
  };
}
