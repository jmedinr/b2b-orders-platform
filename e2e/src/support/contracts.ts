import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import Ajv2020 from 'ajv/dist/2020';
import addFormats from 'ajv-formats';
import { parse } from 'yaml';
import { PROBLEM_SCHEMA_PATH, PRODUCTS_API_SPEC_PATH } from './constants';

export type SchemaValidator = (data: unknown) => void;

interface OpenApiDocument {
  components: { schemas: Record<string, unknown> };
}

function loadSchemas(contractsDir: string, file: string): OpenApiDocument {
  return parse(
    readFileSync(join(contractsDir, file), 'utf8'),
  ) as OpenApiDocument;
}

/**
 * Builds validators straight from the committed OpenAPI contracts, so the suite checks the real services
 * against the agreed contract and not against a copy of it. Throws with every violation on mismatch.
 */
export function createContractValidators(contractsDir: string) {
  const ajv = new Ajv2020({ allErrors: true, strict: false });
  addFormats(ajv);

  const sources: Array<[string, string]> = [
    ['problem', PROBLEM_SCHEMA_PATH],
    ['products-api', PRODUCTS_API_SPEC_PATH],
  ];
  for (const [id, file] of sources) {
    const { components } = loadSchemas(contractsDir, file);
    ajv.addSchema({ $id: id, components: { schemas: components.schemas } });
  }

  const validatorFor = (id: string, schema: string): SchemaValidator => {
    const validate = ajv.getSchema(`${id}#/components/schemas/${schema}`);
    if (!validate) throw new Error(`schema ${schema} not found in ${id}`);
    return (data) => {
      if (!validate(data)) {
        throw new Error(
          `${schema} contract violation: ${ajv.errorsText(validate.errors)}`,
        );
      }
    };
  };

  return {
    expectProblem: validatorFor('problem', 'Problem'),
    expectProduct: validatorFor('products-api', 'Product'),
  };
}
